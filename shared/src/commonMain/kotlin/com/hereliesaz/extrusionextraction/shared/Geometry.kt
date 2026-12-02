package com.hereliesaz.extrusionextraction.shared

import kotlin.math.*

/** A right-handed three-dimensional vector. Camera coordinates use positive depth. */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(v: Vec3) = Vec3(x+v.x,y+v.y,z+v.z)
    operator fun minus(v: Vec3) = Vec3(x-v.x,y-v.y,z-v.z)
    operator fun times(s: Float) = Vec3(x*s,y*s,z*s)
    fun dot(v: Vec3) = x*v.x+y*v.y+z*v.z
    fun cross(v: Vec3) = Vec3(y*v.z-z*v.y,z*v.x-x*v.z,x*v.y-y*v.x)
    /** This vector scaled to length one, or null when its length is not a finite value above 1e-10. */
    fun unitOrNull(): Vec3? { val d=sqrt(dot(this)); return if(d.isFinite() && d>1e-10f) this*(1f/d) else null }
    /** [unitOrNull], with +Y substituted for a degenerate vector. The substitute is an arbitrary direction, not a
     * computed one: use it only where a degenerate input has no meaning to protect (shading and tangent frames);
     * use [unitOrNull] wherever the direction is data (poses, face normals that feed a measure or a decision).
     */
    fun unit(): Vec3 = unitOrNull() ?: Vec3(0f,1f,0f)
    fun finite() = x.isFinite() && y.isFinite() && z.isFinite()
}

/** Input on the inference grid. Padding is unobserved, not evidence of empty space.
 * [sourceMask] distinguishes a supplied or inferred silhouette from transparent padding.
 */
class ViewImage(val name: String, val argb: IntArray,
                val sourceBounds:ReferenceBounds=ReferenceBounds(0,0,IMAGE_SIZE,IMAGE_SIZE),
                val sourceMask:Boolean=argb.any { it.ushr(24)<128 },
                val croppedForeground:Boolean=false) {
    init { require(argb.size == IMAGE_SIZE * IMAGE_SIZE) }
    /** Whether this grid pixel corresponds to the original reference image. */
    fun observed(index:Int):Boolean = sourceBounds.contains(index%IMAGE_SIZE,index/IMAGE_SIZE)
}
const val IMAGE_SIZE = 504
const val VIEW_COUNT = 4

/** DA3 depth, confidence, intrinsics and world-to-camera matrix for one input view. */
class CameraView(val image: ViewImage, val depth: FloatArray, val confidence: FloatArray,
                 val k: FloatArray, val extrinsic: FloatArray) {
    init {
        require(depth.size == IMAGE_SIZE*IMAGE_SIZE && confidence.size == depth.size)
        require(k.size == 9 && extrinsic.size == 12 && k.all { it.isFinite() } && extrinsic.all { it.isFinite() })
        require(k[0]>0 && k[4]>0)
    }
    fun camera(world: Vec3) = Vec3(
        extrinsic[0]*world.x+extrinsic[1]*world.y+extrinsic[2]*world.z+extrinsic[3],
        extrinsic[4]*world.x+extrinsic[5]*world.y+extrinsic[6]*world.z+extrinsic[7],
        extrinsic[8]*world.x+extrinsic[9]*world.y+extrinsic[10]*world.z+extrinsic[11])
    fun world(x: Int,y: Int,d: Float): Vec3 {
        val yy=(y-k[5])*d/k[4]
        val xx=((x-k[2])*d-k[1]*yy)/k[0]
        val a=xx-extrinsic[3]; val b=yy-extrinsic[7]; val c=d-extrinsic[11]
        return Vec3(extrinsic[0]*a+extrinsic[4]*b+extrinsic[8]*c,
            extrinsic[1]*a+extrinsic[5]*b+extrinsic[9]*c,
            extrinsic[2]*a+extrinsic[6]*b+extrinsic[10]*c)
    }
    fun foreground(i: Int) = image.argb[i].ushr(24)>127
    fun reliable(i: Int) = foreground(i) && depth[i].isFinite() && depth[i]>0f &&
        confidence[i].isFinite() && confidence[i]>0f
    fun pixel(p: Vec3): Int {
        if(p.z<=0f || !p.finite()) return -1
        val x=((k[0]*p.x+k[1]*p.y)/p.z+k[2]).roundToInt()
        val y=(k[4]*p.y/p.z+k[5]).roundToInt()
        return if(x in 0 until IMAGE_SIZE && y in 0 until IMAGE_SIZE) y*IMAGE_SIZE+x else -1
    }
}

/** Indexed triangular mesh with linear RGB vertex colors. */
class Mesh(val vertices: List<Vec3>, val colors: List<Vec3>, val indices: IntArray) {
    init { require(vertices.isNotEmpty() && vertices.size==colors.size && indices.isNotEmpty() &&
        indices.size%3==0 && indices.all { it in vertices.indices } &&
        vertices.all { it.finite() } && colors.all { it.finite() }) }
}
internal fun linear(c: Int): Float { val v=c/255f; return if(v<=.04045f) v/12.92f else ((v+.055f)/1.055f).pow(2.4f) }

/** Fusion tolerances for real calibrations. DA3 depth and pose disagree between views by a few voxels,
 * and its depth at silhouette edges mixes foreground and background. On one nine-image capture, hard single-view carving
 * plus thin truncation shattered the surface into dozens of fragments. That capture's calibrated views are not in this
 * repository and the diagnosis (offline, recorded in tasks/todo.md) has no script here; what a test can pin is the synthetic
 * equivalent in FusionTest (flying edge pixels, per-view depth biases, silhouette shifts), which fails on the old fusion.
 */
internal const val FUSION_EDGE_ERODE_PX = 4          // foreground pixels this close to the silhouette edge give no depth
internal const val FUSION_DEPTH_JUMP = .03f          // depth range over 5x5 above this fraction of depth marks an edge
internal const val FUSION_CARVE_TOLERANCE_PX = 8     // a pixel carves only if no foreground lies within this radius
internal const val FUSION_CARVE_VOTES = 2            // views that must agree before a voxel is carved away
/** Half-width of the truncation band, in voxels: each view's signed distance is clamped to plus or minus this, so views are
 * averaged only inside the band, and a sample further behind the surface than this contributes nothing. */
internal const val FUSION_TRUNCATION_VOXELS = 6
/** Surface vertices stay this far (fraction of a voxel edge) from grid corners, so neighbouring triangles
 * never collapse to near-zero area (which dropped them and left pinholes surface repair then rejected). */
internal const val FUSION_MIN_EDGE_T = .05f

/** Per-view pixel classes for fusion. [geometry]: trustworthy depth. [background]: confidently outside the subject. */
internal class FusionMask(val geometry: BooleanArray, val background: BooleanArray)

/** True where any [src] pixel within [radius] (square window) is set. Separable, via prefix sums. */
internal fun windowAny(src: BooleanArray, radius: Int): BooleanArray {
    val n=IMAGE_SIZE
    fun pass(input: BooleanArray, horizontal: Boolean): BooleanArray {
        val out=BooleanArray(n*n)
        val prefix=IntArray(n+1)
        for(line in 0 until n) {
            for(k in 0 until n) prefix[k+1]=prefix[k]+(if(input[if(horizontal) line*n+k else k*n+line]) 1 else 0)
            for(k in 0 until n) {
                val lo=max(0,k-radius);val hi=min(n,k+radius+1)
                out[if(horizontal) line*n+k else k*n+line]=prefix[hi]-prefix[lo]>0
            }
        }
        return out
    }
    return pass(pass(src,true),false)
}

internal fun fusionMask(v: CameraView): FusionMask {
    val n=IMAGE_SIZE
    val foreground=BooleanArray(n*n){ v.foreground(it) }
    val core=windowAny(BooleanArray(n*n){ !foreground[it] },FUSION_EDGE_ERODE_PX).let { edge -> BooleanArray(n*n){ !edge[it] } }
    val near=windowAny(foreground,FUSION_CARVE_TOLERANCE_PX)
    val geometry=BooleanArray(n*n)
    for(y in 0 until n) for(x in 0 until n) {
        val i=y*n+x
        if(!core[i] || !v.reliable(i)) continue
        var lo=Float.POSITIVE_INFINITY;var hi=Float.NEGATIVE_INFINITY
        for(dy in -2..2) for(dx in -2..2) {
            val nx=x+dx;val ny=y+dy
            if(nx !in 0 until n || ny !in 0 until n) continue
            val d=v.depth[ny*n+nx]
            if(d.isFinite() && d>0f) { if(d<lo) lo=d;if(d>hi) hi=d }
        }
        geometry[i]=hi-lo<FUSION_DEPTH_JUMP*v.depth[i]
    }
    return FusionMask(geometry,BooleanArray(n*n){ !near[it] })
}

/** Solidify the fused field: outside space that cannot reach the grid boundary through outside voxels
 * is an unobserved interior (the core beyond the truncation band, or a gap between inconsistent
 * surface layers), not free space, so it is set inside. Openings, such as an open-bottomed box, keep
 * their interior because the flood fill reaches it. 6-connected, iterative.
 */
internal fun fillEnclosedCavities(field: FloatArray, n: Int, checkpoint: () -> Unit = {}) {
    val reached=BooleanArray(field.size)
    val stack=IntArray(field.size)
    var top=0
    fun push(i:Int) { if(!reached[i] && field[i]>=0f) { reached[i]=true;stack[top++]=i } }
    for(a in 0 until n) for(b in 0 until n) {
        push((a*n+b)*n);push((a*n+b)*n+n-1)          // x faces
        push((a*n)*n+b);push(((a*n)+n-1)*n+b)        // y faces
        push(a*n+b);push((n-1)*n*n+a*n+b)            // z faces
    }
    var steps=0
    while(top>0) {
        if(++steps%65536==0) checkpoint()
        val i=stack[--top]
        val x=i%n;val y=i/n%n;val z=i/n/n
        if(x>0) push(i-1);if(x<n-1) push(i+1)
        if(y>0) push(i-n);if(y<n-1) push(i+n)
        if(z>0) push(i-n*n);if(z<n-1) push(i+n*n)
    }
    for(i in field.indices) if(field[i]>=0f && !reached[i]) field[i]=-1f
}

/** Passes of the [1,2,1]/4 field blur before meshing (sigma about .7 voxel per pass). One light pass ships. The blur lowers
 * face-normal roughness and leaves the fused extents essentially where they were; FusionTest
 * .fieldBlurMakesTheFusedSurfaceSmootherWithoutChangingItsShape pins both on a synthetic ellipsoid (width and depth within
 * .015 of the unblurred surface's, height within .03).
 *
 * It does remove volume, and that is intended: fusion inflates surfaces by about three voxels near silhouettes, and the blur
 * trims part of that. The offline record in tasks/todo.md (a Python experiment outside this repository, so not reproducible
 * here) has one pass lowering world-unit volume by about 22% on the real nine-image views (0.00046 to 0.00036) and about 16%
 * on the four-large-view set, while on a synthetic figure with known geometry it took volume over truth from 1.52 to 1.38,
 * toward the truth. More passes smooth further and would erase thin parts, but no measurement of that is kept, so none is
 * claimed; none leaves the grid's stair-stepping.
 */
internal const val FUSION_SMOOTH_PASSES = 1

/** Blur the signed field in place with [passes] separable [1,2,1]/4 passes (edges replicate). The outermost voxel layer
 * stays outside the surface, as fusion leaves it, so the mesh stays closed inside the grid.
 */
internal fun smoothField(field: FloatArray, n: Int, passes: Int, checkpoint: () -> Unit = {}) {
    require(passes>=0 && field.size==n*n*n)
    if(passes==0) return
    val line=FloatArray(n)
    repeat(passes) {
        for(axis in 0..2) {
            checkpoint()
            val stride=when(axis) { 0->1; 1->n; else->n*n }
            for(a in 0 until n) for(b in 0 until n) {
                val base=when(axis) { 0->(a*n+b)*n; 1->a*n*n+b; else->a*n+b }
                for(k in 0 until n) line[k]=field[base+k*stride]
                for(k in 0 until n) {
                    val lo=line[if(k>0) k-1 else 0];val hi=line[if(k<n-1) k+1 else n-1]
                    field[base+k*stride]=(lo+2f*line[k]+hi)*.25f
                }
            }
        }
    }
    for(a in 0 until n) for(b in 0 until n) {
        field[(a*n+b)*n]=1f;field[(a*n+b)*n+n-1]=1f
        field[a*n*n+b]=1f;field[(a*n+n-1)*n+b]=1f
        field[a*n+b]=1f;field[(n-1)*n*n+a*n+b]=1f
    }
}

/** A component is kept only if it has more than floor(this fraction x the largest component's face count) faces; a component
 * at or below that count is fusion dust, not a part. */
internal const val FUSION_MIN_FRAGMENT_FRACTION = .01f

/** Drop floating dust left by noisy calibration and renumber the surviving vertices. A component survives only if it has more
 * than floor([FUSION_MIN_FRAGMENT_FRACTION] x the largest component's faces) faces (so a mesh whose largest component has under
 * 100 faces drops nothing).
 * Returns the vertex indices kept (old index per new vertex) and the remapped triangles.
 */
internal fun dropFloatingFragments(vertexCount: Int, triangles: IntArray): Pair<IntArray, IntArray> {
    val parent=IntArray(vertexCount){it}
    fun find(a:Int):Int { var x=a;while(parent[x]!=x) { parent[x]=parent[parent[x]];x=parent[x] };return x }
    for(f in 0 until triangles.size/3) {
        val a=find(triangles[f*3]);val b=find(triangles[f*3+1]);val c=find(triangles[f*3+2])
        parent[b]=a;parent[find(c)]=a
    }
    val faces=HashMap<Int,Int>()
    for(f in 0 until triangles.size/3) { val root=find(triangles[f*3]);faces[root]=(faces[root] ?: 0)+1 }
    val limit=(faces.values.max()*FUSION_MIN_FRAGMENT_FRACTION).toInt()
    val keepFace=BooleanArray(triangles.size/3){ faces.getValue(find(triangles[it*3]))>limit }
    val renumber=IntArray(vertexCount){-1};val kept=mutableListOf<Int>();val out=ArrayList<Int>()
    for(f in keepFace.indices) if(keepFace[f]) for(k in 0..2) {
        val v=triangles[f*3+k]
        if(renumber[v]<0) { renumber[v]=kept.size;kept.add(v) }
        out.add(renumber[v])
    }
    return kept.toIntArray() to out.toIntArray()
}

/** Low and high bound of [values] with the lowest and highest 1% (by count, rounded down) ignored: the elements at sorted
 * positions size/100 and size-1-size/100. A few stray samples, such as a flying pixel that survived the edge filters, then
 * cannot stretch the voxel grid; with fewer than 100 values nothing is ignored and this is the minimum and maximum.
 */
internal fun trimmedBounds(values: List<Float>): Pair<Float,Float> {
    require(values.isNotEmpty())
    val sorted=values.sorted()
    return sorted[sorted.size/100] to sorted[sorted.size-1-sorted.size/100]
}

/** Confidence-weighted projective TSDF fusion, with transparent silhouette carving.
 * A bounded voxel grid controls memory use equally on Android and desktop. Marching
 * tetrahedra shares indexed edge vertices, avoiding per-view disconnected surfaces.
 * Unknown space is not treated as observed occupied volume.
 * The grid is sized from [trimmedBounds] of the sampled foreground depth points, per axis: the extreme 1% at each end is
 * ignored when placing the grid, so a few stray samples do not shrink every real part into a few voxels. The longest trimmed
 * extent spans resolution-6 voxels (a three-voxel margin each side, whose outermost layer is always left empty); a part that sticks out beyond the trimmed bounds and that
 * margin is clipped by the grid, not recovered.
 * The returned calibration frame retains the exact inverse of mesh normalization.
 */
fun fuse(views: List<CameraView>, resolution: Int = 72, smoothPasses: Int = FUSION_SMOOTH_PASSES,
         checkpoint: () -> Unit = {}): ReconstructedSurface {
    require(views.size in VIEW_COUNT..MAX_REFERENCES && resolution in 32..128)
    val masks=views.map(::fusionMask)
    val samples=mutableListOf<Vec3>()
    for((vi,v) in views.withIndex()) for(y in 0 until IMAGE_SIZE step 8) for(x in 0 until IMAGE_SIZE step 8) {
        val i=y*IMAGE_SIZE+x
        if(masks[vi].geometry[i]) v.world(x,y,v.depth[i]).let { if(it.finite()) samples.add(it) }
    }
    require(samples.size>=32) { "Insufficient valid foreground depth." }
    val (lx,hx)=trimmedBounds(samples.map { it.x }); val (ly,hy)=trimmedBounds(samples.map { it.y })
    val (lz,hz)=trimmedBounds(samples.map { it.z })
    val span=max(hx-lx,max(hy-ly,hz-lz))
    require(span.isFinite() && span>1e-6f) { "Degenerate reconstruction bounds." }
    val n=resolution+1
    val spacing=span/(resolution-6)
    val center=Vec3((lx+hx)/2,(ly+hy)/2,(lz+hz)/2)
    val origin=center-Vec3(1f,1f,1f)*(spacing*resolution/2)
    val trunc=spacing*FUSION_TRUNCATION_VOXELS
    val field=FloatArray(n*n*n){1f}
    fun index(x:Int,y:Int,z:Int)=(z*n+y)*n+x
    fun point(i:Int)=origin+Vec3((i%n).toFloat(),(i/n%n).toFloat(),(i/n/n).toFloat())*spacing
    for(z in 1 until resolution) {
        checkpoint()
        for(y in 1 until resolution) for(x in 1 until resolution) {
            val i=index(x,y,z); val world=point(i)
            var sum=0f; var weight=0f; var votes=0
            for((vi,v) in views.withIndex()) {
                val camera=v.camera(world); val px=v.pixel(camera)
                if(px<0 || !v.image.observed(px)) continue
                val mask=masks[vi]
                if(mask.background[px]) { if(++votes>=FUSION_CARVE_VOTES) break; continue }
                if(!mask.geometry[px]) continue
                val sdf=v.depth[px]-camera.z
                if(sdf < -trunc) continue
                val w=v.confidence[px].coerceIn(.01f,10f)
                sum+=(sdf/trunc).coerceIn(-1f,1f)*w
                weight+=w
            }
            if(votes<FUSION_CARVE_VOTES && weight>0f) field[i]=sum/weight
        }
    }
    fillEnclosedCavities(field,n,checkpoint)
    smoothField(field,n,smoothPasses,checkpoint)
    val vertices=mutableListOf<Vec3>(); val colors=mutableListOf<Vec3>(); val triangles=mutableListOf<Int>()
    val cache=mutableMapOf<Long,Int>()
    fun color(world:Vec3):Vec3 {
        var best=Float.POSITIVE_INFINITY; var rgb=0xffaaaaaa.toInt()
        for(v in views) {
            val c=v.camera(world); val px=v.pixel(c)
            if(px>=0 && v.reliable(px)) {
                val err=abs(v.depth[px]-c.z)
                if(err<best) { best=err; rgb=v.image.argb[px] }
            }
        }
        return Vec3(linear(rgb ushr 16 and 255),linear(rgb ushr 8 and 255),linear(rgb and 255))
    }
    fun edge(a:Int,b:Int):Int {
        val low=min(a,b); val high=max(a,b); val key=(low.toLong() shl 32) or high.toLong()
        return cache.getOrPut(key) {
            val t=(field[a]/(field[a]-field[b])).coerceIn(FUSION_MIN_EDGE_T,1f-FUSION_MIN_EDGE_T)
            val world=point(a)+(point(b)-point(a))*t
            val v=views.first().camera(world)
            vertices.add(Vec3(v.x,-v.y,-v.z)); colors.add(color(world)); vertices.lastIndex
        }
    }
    // The same body diagonal in every cube ensures shared-face triangulation.
    val tetra=arrayOf(intArrayOf(0,5,1,6),intArrayOf(0,1,2,6),intArrayOf(0,2,3,6),
        intArrayOf(0,3,7,6),intArrayOf(0,7,4,6),intArrayOf(0,4,5,6))
    fun triangle(a:Int,b:Int,c:Int,out:Vec3) {
        val normal=(vertices[b]-vertices[a]).cross(vertices[c]-vertices[a])
        if(normal.dot(normal)<1e-20f) return
        val camera=views.first()
        val direction=camera.camera(out)-camera.camera(Vec3(0f,0f,0f))
        val outward=Vec3(direction.x,-direction.y,-direction.z)
        triangles.add(a)
        if(normal.dot(outward)>=0) { triangles.add(b);triangles.add(c) }
        else { triangles.add(c);triangles.add(b) }
    }
    for(z in 0 until resolution) {
        checkpoint()
        for(y in 0 until resolution) for(x in 0 until resolution) {
            val corners=intArrayOf(index(x,y,z),index(x+1,y,z),index(x+1,y+1,z),index(x,y+1,z),
                index(x,y,z+1),index(x+1,y,z+1),index(x+1,y+1,z+1),index(x,y+1,z+1))
            if(corners.all { field[it]>=0 } || corners.all { field[it]<0 }) continue
            for(t in tetra) {
                val inside=t.map { corners[it] }.filter { field[it]<0 }
                val outside=t.map { corners[it] }.filter { field[it]>=0 }
                if(inside.isEmpty() || outside.isEmpty()) continue
                val out=outside.map(::point).reduce(Vec3::plus)*(1f/outside.size)-
                    inside.map(::point).reduce(Vec3::plus)*(1f/inside.size)
                if(inside.size==1) triangle(edge(inside[0],outside[0]),edge(inside[0],outside[1]),edge(inside[0],outside[2]),out)
                else if(outside.size==1) triangle(edge(inside[0],outside[0]),edge(inside[1],outside[0]),edge(inside[2],outside[0]),out)
                else {
                    val a=edge(inside[0],outside[0]); val b=edge(inside[0],outside[1])
                    val c=edge(inside[1],outside[1]); val d=edge(inside[1],outside[0])
                    triangle(a,b,c,out); triangle(a,c,d,out)
                }
            }
        }
    }
    require(triangles.isNotEmpty()) { "No surface recovered. Use overlapping, isolated reference views." }
    val (keptVertices,keptTriangles)=dropFloatingFragments(vertices.size,triangles.toIntArray())
    val solid=keptVertices.map { vertices[it] }; val solidColors=keptVertices.map { colors[it] }
    val minY=solid.minOf { it.y }; val height=solid.maxOf { it.y }-minY
    require(height>1e-6f)
    val midX=(solid.minOf { it.x }+solid.maxOf { it.x })/2
    val midZ=(solid.minOf { it.z }+solid.maxOf { it.z })/2
    val offset=Vec3(midX,minY,midZ)
    val mesh=Mesh(solid.map { (it-offset)*(1f/height) },solidColors,keptTriangles)
    return ReconstructedSurface(mesh,ReconstructionFrame(views.first(),offset,height,spacing))
}
