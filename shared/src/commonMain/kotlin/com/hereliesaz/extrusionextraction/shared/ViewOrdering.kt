package com.hereliesaz.extrusionextraction.shared

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.abs
import kotlin.math.roundToLong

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

/** Views closer than this in azimuth carry almost no new information and destabilise overlap checks. */
const val DUPLICATE_VIEW_DEGREES = 10.0

/** Result of viewpoint planning: [order] indexes the views to use; each [skipped] pair is
 * (skipped view, kept view at the same viewpoint). Indices refer to the original input list. */
class ViewPlan(val order:List<Int>,val skipped:List<Pair<Int,Int>>)

/** Whole degrees; kotlin.math only, since this file is compiled for Kotlin/JS too. */
private fun degrees(radians:Double):Long = (radians*180/PI).roundToLong()

private fun separation(a:Double,b:Double):Double {
    val d=abs(a-b)%(2*PI)
    return minOf(d,2*PI-d)
}

/** Skip views at the same viewpoint as an earlier kept view (earlier input wins, so the first view
 * always survives). Never skips below [VIEW_COUNT] views: the least redundant skipped views return.
 */
fun planViews(angles:List<Double>,duplicateDegrees:Double=DUPLICATE_VIEW_DEGREES):ViewPlan {
    val limit=duplicateDegrees*PI/180
    val kept=mutableListOf<Int>();val dropped=mutableListOf<Int>()
    for(i in angles.indices) if(kept.all { separation(angles[i],angles[it])>=limit }) kept.add(i) else dropped.add(i)
    while(kept.size<VIEW_COUNT && dropped.isNotEmpty()) {
        val back=dropped.maxBy { d->kept.minOf { separation(angles[d],angles[it]) } }
        dropped.remove(back);kept.add(back)
    }
    val order=orderByAzimuth(kept.map { angles[it] }).map { kept[it] }
    val skipped=dropped.map { d->d to kept.minBy { separation(angles[d],angles[it]) } }
    return ViewPlan(order,skipped)
}

/** Windows per measurement round are independent, so each round is a separate estimate of every azimuth. */
const val ORDER_ROUNDS = 3

/** Smallest circular separation between two azimuths, in radians. */
internal fun azimuthSeparation(a:Double,b:Double)=separation(a,b)

/** Robust centre of several azimuth estimates: the estimate closest to all the others (the circular
 * medoid), then the mean of every estimate within [AGREEMENT_DEGREES] of it. One outlier cannot move the result.
 */
fun consensusAzimuth(estimates:List<Double>):Double {
    require(estimates.isNotEmpty())
    if(estimates.size<3) return estimates.first()
    val medoid=estimates.minBy { e->estimates.sumOf { separation(e,it) } }
    val near=estimates.filter { separation(it,medoid)<=AGREEMENT_DEGREES*PI/180 }
    var x=0.0;var y=0.0
    for(a in near) { x+=kotlin.math.cos(a-medoid);y+=kotlin.math.sin(a-medoid) }
    val tau=2*PI
    return (((medoid+atan2(y,x))%tau)+tau)%tau
}

private const val AGREEMENT_DEGREES = 30.0

/** Window groups for [rounds] measurement rounds. Each group is built greedily from the views that have
 * shared a window with its members least often, so a view meets new companions in every round.
 * (Fixed strides were tried first: a stride and its mirror produce the same groups, which let duplicated
 * estimates outvote the rest.)
 */
internal fun roundGroups(others:List<Int>,rounds:Int,size:Int=VIEW_COUNT-1):List<List<List<Int>>> {
    val together=HashMap<Pair<Int,Int>,Int>()
    fun seen(a:Int,b:Int)=together[minOf(a,b) to maxOf(a,b)]?:0
    return List(rounds) {
        val left=others.toMutableList();val groups=mutableListOf<List<Int>>()
        while(left.isNotEmpty()) {
            val group=mutableListOf(left.removeAt(0))
            while(group.size<size && left.isNotEmpty()) {
                val next=left.minBy { c->group.sumOf { seen(it,c) } }
                left.remove(next);group.add(next)
            }
            for(i in group.indices) for(j in i+1 until group.size) {
                val key=minOf(group[i],group[j]) to maxOf(group[i],group[j])
                together[key]=(together[key]?:0)+1
            }
            groups.add(group)
        }
        groups
    }
}

/** Estimate a viewpoint order, and skip duplicate viewpoints, from DA3 poses without user input.
 *
 * [infer] runs one four-view window and returns cameras whose [CameraView.image] are the supplied
 * (possibly masked) images. Every window contains the first reference plus three others, so each
 * view's azimuth is measured against the first view inside one window's own coordinate frame.
 * No cross-window alignment is used: independent DA3 windows can disagree on pose and scale, and
 * only the relative azimuth within a window is needed. A short final group is padded with views
 * already measured; the padding's estimates are ignored.
 *
 * DA3 mis-places ambiguous views (blank backs look like fronts), and one window's mistake would
 * misorder the capture. The measurement is therefore repeated for up to [rounds] rounds in which each
 * view meets different companions, and [consensusAzimuth] takes the robust centre of the estimates.
 */
fun estimateViewOrder(images:List<ViewImage>,masked:List<ViewImage>,
                      infer:(List<ViewImage>,List<ViewImage>)->List<CameraView>,
                      checkpoint:()->Unit={},progress:(String)->Unit={},rounds:Int=ORDER_ROUNDS):ViewPlan {
    require(images.size in VIEW_COUNT..MAX_REFERENCES && masked.size==images.size)
    require(rounds>=1)
    val others=(1 until images.size).toList()
    // One group holds every other view: a second round would run the identical window again.
    val effectiveRounds=if(others.size<=VIEW_COUNT-1) 1 else rounds
    val estimates=List(images.size){mutableListOf<Double>()}
    val schedule=roundGroups(others,effectiveRounds)
    val total=schedule.sumOf { it.size }
    var done=0
    for(roundGroupList in schedule) {
        for(group in roundGroupList) {
            checkpoint()
            progress("Estimating viewpoints: window ${++done}/$total")
            val padding=others.filter { it !in group }.take(VIEW_COUNT-1-group.size)
            val window=listOf(0)+group+padding
            val azimuth=viewAzimuths(infer(window.map { images[it] },window.map { masked[it] }).map(::viewPose))
            for((i,view) in group.withIndex()) estimates[view].add(azimuth[i+1])
        }
    }
    val angle=DoubleArray(images.size)
    for(view in others) angle[view]=consensusAzimuth(estimates[view])
    // Azimuths are logged so unreliable references (e.g. blank backs DA3 cannot tell from fronts) are visible.
    for(view in others) progress("Reference ${view+1}: azimuth ${degrees(angle[view])}°"+
        if(estimates[view].size>1) " (estimates "+estimates[view].joinToString(", ") { "${degrees(it)}°" }+")" else "")
    val plan=planViews(angle.toList())
    for((view,kept) in plan.skipped) progress("Skipping reference ${view+1}: same viewpoint as reference ${kept+1} (${degrees(separation(angle[view],angle[kept]))}°)")
    progress("Viewpoint order: "+plan.order.joinToString(", ") { (it+1).toString() })
    return plan
}
