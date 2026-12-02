package com.hereliesaz.extrusionextraction.shared

import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import org.w3c.dom.HTMLElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkspaceBehaviourTest {
    private val four=listOf("front.jpg","left.jpg","back.jpg","right.jpg")
    private fun noDisabled() {
        assertEquals(0,Page.all("[disabled]").size,"no element carries the disabled attribute")
        assertEquals(emptyList(),Page.all("button, input, select, a").filter { it.asDynamic().disabled==true })
    }
    private fun key(target:HTMLElement,key:String,shift:Boolean=false) {
        val init=js("({})");init.key=key;init.shiftKey=shift;init.bubbles=true;init.cancelable=true
        target.dispatchEvent(js("new KeyboardEvent('keydown',init)").unsafeCast<org.w3c.dom.events.Event>())
    }

    @Test fun nothingIsDisabledBeforeDuringOrAfterTheWork()=runAsync {
        val workspace=Page.mount()
        noDisabled()
        workspace.addImages(four.map { solid(it) })
        noDisabled()
        workspace.importResult(triangleResultBytes(),false)
        noDisabled()
    }

    /** Export Colab job without the references it needs shakes, scrolls to and focuses the references input. */
    @Test fun blockedColabExportEscortsToTheReferencesInput()=runAsync {
        val workspace=Page.mount()
        val act=Page.element("exportJob")
        act.click()
        assertTrue(act.classList.contains("shake"),"the blocked act shakes")
        assertEquals(Page.element("references"),document.activeElement,"focus arrives at the references input")
        assertEquals("4 references needed",Page.element("status").textContent)
        workspace.addImages(four.take(3).map { solid(it) })
        document.body!!.focus()
        act.click()
        assertEquals(Page.element("references"),document.activeElement,"three is still not enough")
    }

    @Test fun colabExportWithEnoughReferencesDoesNotEscort()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(four.map { solid(it) })
        document.body!!.focus()
        Page.element("exportJob").click()
        assertTrue(document.activeElement!==Page.element("references"))
        waitUntil("job saved") { Page.element("status").textContent=="Job saved" }
    }

    @Test fun exportGlbWithoutResultEscortsToTheResultInput()=runAsync {
        Page.mount()
        val act=Page.element("exportGlb")
        act.click()
        assertTrue(act.classList.contains("shake"))
        assertEquals(Page.element("result"),document.activeElement)
    }

    @Test fun reducedMotionTurnsTheShakeIntoAOneAndAFifthSecondFade()=runAsync {
        Page.mount()
        val act=Page.element("exportJob")
        act.click()
        val style=window.getComputedStyle(act)
        // The test browser reports whichever preference it has; both branches are the stylesheet's.
        val reduced=window.matchMedia("(prefers-reduced-motion: reduce)").matches
        assertEquals(if(reduced)"fade" else "shake",style.animationName)
        if(reduced) assertEquals("1.2s",style.animationDuration)
    }

    @Test fun upAndDownThatCannotMoveAreNotDrawn()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(four.take(3).map { solid(it) })
        assertNull(Page.button("up","Move front.jpg up"),"the first row has no Up")
        assertNotNull(Page.button("down","Move front.jpg down"))
        assertNotNull(Page.button("up","Move back.jpg up"))
        assertNull(Page.button("down","Move back.jpg down"),"the last row has no Down")
        assertNotNull(Page.button("up","Move left.jpg up"));assertNotNull(Page.button("down","Move left.jpg down"))
    }

    @Test fun rigPickerIsNotDrawnUntilThereIsAResult()=runAsync {
        val workspace=Page.mount()
        assertNull(document.getElementById("variant"))
        assertNull(document.getElementById("preview"))
        assertEquals(0,Page.all("#stage *").size)
        assertFalse(Page.drawn(Page.element("stage")))
        workspace.importResult(triangleResultBytes(),false)
        assertTrue(Page.drawn(Page.element("variant")))
        assertEquals("Rig",Page.element("variant").closest("label")!!.textContent!!.removeSuffix("Unrigged").trim())
        assertEquals(1,Page.all("#variant option").size)
        assertFalse(Page.drawn(Page.element("jointsRow")),"no rig, no Joints")
        noDisabled()
    }

    @Test fun removeLeavesAnUndoResidueThatRestoresTheSameIndex()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(four.map { solid(it) })
        Page.button("remove","Remove left.jpg")!!.also { it.focus() }.click()
        assertEquals(listOf("front.jpg","back.jpg","right.jpg"),Page.names())
        val items=Page.all("#referenceList > li")
        assertEquals(listOf("reference","residue","reference","reference"),items.map { it.className.substringBefore(' ') },"the residue holds the slot")
        val undo=items[1].querySelector("button")!! as HTMLElement
        assertEquals("Undo",undo.textContent)
        assertEquals("Undo remove left.jpg",undo.getAttribute("aria-label"))
        assertEquals(undo,document.activeElement,"focus stays in the slot, on Undo")
        assertTrue(Page.element("status").textContent!!.contains("Removed left.jpg"),"announced through the live status")
        undo.click()
        assertEquals(four,Page.names(),"restored at the same index")
        assertEquals(4,workspace.referenceNames.size)
        noDisabled()
    }

    @Test fun residueIsKeyboardOperable()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(four.map { solid(it) })
        val remove=Page.button("remove","Remove back.jpg")!!
        remove.focus()
        remove.click()
        val undo=document.activeElement as HTMLElement
        assertEquals("undo",undo.getAttribute("data-kind"))
        assertEquals("BUTTON",undo.tagName,"a real button: Enter and Space activate it")
        undo.click()
        assertEquals(four,Page.names())
    }

    @Test fun removalIsFinalAfterTheWindow()=runAsync {
        val workspace=Page.mount(undoMillis=80)
        workspace.addImages(four.map { solid(it) })
        Page.button("remove","Remove front.jpg")!!.click()
        assertEquals(1,Page.all("#referenceList li.residue").size)
        waitUntil("residue to let go") { Page.all("#referenceList li.residue").isEmpty() }
        assertEquals(listOf("left.jpg","back.jpg","right.jpg"),Page.names())
        assertEquals(3,workspace.referenceNames.size)
        assertEquals("Add 3/24",Page.element("addLabel").textContent)
    }

    @Test fun controlsCarryPerItemNamesAndThumbnailsAreImages()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(four.map { solid(it) })
        assertNotNull(Page.button("up","Move left.jpg up"))
        assertNotNull(Page.button("down","Move left.jpg down"))
        assertNotNull(Page.button("remove","Remove left.jpg"))
        val labels=Page.all("#referenceList canvas").map { it.getAttribute("aria-label") }
        assertEquals(listOf("Reference 1 of 4, front","Reference 2 of 4, left","Reference 3 of 4, back","Reference 4 of 4, right"),labels)
        assertTrue(Page.all("#referenceList canvas").all { it.getAttribute("role")=="img" })
    }

    @Test fun focusSurvivesTheListBeingRebuilt()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(four.map { solid(it) })
        val up=Page.button("up","Move back.jpg up")!!
        up.focus();up.click()
        assertEquals(listOf("front.jpg","back.jpg","left.jpg","right.jpg"),Page.names())
        val now=document.activeElement as HTMLElement
        assertEquals("Move back.jpg up",now.getAttribute("aria-label"),"the same control, rebuilt and focused")
        // Moving to the top removes Up; focus goes to the same item's Down instead of falling to the body.
        now.click()
        val after=document.activeElement as HTMLElement
        assertEquals(listOf("back.jpg","front.jpg","left.jpg","right.jpg"),Page.names())
        assertEquals("Move back.jpg down",after.getAttribute("aria-label"))
        // Remove, then Undo: focus follows the slot.
        Page.button("remove","Remove front.jpg")!!.also { it.focus() }.click()
        assertEquals("undo",(document.activeElement as HTMLElement).getAttribute("data-kind"))
    }

    @Test fun clickOpensAReferenceViewerThatTrapsFocusAndEscapeCloses()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(four.map { solid(it) })
        val opener=Page.all("#referenceList button.frame")[1]
        opener.focus();opener.click()
        val viewer=Page.element("viewer")
        assertEquals("dialog",viewer.getAttribute("role"))
        assertEquals("true",viewer.getAttribute("aria-modal"))
        assertEquals("Reference 2 of 4, left",viewer.getAttribute("aria-label"))
        assertTrue(Page.drawn(viewer))
        assertTrue(viewer.contains(document.activeElement),"focus moves into the viewer")
        assertEquals(true,Page.element("app").asDynamic().inert,"the page behind is inert")
        // Tab wraps within the viewer.
        val close=Page.element("viewerClose");val frame=Page.element("viewerFrame")
        close.focus();key(close,"Tab")
        assertEquals(frame,document.activeElement)
        key(frame,"Tab",shift=true)
        assertEquals(close,document.activeElement)
        key(close,"Escape")
        assertFalse(Page.drawn(viewer))
        assertEquals(false,Page.element("app").asDynamic().inert)
        assertEquals("Enlarge reference 2 of 4, left",(document.activeElement as HTMLElement).getAttribute("aria-label"),"focus returns to the thumbnail")
    }

    @Test fun enterOnAThumbnailOpensTheViewer()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(four.map { solid(it) })
        val opener=Page.all("#referenceList button.frame")[0]
        assertEquals("BUTTON",opener.tagName)
        opener.click() // Enter and Space on a button dispatch exactly this
        assertTrue(Page.drawn(Page.element("viewer")))
        Page.element("viewerClose").click()
        assertFalse(Page.drawn(Page.element("viewer")))
    }

    @Test fun viewerZoomsWithTheWheelAndPansWithAKey()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(four.map { solid(it) })
        Page.all("#referenceList button.frame")[0].click()
        val frame=Page.element("viewerFrame")
        val canvas=frame.querySelector("canvas") as HTMLElement
        assertTrue(canvas.style.transform.contains("scale(1)"))
        val box=frame.getBoundingClientRect()
        val init=js("({})");init.deltaY=-400;init.clientX=box.left+box.width*.75;init.clientY=box.top+box.height*.5;init.bubbles=true;init.cancelable=true
        val wheel=js("new WheelEvent('wheel',init)")
        frame.dispatchEvent(wheel.unsafeCast<org.w3c.dom.events.Event>())
        assertTrue(wheel.defaultPrevented as Boolean,"the page does not scroll under the viewer")
        val scale=Regex("""scale\(([\d.]+)\)""").find(canvas.style.transform)!!.groupValues[1].toDouble()
        assertTrue(scale>1.5,"zoomed in: $scale")
        key(frame,"+")
        val more=Regex("""scale\(([\d.]+)\)""").find(canvas.style.transform)!!.groupValues[1].toDouble()
        assertTrue(more>scale)
        key(frame,"0")
        assertTrue(canvas.style.transform.contains("scale(1)"))
    }

    @Test fun previewScrollsThePageOnTouchAndZoomsWithTheWheel()=runAsync {
        val workspace=Page.mount()
        workspace.importResult(triangleResultBytes(),false)
        val canvas=Page.element("preview")
        assertEquals("pan-y",window.getComputedStyle(canvas).asDynamic().touchAction as String)
        assertEquals("Model preview",canvas.getAttribute("aria-label"))
        // Rotation and Tilt are named, pointer-free controls for the same camera.
        assertEquals("Rotation",Page.element("yaw").closest("label")?.textContent ?: Page.all("label[for=yaw]").single().textContent)
        assertEquals("Tilt",Page.all("label[for=pitch]").single().textContent)
        val init=js("({})");init.deltaY=-300;init.clientX=0.0;init.clientY=0.0;init.bubbles=true;init.cancelable=true
        val wheel=js("new WheelEvent('wheel',init)")
        canvas.dispatchEvent(wheel.unsafeCast<org.w3c.dom.events.Event>())
        assertTrue(wheel.defaultPrevented as Boolean)
    }

    @Test fun layoutHasNoHorizontalOverflowWithEverythingDrawn()=runAsync {
        val workspace=Page.mount()
        workspace.addImages((1..6).map { solid("a-rather-long-reference-name-$it.jpeg") })
        workspace.importResult(triangleResultBytes(),false)
        val root=document.documentElement!!
        assertTrue(root.scrollWidth<=root.clientWidth+1,"no horizontal scroll: ${root.scrollWidth} > ${root.clientWidth}")
    }

    @Test fun referencesCanBeAddedThroughTheFileInput()=runAsync {
        Page.mount()
        val canvas=document.createElement("canvas").asDynamic()
        canvas.width=20;canvas.height=10
        val context=canvas.getContext("2d");context.fillStyle="#c33";context.fillRect(0,0,20,10)
        val blob=js("new Promise(function(r){canvas.toBlob(r,'image/png')})").unsafeCast<kotlin.js.Promise<dynamic>>().await()
        val transfer=js("new DataTransfer()")
        for(name in four) transfer.items.add(js("new File([blob],name,{type:'image/png'})"))
        val input=Page.input("references")
        input.asDynamic().files=transfer.files
        input.dispatchEvent(js("new Event('change',{bubbles:true})").unsafeCast<org.w3c.dom.events.Event>())
        waitUntil("four decoded references") { Page.names().size==4 }
        assertEquals(four,Page.names())
        assertEquals("Add 4/24",Page.element("addLabel").textContent)
        noDisabled()
    }
}
