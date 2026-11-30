package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

class DetailFallbackTest {
    @Test fun ladderStepsDownBySixteenToThirtyTwo() {
        assertEquals(listOf(64,48,32),detailLadder(64,true))
        assertEquals(listOf(96,80,64,48,32),detailLadder(96,true))
        assertEquals(listOf(70,54,38),detailLadder(70,true))
        assertEquals(listOf(32),detailLadder(32,true))
        assertEquals(listOf(64),detailLadder(64,false))
    }

    @Test fun stepsDownOnlyAfterDetailDependentFailures() {
        val log=mutableListOf<String>();val seen=mutableListOf<Pair<Int,Boolean>>()
        val result=withDetailFallback(listOf(64,48,32),{ log.add(it) }) { cells,retry->
            seen.add(cells to retry)
            if(cells>32) throw DetailDependentFailure("Non-planar hole.")
            "ok at $cells"
        }
        assertEquals("ok at 32",result)
        assertEquals(listOf(64 to false,48 to true,32 to true),seen)
        assertEquals(listOf("Mesh detail 64 failed (Non-planar hole.); retrying at 48 cells",
            "Mesh detail 48 failed (Non-planar hole.); retrying at 32 cells"),log)
    }

    @Test fun inputLevelFailuresNeverRetry() {
        var attempts=0
        val e=assertFailsWith<IllegalArgumentException> {
            withDetailFallback(listOf(64,48,32),{}) { _,_-> attempts++;throw IllegalArgumentException("Insufficient valid foreground depth.") }
        }
        assertEquals(1,attempts)
        assertEquals("Insufficient valid foreground depth.",e.message)
    }

    @Test fun reportsEveryAttemptWhenAllFail() {
        val e=assertFailsWith<IllegalArgumentException> {
            withDetailFallback(listOf(64,48),{}) { cells,_-> throw DetailDependentFailure(if(cells==64) "Ambiguous hole boundary." else "Non-planar hole.") }
        }
        assertEquals("Surface failed at every mesh detail tried (64 cells: Ambiguous hole boundary.; 48 cells: Non-planar hole.).",e.message)
    }

    @Test fun singleAttemptKeepsOriginalMessage() {
        val e=assertFailsWith<IllegalArgumentException> { withDetailFallback(listOf(64),{}) { _,_-> throw DetailDependentFailure("Non-planar hole.") } }
        assertEquals("Non-planar hole.",e.message)
    }
}
