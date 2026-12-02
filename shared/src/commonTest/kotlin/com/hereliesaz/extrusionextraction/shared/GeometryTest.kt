package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

class GeometryTest {
    @Test fun calibratedProjection() {
        val pixels=IMAGE_SIZE*IMAGE_SIZE
        val view=CameraView(ViewImage("front",IntArray(pixels){-1}),FloatArray(pixels){2f},FloatArray(pixels){1f},
            floatArrayOf(100f,0f,252f,0f,100f,252f,0f,0f,1f),
            floatArrayOf(1f,0f,0f,1f,0f,1f,0f,2f,0f,0f,1f,3f))
        assertEquals(Vec3(-1f,-2f,-1f),view.world(252,252,2f))
        assertEquals(Vec3(0f,0f,2f),view.camera(Vec3(-1f,-2f,-1f)))
        assertEquals(252*IMAGE_SIZE+302,view.pixel(Vec3(1f,0f,2f)))
    }
    @Test fun normalizedSkin() {
        val mesh=Mesh(listOf(Vec3(-.5f,0f,0f),Vec3(.5f,0f,0f),Vec3(0f,1f,0f)),
            List(3){Vec3(1f,1f,1f)},intArrayOf(0,1,2))
        val rig=humanoidRig(mesh)
        assertEquals(19,rig.joints.size)
        assertEquals(-1,rig.joints.first().parent)
        assertTrue(rig.joints.drop(1).withIndex().all { (i,j)->j.parent in 0..i })
        for(i in 0..2) assertEquals(1f,rig.weights.sliceArray(i*4 until i*4+4).sum(),.00001f)
        assertTrue(rig.indices.all { it in 0..18 })
    }
    @Test fun emptyDepthRejected() {
        val count=IMAGE_SIZE*IMAGE_SIZE
        val view=CameraView(ViewImage("empty",IntArray(count)),FloatArray(count),FloatArray(count),
            floatArrayOf(100f,0f,252f,0f,100f,252f,0f,0f,1f),
            floatArrayOf(1f,0f,0f,0f,0f,1f,0f,0f,0f,0f,1f,0f))
        assertFailsWith<IllegalArgumentException> { fuse(List(4){view},32) }
    }

    // --- fuse's grid bounds ---
    @Test fun trimmedBoundsIgnoreTheExtremeOnePercentAtEachEnd() {
        val values=List(1000){it.toFloat()}.shuffled(kotlin.random.Random(3))
        assertEquals(10f to 989f,trimmedBounds(values))
    }
    @Test fun trimmedBoundsExcludeOnePercentOfStraysAtEachEndButNotOneMore() {
        // 1000 values: the bounds are sorted positions 10 and 989, so ten strays per end are ignored and an eleventh is not.
        val body=List(980){it/980f}
        val low=body+List(10){-1000f}+List(10){1000f}
        assertEquals(0f to 979/980f,trimmedBounds(low))
        val oneTooMany=List(979){it/980f}+List(11){1000f}+List(10){-1000f}
        assertEquals(1000,oneTooMany.size)
        assertEquals(0f to 1000f,trimmedBounds(oneTooMany))
    }
    @Test fun trimmedBoundsAreTheMinimumAndMaximumBelowOneHundredValues() {
        assertEquals(0f to 98f,trimmedBounds(List(99){it.toFloat()}.shuffled(kotlin.random.Random(1))))
        assertEquals(2f to 9f,trimmedBounds(listOf(9f,2f,5f)))
        assertEquals(4f to 4f,trimmedBounds(listOf(4f)))
    }

    // --- floating-fragment removal ---
    /** A connected strip of [faces] triangles over fresh vertices starting at [base]. */
    private fun strip(base:Int,faces:Int)=(0 until faces).flatMap { listOf(base+it,base+it+1,base+it+2) }
    @Test fun aComponentIsDroppedAtTheFragmentLimitAndKeptOneFaceAbove() {
        val largest=1000
        val limit=(largest*FUSION_MIN_FRAGMENT_FRACTION).toInt()
        assertTrue(limit>=2,"fixture must put the boundary above 1 face")
        val big=strip(0,largest);val atLimit=strip(2000,limit);val above=strip(4000,limit+1)
        val (kept,triangles)=dropFloatingFragments(6000,(big+atLimit+above).toIntArray())
        assertEquals(largest+limit+1,triangles.size/3,"the component of $limit faces goes, the one of ${limit+1} stays")
        assertTrue(kept.none { it in 2000..3999 },"vertices of the dropped component were kept")
        assertTrue(kept.any { it in 4000..5999 })
        assertTrue(triangles.all { it in kept.indices })
    }
    @Test fun aMeshWhoseLargestPartIsUnderOneHundredFacesDropsNothing() {
        val (_,triangles)=dropFloatingFragments(300,(strip(0,99)+strip(100,1)).toIntArray())
        assertEquals(100,triangles.size/3)
    }
}
