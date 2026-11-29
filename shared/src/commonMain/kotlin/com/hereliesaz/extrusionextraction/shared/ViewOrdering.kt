package com.hereliesaz.extrusionextraction.shared

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.abs

/** Optical center, viewing direction and image-down direction in one world frame. */
class ViewPose(val center:Vec3,val forward:Vec3,val down:Vec3)

/** Extract a pose from a DA3 world-to-camera matrix (row-major 3x4). */
fun viewPose(view:CameraView):ViewPose {
    val e=view.extrinsic
    val center=Vec3(-(e[0]*e[3]+e[4]*e[7]+e[8]*e[11]),-(e[1]*e[3]+e[5]*e[7]+e[9]*e[11]),-(e[2]*e[3]+e[6]*e[7]+e[10]*e[11]))
    return ViewPose(center,Vec3(e[8],e[9],e[10]).unit(),Vec3(e[4],e[5],e[6]).unit())
}

/** Point closest to every optical axis, in the least-squares sense. Parallel axes fall back to the mean center. */
private fun subjectPoint(poses:List<ViewPose>):Vec3 {
    val a=Array(3){DoubleArray(3)};val b=DoubleArray(3)
    for(p in poses) {
        val f=doubleArrayOf(p.forward.x.toDouble(),p.forward.y.toDouble(),p.forward.z.toDouble())
        val c=doubleArrayOf(p.center.x.toDouble(),p.center.y.toDouble(),p.center.z.toDouble())
        for(i in 0..2) for(j in 0..2) {
            val m=(if(i==j) 1.0 else 0.0)-f[i]*f[j]
            a[i][j]+=m;b[i]+=m*c[j]
        }
    }
    fun det(m:Array<DoubleArray>)=m[0][0]*(m[1][1]*m[2][2]-m[1][2]*m[2][1])-
        m[0][1]*(m[1][0]*m[2][2]-m[1][2]*m[2][0])+m[0][2]*(m[1][0]*m[2][1]-m[1][1]*m[2][0])
    val d=det(a)
    if(abs(d)<1e-6*poses.size) {
        val s=poses.fold(Vec3(0f,0f,0f)) { acc,p->acc+p.center }
        return s*(1f/poses.size)
    }
    val x=DoubleArray(3){k->det(Array(3){i->DoubleArray(3){j->if(j==k) b[i] else a[i][j]}})/d}
    return Vec3(x[0].toFloat(),x[1].toFloat(),x[2].toFloat())
}

/** Azimuth of every pose about the subject, relative to pose [first] (which gets 0), in [0, 2π).
 * Cameras are assumed roughly upright; only the rotation about the mean up axis is used.
 */
fun viewAzimuths(poses:List<ViewPose>,first:Int=0):List<Double> {
    require(poses.size>=2 && first in poses.indices) { "Need at least two poses." }
    val subject=subjectPoint(poses)
    val up=poses.fold(Vec3(0f,0f,0f)) { acc,p->acc+p.down }.unit()*-1f
    fun flat(v:Vec3)=v-up*v.dot(up)
    val reference=flat(poses[first].center-subject)
    val e1=if(reference.dot(reference)<1e-12f) up.cross(Vec3(1f,0f,0f)).unit() else reference.unit()
    val e2=up.cross(e1)
    val tau=2*PI
    return poses.map { p->
        val d=flat(p.center-subject)
        val a=atan2(d.dot(e2).toDouble(),d.dot(e1).toDouble())
        ((a%tau)+tau)%tau
    }
}

/** Order views so neighbouring references are neighbouring viewpoints.
 *
 * The first view stays first (the app asks for the upright front view first). The walk then
 * proceeds in whichever direction reaches its nearest neighbour sooner, so overlapping
 * inference windows share similar viewpoints.
 */
fun orderByAzimuth(angles:List<Double>,first:Int=0):List<Int> {
    require(angles.size>=2 && first in angles.indices)
    val tau=2*PI
    fun ahead(i:Int)=((angles[i]-angles[first])%tau+tau)%tau
    val others=angles.indices.filter { it!=first }
    val forward=others.minOf(::ahead)
    val backward=others.minOf { tau-ahead(it) }
    return listOf(first)+if(forward<=backward) others.sortedBy(::ahead) else others.sortedByDescending(::ahead)
}

fun orderViewsByAzimuth(poses:List<ViewPose>,first:Int=0):List<Int> = orderByAzimuth(viewAzimuths(poses,first),first)

/** Estimate a viewpoint order from DA3 poses without any user-supplied order.
 *
 * [infer] runs one four-view window and returns cameras whose [CameraView.image] are the supplied
 * (possibly masked) images. Every window contains the first reference plus three others, so each
 * view's azimuth is measured against the first view inside one window's own coordinate frame.
 * No cross-window alignment is used: independent DA3 windows can disagree on pose and scale, and
 * only the relative azimuth within a window is needed. A short final group is padded with views
 * already measured; the padding's estimates are ignored.
 */
fun estimateViewOrder(images:List<ViewImage>,masked:List<ViewImage>,
                      infer:(List<ViewImage>,List<ViewImage>)->List<CameraView>,
                      checkpoint:()->Unit={},progress:(String)->Unit={}):List<Int> {
    require(images.size in VIEW_COUNT..MAX_REFERENCES && masked.size==images.size)
    val others=(1 until images.size).toList()
    val groups=others.chunked(VIEW_COUNT-1)
    val angle=DoubleArray(images.size)
    for((g,group) in groups.withIndex()) {
        checkpoint()
        progress("Estimating viewpoints: window ${g+1}/${groups.size}")
        val padding=others.filter { it !in group }.take(VIEW_COUNT-1-group.size)
        val window=listOf(0)+group+padding
        val azimuth=viewAzimuths(infer(window.map { images[it] },window.map { masked[it] }).map(::viewPose))
        for((i,view) in group.withIndex()) angle[view]=azimuth[i+1]
    }
    val order=orderByAzimuth(angle.toList())
    progress("Viewpoint order: "+order.joinToString(", ") { (it+1).toString() })
    return order
}
