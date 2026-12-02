package com.hereliesaz.extrusionextraction.shared

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/** Pure maths behind the touch gestures, kept free of Compose so it is unit-tested directly.
 * Pan is measured in fractions of the square viewport, from its centre, so it is resolution independent.
 */
internal const val MIN_ZOOM = 1f
internal const val MAX_ZOOM = 8f

/** Preview camera on top of yaw/pitch: uniform [zoom] and a screen-space pan of the model centre. */
internal data class ViewTransform(val zoom:Float=1f,val panX:Float=0f,val panY:Float=0f) {
    /** Largest pan that keeps the model reachable: none at 1x, growing with the magnification. */
    private fun limit(z:Float)=(z-1f)*.5f

    private fun clamped(z:Float,x:Float,y:Float):ViewTransform {
        val zoom=z.coerceIn(MIN_ZOOM,MAX_ZOOM);val l=limit(zoom)
        return ViewTransform(zoom,x.coerceIn(-l,l),y.coerceIn(-l,l))
    }

    /** Scales by [factor] keeping the model point under ([focusX],[focusY]) fixed on screen. */
    fun zoomedAround(factor:Float,focusX:Float,focusY:Float):ViewTransform {
        val target=(zoom*factor).coerceIn(MIN_ZOOM,MAX_ZOOM)
        val k=target/zoom
        return clamped(target,focusX-(focusX-panX)*k,focusY-(focusY-panY)*k)
    }

    fun pannedBy(dx:Float,dy:Float)=clamped(zoom,panX+dx,panY+dy)

    /** True at the identity view, where a double tap magnifies instead of resetting. */
    val isIdentity get()=zoom<=MIN_ZOOM+1e-3f
}

/** Double-tap: magnify around the tap when at rest, otherwise return to the whole model. */
internal fun ViewTransform.doubleTapped(focusX:Float,focusY:Float,magnification:Float=2.5f)=
    if(isIdentity) zoomedAround(magnification,focusX,focusY) else ViewTransform()

/** Exponential fling decay: velocity (per second) after [dt] seconds, zero once below [stop]. */
internal fun decayedVelocity(v:Float,dt:Float,friction:Float=4.2f,stop:Float=.02f):Float {
    val next=v*exp(-friction*dt)
    return if(abs(next)<stop) 0f else next
}

/** Slot a long-pressed item lands in after being dragged [offset] pixels along a strip of equal [extent] slots. */
internal fun reorderTarget(from:Int,offset:Float,extent:Float,count:Int):Int {
    require(count>0 && extent>0f && from in 0 until count)
    return (from+(offset/extent).roundToInt()).coerceIn(0,count-1)
}

/** Detent chosen when a sheet is released: the nearest detent to where its velocity carries it.
 * [heights] are the detent heights in pixels (any order); [velocity] is height change per second (up positive).
 */
internal fun snapDetent(height:Float,velocity:Float,heights:List<Float>,lookahead:Float=.18f):Int {
    require(heights.isNotEmpty())
    val projected=height+velocity*lookahead
    return heights.indices.minByOrNull { abs(heights[it]-projected) }!!
}

/** Swipe past this fraction of a thumbnail's width to dismiss it. */
internal const val DISMISS_FRACTION = .45f

internal fun swipeDismisses(offset:Float,extent:Float)=extent>0f && abs(offset)>=extent*DISMISS_FRACTION

/** Put [image] back at [index] (clamped), retaining the list object when it is already present. */
internal fun restoreReference(images:List<ViewImage>,image:ViewImage,index:Int):List<ViewImage> =
    if(images.any { it===image }) images else images.toMutableList().apply { add(index.coerceIn(0,size),image) }
