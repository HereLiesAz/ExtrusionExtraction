package com.hereliesaz.extrusionextraction.shared

import org.w3c.dom.HTMLElement
import kotlin.math.exp
import kotlin.math.hypot

/** Mouse, touch and pen through one set of pointer events: one pointer drags, two pinch, the wheel zooms.
 * Coordinates are client pixels; the owner turns them into whatever its camera wants.
 */
internal class PointerGestures(
    private val target:HTMLElement,
    private val onDrag:(dx:Double,dy:Double)->Unit,
    private val onPinch:(factor:Double,centerX:Double,centerY:Double,dx:Double,dy:Double)->Unit,
    private val onWheel:(factor:Double,x:Double,y:Double)->Unit,
    private val onDoubleClick:((x:Double,y:Double)->Unit)?=null
) {
    private val pointers=linkedMapOf<Int,DoubleArray>()

    private fun snapshot():List<DoubleArray> = pointers.values.take(2).map { it.copyOf() }

    init {
        target.addEventListener("pointerdown",{ event->
            val e=event.asDynamic()
            pointers[e.pointerId as Int]=doubleArrayOf(e.clientX as Double,e.clientY as Double)
            try { target.asDynamic().setPointerCapture(e.pointerId) } catch(_:Throwable) {}
        })
        target.addEventListener("pointermove",{ event->
            val e=event.asDynamic()
            val last=pointers[e.pointerId as Int]
            if(last!=null) {
                val x=e.clientX as Double;val y=e.clientY as Double
                val before=snapshot()
                last[0]=x;last[1]=y
                if(pointers.size==1) onDrag(x-before[0][0],y-before[0][1])
                else if(pointers.size>=2) {
                    val after=snapshot()
                    val d0=hypot(before[0][0]-before[1][0],before[0][1]-before[1][1])
                    val d1=hypot(after[0][0]-after[1][0],after[0][1]-after[1][1])
                    val c0x=(before[0][0]+before[1][0])/2;val c0y=(before[0][1]+before[1][1])/2
                    val c1x=(after[0][0]+after[1][0])/2;val c1y=(after[0][1]+after[1][1])/2
                    if(d0>1.0) onPinch(d1/d0,c1x,c1y,c1x-c0x,c1y-c0y)
                }
            }
        })
        for(name in listOf("pointerup","pointercancel","lostpointercapture")) {
            target.addEventListener(name,{ event-> pointers.remove(event.asDynamic().pointerId as Int) })
        }
        val options=js("({passive:false})")
        target.asDynamic().addEventListener("wheel",{ event:dynamic->
            event.preventDefault()
            val unit=if(event.deltaMode==1) 16.0 else 1.0
            val delta=(event.deltaY as Double)*unit
            onWheel(exp(-delta*.0016),event.clientX as Double,event.clientY as Double)
        },options)
        onDoubleClick?.let { handler->
            target.addEventListener("dblclick",{ event-> val e=event.asDynamic();handler(e.clientX as Double,e.clientY as Double) })
        }
    }
}

/** Client point as a fraction of the element's box measured from its centre, the unit [ViewTransform] works in. */
internal fun fractionFromCenter(target:HTMLElement,clientX:Double,clientY:Double):Pair<Float,Float> {
    val box=target.getBoundingClientRect()
    val size=box.width.coerceAtLeast(1.0)
    return (((clientX-(box.left+box.width/2))/size).toFloat()) to (((clientY-(box.top+box.height/2))/box.height.coerceAtLeast(1.0)).toFloat())
}
