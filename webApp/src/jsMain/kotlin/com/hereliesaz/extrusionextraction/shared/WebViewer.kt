package com.hereliesaz.extrusionextraction.shared

import kotlinx.browser.document
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLElement

/** In-page viewer for one reference: wheel or pinch zooms about the pointer, a drag pans, keys do the same without
 * a pointer. It is a viewer, not a question: Escape or Close leaves it and nothing is asked or decided.
 * While it is open the page behind is inert, so focus cannot leave it.
 */
internal class ReferenceViewer(private val page:HTMLElement) {
    private val root=document.createElement("div") as HTMLElement
    private val frame=document.createElement("div") as HTMLElement
    private val canvas=document.createElement("canvas") as HTMLCanvasElement
    private val close=document.createElement("button") as HTMLElement
    private var view=ViewTransform()
    private var closed:()->Unit={}

    val isOpen:Boolean get()=!root.hasAttribute("hidden")
    /** Current camera, for tests and for the transform written to the canvas. */
    val transform:ViewTransform get()=view

    init {
        root.id="viewer";root.className="viewer"
        root.setAttribute("role","dialog");root.setAttribute("aria-modal","true");root.setAttribute("hidden","")
        frame.className="viewer-frame";frame.id="viewerFrame"
        frame.setAttribute("tabindex","0");frame.setAttribute("role","img")
        canvas.width=IMAGE_SIZE;canvas.height=IMAGE_SIZE;canvas.setAttribute("aria-hidden","true")
        frame.appendChild(canvas)
        close.id="viewerClose";close.setAttribute("type","button");close.textContent="Close"
        close.addEventListener("click",{ dismiss() })
        root.appendChild(frame);root.appendChild(close)
        root.addEventListener("keydown",{ event-> keyboard(event.asDynamic()) })
        // A press on the dim area (not the image, not Close) leaves.
        root.addEventListener("click",{ event-> if(event.target===root) dismiss() })
        PointerGestures(frame,
            onDrag={ dx,dy-> val box=frame.getBoundingClientRect();pan(dx/box.width,dy/box.height) },
            onPinch={ factor,cx,cy,dx,dy->
                val (fx,fy)=fractionFromCenter(frame,cx,cy)
                val box=frame.getBoundingClientRect()
                view=view.zoomedAround(factor.toFloat(),fx,fy).pannedBy((dx/box.width).toFloat(),(dy/box.height).toFloat());apply()
            },
            onWheel={ factor,x,y-> val (fx,fy)=fractionFromCenter(frame,x,y);view=view.zoomedAround(factor.toFloat(),fx,fy);apply() },
            onDoubleClick={ x,y-> val (fx,fy)=fractionFromCenter(frame,x,y);view=view.doubleTapped(fx,fy);apply() })
        document.body!!.appendChild(root)
    }

    private fun pan(dx:Double,dy:Double) { view=view.pannedBy(dx.toFloat(),dy.toFloat());apply() }

    private fun apply() {
        val box=frame.getBoundingClientRect()
        canvas.style.transform="translate(${view.panX*box.width}px,${view.panY*box.height}px) scale(${view.zoom})"
    }

    fun open(source:HTMLCanvasElement,label:String,onClosed:()->Unit) {
        closed=onClosed
        view=ViewTransform()
        root.setAttribute("aria-label",label);frame.setAttribute("aria-label",label)
        canvas.getContext("2d").asDynamic().drawImage(source,0,0)
        root.removeAttribute("hidden")
        page.asDynamic().inert=true
        apply()
        frame.focus()
    }

    fun dismiss() {
        if(!isOpen) return
        root.setAttribute("hidden","")
        page.asDynamic().inert=false
        closed()
    }

    private fun keyboard(e:dynamic) {
        when(e.key as String) {
            "Escape"->{ e.preventDefault();dismiss() }
            "Tab"->{
                val active=document.activeElement
                if(e.shiftKey==true && active===frame) { e.preventDefault();close.focus() }
                else if(e.shiftKey!=true && active===close) { e.preventDefault();frame.focus() }
                else if(active!==frame && active!==close) { e.preventDefault();frame.focus() }
            }
            "+","="->{ e.preventDefault();view=view.zoomedAround(1.25f,0f,0f);apply() }
            "-","_"->{ e.preventDefault();view=view.zoomedAround(.8f,0f,0f);apply() }
            "0"->{ e.preventDefault();view=ViewTransform();apply() }
            "ArrowLeft"->{ if(active(frame)) { e.preventDefault();pan(.05,0.0) } }
            "ArrowRight"->{ if(active(frame)) { e.preventDefault();pan(-.05,0.0) } }
            "ArrowUp"->{ if(active(frame)) { e.preventDefault();pan(0.0,.05) } }
            "ArrowDown"->{ if(active(frame)) { e.preventDefault();pan(0.0,-.05) } }
        }
    }
    private fun active(element:HTMLElement)=document.activeElement===element
}
