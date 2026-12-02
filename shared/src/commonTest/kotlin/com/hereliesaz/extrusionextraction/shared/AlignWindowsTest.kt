package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

/** Window chaining with a stand-in for inference: cameras at x=i looking down +Z, every window in the same frame. */
class AlignWindowsTest {
    private val k=floatArrayOf(100f,0f,252f,0f,100f,252f,0f,0f,1f)
    private fun images(n:Int)=List(n){ViewImage("view $it",IntArray(IMAGE_SIZE*IMAGE_SIZE){-1})}
    private fun truth(i:Int,xShift:Float=0f)=floatArrayOf(1f,0f,0f,-i.toFloat()+xShift,0f,1f,0f,0f,0f,0f,1f,0f)

    /** [bad] views get a camera that differs on every call, as a view DA3 cannot place does. */
    private fun fake(imgs:List<ViewImage>,bad:Set<Int> = emptySet(),calls:MutableList<List<Int>> = mutableListOf()):(List<Int>)->List<CameraView> {
        var n=0
        return { idx->
            calls.add(idx);n++
            idx.map { i->CameraView(imgs[i],FloatArray(IMAGE_SIZE*IMAGE_SIZE){6f},FloatArray(IMAGE_SIZE*IMAGE_SIZE){1f},k,
                truth(i,if(i in bad) 3f*n else 0f)) }
        }
    }

    @Test fun consistentWindowsKeepEveryViewAndUseTheDocumentedWindows() {
        val imgs=images(9);val calls=mutableListOf<List<Int>>()
        val aligned=alignWindows(9,fake(imgs,calls=calls))
        assertEquals((0 until 9).toList(),aligned.kept)
        assertTrue(aligned.skipped.isEmpty())
        assertEquals(listOf(listOf(0,1,2,3),listOf(2,3,4,5),listOf(4,5,6,7),listOf(5,6,7,8)),calls)
        for((i,v) in aligned.views.withIndex()) assertContentEquals(truth(i),v.extrinsic,"view $i moved")
    }

    @Test fun anInconsistentViewIsSkippedNotFatal() {
        val imgs=images(9);val log=mutableListOf<String>()
        // View 5 is accepted as a new view, then fails as an anchor of the next window.
        val aligned=alignWindows(9,fake(imgs,bad=setOf(5)),progress={log.add(it)})
        assertFalse(5 in aligned.kept,"kept ${aligned.kept}")
        assertEquals(listOf(5),aligned.skipped.map { it.first })
        assertEquals(aligned.kept.size,aligned.views.size)
        assertTrue(log.any { it.startsWith("Skipping reference 6") },log.toString())
        // The remaining cameras are still in the right place.
        for((v,i) in aligned.views.zip(aligned.kept)) assertContentEquals(truth(i),v.extrinsic,"view $i moved")
    }

    /** A view that, whenever it is in a window (but not the first slot), pulls the second camera out of line.
     * A uniform shift would be absorbed by the similarity alignment; a relative one is a real disagreement. */
    private fun poisoning(imgs:List<ViewImage>,poison:Int,calls:MutableList<List<Int>>):(List<Int>)->List<CameraView> = { idx->
        calls.add(idx)
        val disturbed=poison in idx && idx.first()!=poison
        idx.mapIndexed { slot,i->CameraView(imgs[i],FloatArray(IMAGE_SIZE*IMAGE_SIZE){6f},FloatArray(IMAGE_SIZE*IMAGE_SIZE){1f},k,
            truth(i,if(disturbed && slot==1) 4f else 0f)) }
    }

    @Test fun aDifferentNewPairIsTriedWhenTheFirstNewViewDisturbsTheWindow() {
        // DA3 estimates anchors jointly with the new views, so swapping the new pair can fix a disagreeing window.
        val calls=mutableListOf<List<Int>>()
        val aligned=alignWindows(9,poisoning(images(9),poison=4,calls=calls))
        assertTrue(listOf(2,3,5,6) in calls,"the alternative window was never tried: $calls")
        assertEquals(listOf(4),aligned.skipped.map { it.first })
        assertEquals(listOf(0,1,2,3,5,6,7,8),aligned.kept)
        for((v,i) in aligned.views.zip(aligned.kept)) assertContentEquals(truth(i),v.extrinsic,"view $i moved")
    }

    @Test fun strictModeRethrowsTheFirstDisagreementUnchanged() {
        val e=assertFailsWith<WindowAlignmentException> { alignWindows(9,fake(images(9),bad=setOf(5)),tolerant=false) }
        assertTrue(e.message!!.startsWith("Camera poses disagree across windows"),e.message)
    }

    @Test fun skippedViewsAreNumberedInTheCallersOrder() {
        val log=mutableListOf<String>()
        alignWindows(9,fake(images(9),bad=setOf(5)),progress={log.add(it)},reference={ it+100 })
        assertTrue(log.any { it.startsWith("Skipping reference 105") },log.toString())
    }

    @Test fun neverDropsBelowOneWindowAndAlwaysTerminates() {
        val imgs=images(6)
        val aligned=alignWindows(6,fake(imgs,bad=setOf(1,2,3,4,5)))
        assertTrue(aligned.kept.size>=VIEW_COUNT)
        assertEquals(aligned.kept.size,aligned.views.size)
        assertEquals(6,aligned.kept.size+aligned.skipped.size)
    }

    @Test fun fourViewsNeedOneWindowOnly() {
        val calls=mutableListOf<List<Int>>()
        val aligned=alignWindows(4,fake(images(4),calls=calls))
        assertEquals(listOf(listOf(0,1,2,3)),calls)
        assertEquals(4,aligned.views.size)
    }

    // Only a real disagreement between windows may cost the user a reference. Anything else is a bug or a failed inference
    // and has to surface, not be reported as "camera poses disagree".
    private fun failingOnSecondCall(imgs:List<ViewImage>,failure:(List<Int>)->List<CameraView>):(List<Int>)->List<CameraView> {
        val good=fake(imgs);var calls=0
        return { idx-> if(++calls==2) failure(idx) else good(idx) }
    }
    @Test fun anIllegalArgumentFromInferenceIsNotMistakenForAViewDisagreement() {
        val e=assertFailsWith<IllegalArgumentException> {
            alignWindows(9,failingOnSecondCall(images(9)) { throw IllegalArgumentException("inference input rejected") })
        }
        assertEquals("inference input rejected",e.message)
        assertFalse(e is WindowAlignmentException)
    }
    @Test fun aWindowOfTheWrongSizeIsAProgrammingErrorNotASkippedView() {
        val imgs=images(9);val good=fake(imgs)
        val e=assertFailsWith<IllegalArgumentException> { alignWindows(9,failingOnSecondCall(imgs) { good(it).dropLast(1) }) }
        assertFalse(e is WindowAlignmentException,e.message)
        assertEquals("Window must hold $VIEW_COUNT views and start inside the established set.",e.message)
    }
    @Test fun camerasForTheWrongImagesAreAProgrammingErrorNotASkippedView() {
        val imgs=images(9);val other=images(9);val wrong=fake(other)
        val e=assertFailsWith<IllegalArgumentException> { alignWindows(9,failingOnSecondCall(imgs) { wrong(it) }) }
        assertFalse(e is WindowAlignmentException,e.message)
        assertEquals("Window references do not match.",e.message)
    }
    @Test fun otherExceptionTypesPropagateToo() {
        assertFailsWith<IllegalStateException> { alignWindows(9,failingOnSecondCall(images(9)) { error("engine failed") }) }
    }
    @Test fun aDisagreementIsAnAlignmentException() {
        assertTrue(WindowAlignmentException("x") is IllegalArgumentException,"strict callers that catch IllegalArgumentException keep working")
    }
}
