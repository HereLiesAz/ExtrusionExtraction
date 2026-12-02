package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

class WindowAlignmentTest {
    @Test fun windowCoverage() {
        assertEquals(listOf(0..3),viewWindows(4))
        assertEquals(listOf(0..3,1..4),viewWindows(5))
        assertEquals(listOf(0..3,2..5,3..6),viewWindows(7))
        for(n in 4..MAX_REFERENCES) {
            val windows=viewWindows(n)
            assertEquals((0 until n).toList(),windows.flatten().distinct())
            assertTrue(windows.zipWithNext().all { (a,b)->a.intersect(b).size>=2 })
        }
    }

    private val images=List(6){ViewImage("view $it",IntArray(IMAGE_SIZE*IMAGE_SIZE){-1})}
    private val k=floatArrayOf(100f,0f,252f,0f,100f,252f,0f,0f,1f)
    private fun view(i:Int,depth:Float,extrinsic:FloatArray)=CameraView(images[i],
        FloatArray(IMAGE_SIZE*IMAGE_SIZE){depth},FloatArray(IMAGE_SIZE*IMAGE_SIZE){1f},k,extrinsic)
    // Established cameras face along +Z; camera centers are (i,0,0).
    private fun established()=List(4){i->view(i,6f,floatArrayOf(1f,0f,0f,-i.toFloat(),0f,1f,0f,0f,0f,0f,1f,0f))}
    // Independent coordinates: local X is global +Y, local Y is global -X.
    // Global point = 2 * (-localY, localX, localZ) + (2,4,0).
    private fun local()=List(4){i->val global=i+2
        view(global,3f,floatArrayOf(0f,-1f,0f,(2f-global)/2,1f,0f,0f,2f,0f,0f,1f,0f))
    }
    @Test fun alignsRotationTranslationAndScale() {
        val prior=established()
        val result=appendWindow(prior,2,local())
        assertEquals(6,result.size)
        assertSame(prior[2],result[2])
        val new=result[5]
        assertEquals(6f,new.depth[0],.00001f)
        assertEquals(5f,new.world(252,252,0f).x,.00001f)
        assertEquals(0f,new.world(252,252,0f).y,.00001f)
        assertEquals(6f,new.world(252,252,6f).z,.00001f)
        assertContentEquals(floatArrayOf(1f,0f,0f,-5f,0f,1f,0f,0f,0f,0f,1f,0f),new.extrinsic)
    }
    @Test fun rejectsInconsistentScale() {
        val bad=local().toMutableList()
        bad[1]=view(3,12f,bad[1].extrinsic)
        val e=assertFailsWith<WindowAlignmentException>{appendWindow(established(),2,bad)}
        assertEquals("Overlapping views disagree on scale.",e.message)
    }
    @Test fun rejectsInconsistentCamera() {
        val bad=local().toMutableList()
        val matrix=bad[1].extrinsic.copyOf().also { it[3]+=5f }
        bad[1]=view(3,3f,matrix)
        val e=assertFailsWith<WindowAlignmentException>{appendWindow(established(),2,bad)}
        assertTrue(e.message!!.startsWith("Camera poses disagree across windows. Reorder or replace overlapping views. Shared view 2/2: "),e.message)
    }
    @Test fun rejectsWindowsThatDoNotMatchTheEstablishedSetOrHaveTheWrongShape() {
        fun failure(established:List<CameraView>,start:Int,local:List<CameraView>)=
            assertFailsWith<IllegalArgumentException>{appendWindow(established,start,local)}
        val size="Window must hold $VIEW_COUNT views and start inside the established set."
        assertEquals(size,failure(established(),2,local().dropLast(1)).message)
        assertEquals(size,failure(established(),-1,local()).message)
        assertEquals(size,failure(established(),0,local()).message)      // would not add a new view
        val share="Window must share 2 or 3 views with the established set."
        assertEquals(share,failure(established(),3,local()).message)     // one shared view cannot anchor a similarity
        assertEquals(share,failure(established(),4,local()).message)     // none at all
    }
    @Test fun rejectsLocalCamerasThatAreNotTheEstablishedImages() {
        val other=ViewImage("other",IntArray(IMAGE_SIZE*IMAGE_SIZE){-1})
        val bad=local().toMutableList()
        bad[0]=CameraView(other,bad[0].depth,bad[0].confidence,k,bad[0].extrinsic)
        val e=assertFailsWith<IllegalArgumentException>{appendWindow(established(),2,bad)}
        assertFalse(e is WindowAlignmentException)
        assertEquals("Window references do not match.",e.message)
    }
    @Test fun rejectsTooLittleForegroundOverlap() {
        val blank=ViewImage("blank",IntArray(IMAGE_SIZE*IMAGE_SIZE))   // fully transparent: no reliable pixel
        fun clear(v:CameraView)=CameraView(blank,v.depth,v.confidence,k,v.extrinsic)
        val prior=established().toMutableList();val window=local().toMutableList()
        for(i in 2..3) { prior[i]=clear(prior[i]);window[i-2]=clear(window[i-2]) }
        val e=assertFailsWith<WindowAlignmentException>{appendWindow(prior,2,window)}
        assertEquals("Insufficient foreground overlap between windows.",e.message)
    }
    @Test fun rejectsOverlappingDepthsThatDoNotAgreeWithEachOther() {
        // Depth alternates between 1x and 6x of the established value across a checkerboard: no single scale fits.
        fun checker(v:CameraView)=CameraView(v.image,FloatArray(IMAGE_SIZE*IMAGE_SIZE){ i->
            if(((i%IMAGE_SIZE)/14+(i/IMAGE_SIZE)/14)%2==0) 3f else 18f },v.confidence,k,v.extrinsic)
        val window=local().toMutableList();window[0]=checker(window[0])
        val e=assertFailsWith<WindowAlignmentException>{appendWindow(established(),2,window)}
        assertEquals("Overlapping depths disagree.",e.message)
    }
    @Test fun rejectsAScaleThatOverflows() {
        val prior=established().map { CameraView(it.image,FloatArray(IMAGE_SIZE*IMAGE_SIZE){1e30f},it.confidence,k,it.extrinsic) }
        val window=local().map { CameraView(it.image,FloatArray(IMAGE_SIZE*IMAGE_SIZE){1e-14f},it.confidence,k,it.extrinsic) }
        val e=assertFailsWith<WindowAlignmentException>{appendWindow(prior,2,window)}
        assertEquals("Overlap scale out of range.",e.message)
    }

    /** Real DA3 windows disagreed by 15% of depth; limit is 20%, not 10%. */
    @Test fun toleratesModerateCenterDisagreementButNotLarge() {
        fun shifted(fraction:Float):List<CameraView> {
            val moved=local().toMutableList()
            // Typical shared depth is 6 in the established frame; local scale is 2, so shift by fraction*6/2.
            moved[1]=view(3,3f,moved[1].extrinsic.copyOf().also { it[3]+=fraction*6f/2f })
            return moved
        }
        assertEquals(6,appendWindow(established(),2,shifted(.15f)).size)
        assertFailsWith<IllegalArgumentException>{appendWindow(established(),2,shifted(.30f))}
    }
}
