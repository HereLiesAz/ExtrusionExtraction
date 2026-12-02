package com.hereliesaz.extrusionextraction.shared

import kotlin.math.*

/** Reference limit bounds the retained image/depth arrays on mobile, not the number of generations. */
const val MAX_REFERENCES = 24

/** Shared-camera center agreement limit between windows, as a fraction of the typical shared depth.
 * Real DA3 windows on small cutout references disagree by up to ~15%; ten percent rejected them.
 */
const val WINDOW_OFFSET_TOLERANCE = .20f

/** Plan fixed-size inference windows, preserving at least two shared reference images. */
fun viewWindows(count:Int):List<IntRange> {
    require(count in VIEW_COUNT..MAX_REFERENCES)
    val result=mutableListOf(0 until VIEW_COUNT)
    while(result.last().last<count-1) {
        val start=min(result.last().first+2,count-VIEW_COUNT)
        result.add(start until start+VIEW_COUNT)
    }
    return result
}

/** Two inference windows cannot be aligned: their shared views disagree on depth, scale or camera pose, or share too
 * little foreground to compare. This is a property of the data, so [alignWindows] may skip a view because of it. It is an
 * [IllegalArgumentException] so strict callers that catch that type keep working; every other failure (a malformed window,
 * mismatched references, an engine error) is not an alignment disagreement and is never caught as one.
 */
class WindowAlignmentException(message:String):IllegalArgumentException(message)

private inline fun agreed(condition:Boolean,message:()->String) { if(!condition) throw WindowAlignmentException(message()) }

private fun median(values:List<Float>):Float {
    require(values.isNotEmpty()) { "No valid overlapping depths." }
    val s=values.sorted()
    return if(s.size%2==0) (s[s.size/2-1]+s[s.size/2])/2 else s[s.size/2]
}
private fun rotation(v:CameraView)=FloatArray(9){i->v.extrinsic[(i/3)*4+i%3]}
private fun transpose(m:FloatArray)=FloatArray(9){i->m[(i%3)*3+i/3]}
private fun multiply(a:FloatArray,b:FloatArray)=FloatArray(9){i->
    (0..2).sumOf { k->(a[i/3*3+k]*b[k*3+i%3]).toDouble() }.toFloat()
}
private fun transform(r:FloatArray,v:Vec3)=Vec3(
    r[0]*v.x+r[1]*v.y+r[2]*v.z,r[3]*v.x+r[4]*v.y+r[5]*v.z,r[6]*v.x+r[7]*v.y+r[8]*v.z)
private fun translation(v:CameraView)=Vec3(v.extrinsic[3],v.extrinsic[7],v.extrinsic[11])
private fun center(v:CameraView)=transform(transpose(rotation(v)),translation(v))*-1f
private fun norm(v:Vec3)=sqrt(v.dot(v))

/** Align one DA3 window into the established world frame using shared images.
 *
 * A similarity transform is necessary because independently inferred windows have
 * arbitrary global scales. Estimate scale from paired depth ratios in both
 * overlapping images, rotation from the first shared camera, and translation
 * from its center. Reject inconsistent depth/pose overlaps before fusing.
 * The first window remains the output reference; repeated views are not fused twice.
 */
fun appendWindow(established:List<CameraView>, start:Int, local:List<CameraView>):List<CameraView> {
    require(local.size==VIEW_COUNT && start>=0 && start+VIEW_COUNT>established.size) {
        "Window must hold $VIEW_COUNT views and start inside the established set."
    }
    val overlap=established.size-start
    require(overlap in 2 until VIEW_COUNT) { "Window must share 2 or 3 views with the established set." }
    val logScales=mutableListOf<Float>()
    val typicalDepths=mutableListOf<Float>()
    for(i in 0 until overlap) {
        val a=established[start+i];val b=local[i]
        require(a.image===b.image) { "Window references do not match." }
        val ratios=mutableListOf<Float>()
        for(y in 0 until IMAGE_SIZE step 14) for(x in 0 until IMAGE_SIZE step 14) {
            val pixel=y*IMAGE_SIZE+x
            if(a.reliable(pixel) && b.reliable(pixel)) {
                val ratio=ln(a.depth[pixel])-ln(b.depth[pixel])
                if(ratio.isFinite()) { ratios.add(ratio);typicalDepths.add(a.depth[pixel]) }
            }
        }
        agreed(ratios.size>=32) { "Insufficient foreground overlap between windows." }
        val m=median(ratios)
        agreed(median(ratios.map { abs(it-m) })<=.20f) { "Overlapping depths disagree." }
        logScales.add(m)
    }
    val logScale=median(logScales)
    agreed(logScales.all { abs(it-logScale)<=.20f }) { "Overlapping views disagree on scale." }
    val scale=exp(logScale)
    agreed(scale.isFinite() && scale>0f) { "Overlap scale out of range." }
    val globalAnchor=established[start];val localAnchor=local.first()
    val a=multiply(transpose(rotation(globalAnchor)),rotation(localAnchor))
    val offset=center(globalAnchor)-transform(a,center(localAnchor))*scale
    val depthTolerance=median(typicalDepths)*WINDOW_OFFSET_TOLERANCE
    for(i in 0 until overlap) {
        val global=established[start+i];val candidate=local[i]
        val predicted=multiply(rotation(candidate),transpose(a))
        val delta=multiply(predicted,transpose(rotation(global)))
        val angle=acos(((delta[0]+delta[4]+delta[8]-1f)/2f).coerceIn(-1f,1f))
        val distance=norm(transform(a,center(candidate))*scale+offset-center(global))
        agreed(angle.isFinite() && angle<=PI/12 && distance.isFinite() && distance<=depthTolerance) {
            "Camera poses disagree across windows. Reorder or replace overlapping views. " +
                "Shared view ${i+1}/$overlap: rotation ${(angle*180/PI).roundToInt()}° (limit 15°), " +
                "offset ${(distance*1000).roundToInt()/1000f} (limit ${(depthTolerance*1000).roundToInt()/1000f})."
        }
    }
    return established+local.drop(overlap).map { view ->
        val r=multiply(rotation(view),transpose(a))
        val t=translation(view)*scale-transform(r,offset)
        val extrinsic=floatArrayOf(r[0],r[1],r[2],t.x,r[3],r[4],r[5],t.y,r[6],r[7],r[8],t.z)
        CameraView(view.image,FloatArray(view.depth.size){view.depth[it]*scale},view.confidence,view.k,extrinsic)
    }
}

/** Views that survived window alignment, in order, with the original indices kept and those skipped (index, reason). */
class AlignedViews(val views:List<CameraView>,val kept:List<Int>,val skipped:List<Pair<Int,String>>)

/** Chain overlapping inference windows into one frame, without failing the whole run on one bad view.
 *
 * [infer] runs one four-view window over the given indices (into the ordered reference list) and returns cameras
 * whose images are those references. Windows advance two views at a time, as [viewWindows] does. When a window's
 * shared cameras disagree with the established frame (DA3 estimates them jointly with the new views, so a different
 * new pair can change the outcome), the next view is tried in place of the first new one; if nothing
 * aligns, the most recently accepted view (the likelier culprit, since it is now an anchor) is dropped when at least
 * four remain, otherwise the next pending view is dropped. Every drop is reported, numbered by [reference] (the caller's
 * own numbering, e.g. the user's original order); with [tolerant] false the first disagreement is rethrown unchanged
 * (the strict behaviour). Only a [WindowAlignmentException] counts as a disagreement: any other exception, including an
 * [IllegalArgumentException] from [infer] itself, propagates. Only views that serve as anchors
 * of a later window are cross-checked, so the last one or two views are validated by their own window alone.
 */
fun alignWindows(count:Int,infer:(List<Int>)->List<CameraView>,checkpoint:()->Unit={},progress:(String)->Unit={},
                 reference:(Int)->Int={ it+1 },tolerant:Boolean=true):AlignedViews {
    require(count in VIEW_COUNT..MAX_REFERENCES)
    val expected=viewWindows(count).size
    var established=infer((0 until VIEW_COUNT).toList())
    progress("Depth and cameras: 1/$expected windows complete")
    val kept=(0 until VIEW_COUNT).toMutableList()
    val pending=ArrayDeque((VIEW_COUNT until count).toList())
    val skipped=mutableListOf<Pair<Int,String>>()
    var window=1
    while(pending.isNotEmpty()) {
        checkpoint()
        var appended=false;var reason="camera poses disagree"
        for(k in 0 until minOf(pending.size,2)) {
            val fresh=pending.drop(k).take(VIEW_COUNT-2)
            val anchorCount=VIEW_COUNT-fresh.size
            progress("Estimating depth and cameras: window ${window+1}/$expected")
            try {
                val merged=appendWindow(established,established.size-anchorCount,infer(kept.takeLast(anchorCount)+fresh))
                repeat(k) { val dropped=pending.removeFirst();skipped.add(dropped to reason)
                    progress("Skipping reference ${reference(dropped)}: its camera disagrees with the others ($reason)") }
                repeat(fresh.size) { pending.removeFirst() }
                established=merged;kept.addAll(fresh);appended=true;window++
                progress("Depth and cameras: $window/$expected windows complete")
                break
            } catch(e:WindowAlignmentException) {
                if(!tolerant) throw e
                reason=e.message?.substringBefore(". ") ?: reason
            }
        }
        if(appended) continue
        if(kept.size>VIEW_COUNT) {
            val dropped=kept.removeAt(kept.lastIndex);established=established.dropLast(1);skipped.add(dropped to reason)
            progress("Skipping reference ${reference(dropped)}: it cannot be aligned with the later views ($reason)")
        } else {
            val dropped=pending.removeFirst();skipped.add(dropped to reason)
            progress("Skipping reference ${reference(dropped)}: it cannot be aligned with the others ($reason)")
        }
    }
    return AlignedViews(established,kept,skipped)
}
