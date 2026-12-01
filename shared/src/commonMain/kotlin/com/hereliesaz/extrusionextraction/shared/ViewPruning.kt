package com.hereliesaz.extrusionextraction.shared

import kotlin.math.roundToInt

/** A surface with at least this share of its faces in one piece is accepted as it is. */
const val PRUNE_GOOD_SHARE = .95f
/** A view is only dropped when removing it raises the one-piece share by at least this much. */
const val PRUNE_MIN_GAIN = .03f
/** Cells used for the trial fusions; coarse on purpose, only connectivity is read. */
const val PRUNE_CELLS = 32

/** A view removed by [pruneInconsistentViews] and the one-piece share with and without it. */
class DroppedView(val view:CameraView,val before:Float,val after:Float)

class PrunedViews(val views:List<CameraView>,val dropped:List<DroppedView>)

/** Share of the fused surface in one piece; a failed fusion counts as none. */
private fun fusedShare(views:List<CameraView>,checkpoint:()->Unit):Float =
    try { fuse(views,PRUNE_CELLS,checkpoint).largestPiece } catch(_:IllegalArgumentException) { 0f }

/** Drop calibrated views that make the fused surface fall apart, without asking the user which.
 *
 * DA3 can place an ambiguous view (a blank back that looks like a front) at the wrong pose; fused with the
 * others it leaves a detached second copy of a body part. Trial fusions with each view left out show which view
 * is responsible. The first view is never dropped, at least [VIEW_COUNT] views remain, at most a quarter of the
 * views go, and a drop must raise the one-piece share by [PRUNE_MIN_GAIN], so a surface that is already
 * one piece, or a set of views that all look alike, is left alone. Evaluated on one capture; see tasks/todo.md.
 */
fun pruneInconsistentViews(views:List<CameraView>,checkpoint:()->Unit={},progress:(Int,Int)->Unit={ _,_->},
                           share:(List<CameraView>)->Float={ fusedShare(it,checkpoint) }):PrunedViews {
    val kept=views.toMutableList();val dropped=mutableListOf<DroppedView>()
    if(kept.size<=VIEW_COUNT) return PrunedViews(kept,dropped)
    var current=share(kept)
    val limit=views.size/4
    while(dropped.size<limit && current<PRUNE_GOOD_SHARE && kept.size>VIEW_COUNT) {
        var best:Pair<CameraView,Float>?=null
        for((i,candidate) in kept.withIndex()) {
            if(i==0) continue
            checkpoint();progress(i,kept.size-1)
            val trial=share(kept.filter { it!==candidate })
            if(best==null || trial>best.second) best=candidate to trial
        }
        val (view,after)=best ?: break
        if(after-current<PRUNE_MIN_GAIN) break
        kept.remove(view);dropped.add(DroppedView(view,current,after));current=after
    }
    return PrunedViews(kept,dropped)
}

internal fun percent(share:Float)="${(share*100).roundToInt()}%"
