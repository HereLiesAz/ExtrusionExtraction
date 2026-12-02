package com.hereliesaz.extrusionextraction.shared

import kotlin.math.acos
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val RADIANS_TO_DEGREES = 57.29578f
private const val TAUBIN_LAMBDA = .5f
private const val TAUBIN_MU = -.53f
/** Taubin iterations at full smoothing. Measured on a synthetic figure with known geometry: 12 passes cut face-normal
 * roughness by a third without changing volume (1.538 -> 1.542 of truth), where plain Laplacian smoothing shrank it. */
private const val SMOOTH_ITERATIONS = 12
private const val SHARPEN_BASE_ITERATIONS = 6

/** Mean angle, in degrees, between the normals of the two faces on each interior edge. 0 is flat; a clean sphere meshed
 * at this app's grid sizes measures a few degrees, a noisy fused surface tens. Edges with other than two faces are skipped.
 */
fun faceNormalRoughness(mesh:Mesh):Float {
    val faces=mesh.indices.size/3
    val normals=Array(faces) { f->
        val a=mesh.vertices[mesh.indices[f*3]]
        (mesh.vertices[mesh.indices[f*3+1]]-a).cross(mesh.vertices[mesh.indices[f*3+2]]-a).unit()
    }
    val owners=HashMap<Long,Int>()
    var sum=0.0;var count=0
    for(f in 0 until faces) for(j in 0..2) {
        val a=mesh.indices[f*3+j];val b=mesh.indices[f*3+(j+1)%3]
        val key=(minOf(a,b).toLong() shl 32) or maxOf(a,b).toLong()
        val other=owners.remove(key)
        if(other==null) owners[key]=f else {
            sum+=acos(normals[f].dot(normals[other]).coerceIn(-1f,1f))*RADIANS_TO_DEGREES;count++
        }
    }
    return if(count==0) 0f else (sum/count).toFloat()
}

/** Smooth or sharpen a surface without changing its topology, vertex order, colors or UVs.
 *
 * [amount] runs from -1 (sharpest) through 0 (the mesh itself) to 1 (smoothest).
 * Positive amounts apply Taubin lambda|mu filtering (uniform weights, no net shrinkage) with more iterations as the amount
 * grows. Negative amounts add back the detail a six-iteration Taubin pass removes (unsharp masking), scaled by -[amount].
 * No vertex moves farther than [maxDisplacement] from where it started (mesh height is normalised to 1; one voxel is about
 * .016). Vertices on open or non-manifold edges and vertices for which [protected] is true stay fixed, so joint
 * neighborhoods and rig weights are untouched. Sharpening amplifies noise as well as detail; that is what unsharp masking does.
 *
 * [valid] decides whether the result may be used (the engine passes the repair and intersection checks); if it rejects
 * the result, the original mesh is returned unchanged.
 */
fun smoothSurface(mesh:Mesh,amount:Float,maxDisplacement:Float=.02f,protected:(Vec3)->Boolean={false},
                  valid:(Mesh)->Boolean={true},checkpoint:()->Unit={}):Mesh {
    require(amount.isFinite() && amount in -1f..1f) { "Smoothing amount must be within -1..1." }
    require(maxDisplacement.isFinite() && maxDisplacement>0f)
    if(amount==0f) return mesh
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
    val result=Mesh(vertices,mesh.colors,mesh.indices)
    return if(valid(result)) result else mesh
}

/** True when [mesh] is still a manifold, repair-stable surface with no non-adjacent intersections: the check the engine
 * applies to simplified meshes, reused for smoothed ones.
 */
fun isCleanSurface(mesh:Mesh,checkpoint:()->Unit={}):Boolean = try {
    val repaired=repairMesh(mesh,checkpoint)
    repaired.vertices==mesh.vertices && repaired.indices.contentEquals(mesh.indices) &&
        firstNonAdjacentIntersection(mesh,checkpoint)==null
} catch(_:IllegalArgumentException) { false }
