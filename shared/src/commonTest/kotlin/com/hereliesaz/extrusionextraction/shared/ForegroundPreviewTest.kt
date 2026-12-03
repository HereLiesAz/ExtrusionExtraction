package com.hereliesaz.extrusionextraction.shared

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForegroundPreviewTest {
    private fun photo(alpha:(Int,Int)->Int,bounds:ReferenceBounds=ReferenceBounds(0,0,IMAGE_SIZE,IMAGE_SIZE)):ViewImage {
        val pixels=IntArray(IMAGE_SIZE*IMAGE_SIZE) { i -> (alpha(i%IMAGE_SIZE,i/IMAGE_SIZE) shl 24) or 0x808080 }
        return ViewImage("p.png",pixels,bounds,true)
    }

    @Test fun anImageWithoutAMaskHasNoPreview() {
        assertNull(foregroundPreview(ViewImage("p.png",IntArray(IMAGE_SIZE*IMAGE_SIZE){ 0xff808080.toInt() })))
    }

    @Test fun theLeftHalfOpaqueGivesTheLeftHalfOfTheGrid() {
        val grid=assertNotNull(foregroundPreview(photo({ x,_ -> if(x<IMAGE_SIZE/2) 255 else 0 })))
        val n=MASK_PREVIEW
        for(row in 0 until n) for(col in 0 until n)
            assertEquals(if(col<n/2) 1 else 0,grid[row*n+col].toInt(),"cell $col,$row")
    }

    @Test fun aCellIsForegroundOnlyWhenHalfItsPixelsAre() {
        // Alpha 127 sits just under the engine's 128 threshold everywhere: nothing is foreground.
        val none=assertNotNull(foregroundPreview(photo({ _,_ -> 127 })))
        assertTrue(none.all { it.toInt()==0 })
        val all=assertNotNull(foregroundPreview(photo({ _,_ -> 128 })))
        assertTrue(all.all { it.toInt()==1 })
    }

    @Test fun pixelsOutsideThePhotographAreBackground() {
        val bounds=ReferenceBounds(0,0,IMAGE_SIZE/2,IMAGE_SIZE)
        val grid=assertNotNull(foregroundPreview(photo({ _,_ -> 255 },bounds)))
        val n=MASK_PREVIEW
        assertEquals(1,grid[0].toInt());assertEquals(0,grid[n-1].toInt())
    }

    @Test fun backgroundRunsMergeNeighboursAndSplitAtForeground() {
        // B B F B B / F F F F F / B B B B B  (5 wide, so a 5x5 grid with the last two rows foreground)
        val grid=ByteArray(25) { 1 }
        for(c in intArrayOf(0,1,3,4)) grid[c]=0
        for(c in 10 until 15) grid[c]=0
        val runs=backgroundRuns(grid,5)
        assertEquals(listOf(listOf(0,0,2),listOf(0,3,5),listOf(2,0,5)),runs.map { it.toList() })
    }

    @Test fun backgroundRunsRejectsAGridOfTheWrongSize() {
        val failed=runCatching { backgroundRuns(ByteArray(7),3) }.exceptionOrNull()
        assertTrue(failed is IllegalArgumentException)
        assertContentEquals(emptyList<IntArray>(),backgroundRuns(ByteArray(9){1},3))
    }
}
