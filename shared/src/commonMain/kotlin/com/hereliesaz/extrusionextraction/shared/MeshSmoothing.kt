package com.hereliesaz.extrusionextraction.shared

import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val TAUBIN_LAMBDA = .5f
private const val TAUBIN_MU = -.53f
/** Taubin iterations at full smoothing. Taubin's lambda|mu pair is used rather than plain Laplacian smoothing because the
 * latter shrinks the surface. What the repository pins is MeshSmoothingTest.smoothingReducesRoughnessWithoutShrinkingTheVolume:
 * on a synthetic noisy sphere, full smoothing takes face-normal roughness below 0.7 of the raw value with volume within 5%.
 * The count itself was tuned offline on a figure that is not in this repository; no figure from that run is claimed. */
private const val SMOOTH_ITERATIONS = 12
private const val SHARPEN_BASE_ITERATIONS = 6

/** Smooth or sharpen a surface without changing its topology, vertex order, colors or UVs.
 *
 * [amount] runs from -1 (sharpest) through 0 (the mesh itself) to 1 (smoothest).
 * Positive amounts apply Taubin lambda|mu filtering (uniform weights, no net shrinkage) with more iterations as the amount
 * grows. Negative amounts add back the detail a six-iteration Taubin pass removes (unsharp masking), scaled by -[amount].
 * No vertex moves farther than [maxDisplacement] from where it started (mesh height is normalised to 1; one voxel is about
 * .016). Vertices on open or non-manifold edges and vertices for which [protected] is true stay fixed, so joint
 * neighborhoods and rig weights are untouched. Sharpening amplifies noise as well as detail; that is what unsharp masking does.
 *
 * A step that folds faces over (see [foldedFaceCount]) is shortened by halves, at most three times, until it folds none;
 * if even the shortest still does, the original mesh is returned. Sharpening a fine, noisy surface is where this bites:
 * unsharp masking can push a vertex through its neighbours, and the repair and intersection checks cannot see that.
 *
 * [valid] decides whether the result may be used (the engine passes the repair and intersection checks); if it rejects
 * the result, the original mesh is returned unchanged.
 */
fun smoothSurface(mesh:Mesh,amount:Float,maxDisplacement:Float=.02f,protected:(Vec3)->Boolean={false},
                  valid:(Mesh)->Boolean={true},checkpoint:()->Unit={}):Mesh {
    require(amount.isFinite() && amount in -1f..1f) { "Smoothing amount must be within -1..1." }
    require(maxDisplacement.isFinite() && maxDisplacement>0f)
    if(amount==0f) return mesh
    val proposed=smoothedCandidate(mesh,amount,maxDisplacement,protected,checkpoint)
    val result=withoutFoldOvers(mesh,proposed,checkpoint)
    return if(result!=null && valid(result)) result else mesh
}

/** Times a step that folds faces over is halved before [smoothSurface] gives up on it. */
private const val FOLD_BACKOFF_HALVINGS = 3

/** [after], or, when it folds faces over relative to [before] (see [foldedFaceCount]), the same move cut to a half, a
 * quarter or an eighth of its length: the first of those that folds nothing. Null if even the shortest still folds.
 */
internal fun withoutFoldOvers(before:Mesh,after:Mesh,checkpoint:()->Unit={}):Mesh? {
    var scale=1f
    for(attempt in 0..FOLD_BACKOFF_HALVINGS) {
        checkpoint()
        val candidate=if(scale==1f) after else Mesh(
            List(before.vertices.size) { before.vertices[it]+(after.vertices[it]-before.vertices[it])*scale },
            after.colors,after.indices)
        if(foldedFaceCount(before,candidate)==0) return candidate
        scale*=.5f
    }
    return null
}

/** The geometry [smoothSurface] proposes, before any acceptance test. */
internal fun smoothedCandidate(mesh:Mesh,amount:Float,maxDisplacement:Float,protected:(Vec3)->Boolean,
                               checkpoint:()->Unit):Mesh {
    val n=mesh.vertices.size
    val neighbors=Array(n) { mutableSetOf<Int>() }
    val uses=HashMap<Long,Int>()
    for(f in 0 until mesh.indices.size/3) {
        val ids=IntArray(3) { mesh.indices[f*3+it] }
        for(j in 0..2) {
            val a=ids[j];val b=ids[(j+1)%3]
            neighbors[a].add(b);neighbors[b].add(a)
            val key=(minOf(a,b).toLong() shl 32) or maxOf(a,b).toLong()
            uses[key]=(uses[key] ?: 0)+1
        }
    }
    val fixed=BooleanArray(n) { protected(mesh.vertices[it]) || neighbors[it].isEmpty() }
    for((key,count) in uses) if(count!=2) { fixed[(key shr 32).toInt()]=true;fixed[(key and 0xffffffffL).toInt()]=true }
    val start=Array(3) { axis->FloatArray(n) { mesh.vertices[it].let { v->when(axis) { 0->v.x; 1->v.y; else->v.z } } } }
    fun laplacian(x:FloatArray):FloatArray = FloatArray(n) { i->
        if(fixed[i]) 0f else {
            var sum=0f
            for(j in neighbors[i]) sum+=x[j]
            sum/neighbors[i].size-x[i]
        }
    }
    fun taubin(x:FloatArray,iterations:Int):FloatArray {
        var v=x
        repeat(iterations) {
            checkpoint()
            var d=laplacian(v);v=FloatArray(n) { v[it]+TAUBIN_LAMBDA*d[it] }
            d=laplacian(v);v=FloatArray(n) { v[it]+TAUBIN_MU*d[it] }
        }
        return v
    }
    val moved=if(amount>0f) Array(3) { taubin(start[it],maxOf(1,(amount*SMOOTH_ITERATIONS).roundToInt())) }
    else {
        val k=-amount
        Array(3) { axis->
            val smooth=taubin(start[axis],SHARPEN_BASE_ITERATIONS)
            FloatArray(n) { start[axis][it]+k*(start[axis][it]-smooth[it]) }
        }
    }
    val vertices=List(n) { i->
        val dx=moved[0][i]-start[0][i];val dy=moved[1][i]-start[1][i];val dz=moved[2][i]-start[2][i]
        if(dx==0f && dy==0f && dz==0f) return@List mesh.vertices[i]
        val length=sqrt(dx*dx+dy*dy+dz*dz)
        val scale=if(length>maxDisplacement) maxDisplacement/length else 1f
        Vec3(start[0][i]+dx*scale,start[1][i]+dy*scale,start[2][i]+dz*scale)
    }
    return Mesh(vertices,mesh.colors,mesh.indices)
}

/** Number of faces that fold over between [before] and [after] (same topology): faces whose normal turned by 90 degrees
 * or more, or that collapsed to zero area, and that now face against the faces they share an edge with (their normal has
 * a negative dot with the sum of those faces' normals). Both conditions are needed. A turn alone is not damage: smoothing
 * a rough surface rightly re-orients the faces of a spike, and they end up agreeing with their neighbours. A face
 * against its neighbours is damage the moment it appears. Neither the manifold check nor the non-adjacent intersection
 * check sees a fold-over, because adjacent triangles are allowed to touch.
 */
internal fun foldedFaceCount(before:Mesh,after:Mesh):Int {
    require(before.indices.contentEquals(after.indices))
    val faces=before.indices.size/3
    fun normals(m:Mesh)=Array(faces) { f->
        val a=m.vertices[m.indices[f*3]]
        (m.vertices[m.indices[f*3+1]]-a).cross(m.vertices[m.indices[f*3+2]]-a).unitOrNull()
    }
    val old=normals(before);val new=normals(after)
    val owners=HashMap<Long,MutableList<Int>>()
    for(f in 0 until faces) for(j in 0..2) {
        val a=before.indices[f*3+j];val b=before.indices[f*3+(j+1)%3]
        owners.getOrPut((minOf(a,b).toLong() shl 32) or maxOf(a,b).toLong()) { mutableListOf() }.add(f)
    }
    val around=Array(faces) { Vec3(0f,0f,0f) }
    for(users in owners.values) for(f in users) for(g in users) {
        val n=new[g]
        if(g!=f && n!=null) around[f]=around[f]+n
    }
    var folded=0
    for(f in 0 until faces) {
        val was=old[f] ?: continue
        val now=new[f]
        if(now==null) { folded++;continue }
        if(!(was.dot(now)>0f) && now.dot(around[f])<0f) folded++
    }
    return folded
}

/** True when [mesh] is still a manifold, repair-stable surface with no non-adjacent intersections: the check the engine
 * applies to simplified meshes, reused for smoothed ones.
 */
fun isCleanSurface(mesh:Mesh,checkpoint:()->Unit={}):Boolean = try {
    val repaired=repairMesh(mesh,checkpoint)
    repaired.vertices==mesh.vertices && repaired.indices.contentEquals(mesh.indices) &&
        firstNonAdjacentIntersection(mesh,checkpoint)==null
} catch(_:IllegalArgumentException) { false }
