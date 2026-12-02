package com.hereliesaz.extrusionextraction.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CopyTest {
    private fun hero(photos:Int=0,model:Boolean=false,stale:Boolean=false,generating:Boolean=false,failed:Boolean=false,colab:Boolean=false) =
        heroFor(HeroInputs(photos,model,stale,generating,failed,colab))

    @Test fun heroFollowsTheStateOfTheWork() {
        assertEquals(HeroKind.BEGIN,hero())
        assertEquals(HeroKind.ADD_MORE,hero(photos=1))
        assertEquals(HeroKind.ADD_MORE,hero(photos=VIEW_COUNT-1))
        assertEquals(HeroKind.GENERATE,hero(photos=VIEW_COUNT))
        assertEquals(HeroKind.EXPORT,hero(photos=VIEW_COUNT,model=true))
        assertEquals(HeroKind.GENERATE,hero(photos=VIEW_COUNT,model=true,stale=true),"an out-of-date model offers to be made again")
        assertEquals(HeroKind.COLAB,hero(photos=VIEW_COUNT,colab=true))
    }

    @Test fun workingAndFailureOutrankEverything() {
        assertEquals(HeroKind.WORKING,hero(photos=VIEW_COUNT,model=true,generating=true,failed=true))
        assertEquals(HeroKind.AGAIN,hero(photos=VIEW_COUNT,failed=true))
        assertEquals(HeroKind.AGAIN,hero(photos=0,failed=true))
    }

    @Test fun aModelOnScreenIsExportableEvenWithFewerPhotographs() {
        assertEquals(HeroKind.EXPORT,hero(photos=2,model=true))
        assertEquals(HeroKind.EXPORT,hero(photos=0,model=true))
    }

    @Test fun photosShortSaysHowManyAreMissing() {
        assertEquals("Add 4 more",Copy.photosShort(0))
        assertEquals("Add 1 more",Copy.photosShort(VIEW_COUNT-1))
        assertNull(Copy.photosShort(VIEW_COUNT))
        assertNull(Copy.photosShort(VIEW_COUNT+3))
    }

    @Test fun downloadCostIsStatedOnlyWhenThereIsOne() {
        assertEquals("413 MB first time",Copy.download(413))
        assertNull(Copy.download(0))
    }

    @Test fun engineMessagesMapToStages() {
        assertEquals(Stage.FUSE,Stage.of("Fusing 2/6 views"))
        assertEquals(Stage.REPAIR,Stage.of("Repairing mesh holes"))
        assertEquals(Stage.WRITE,Stage.of("Writing GLB"))
        assertNull(Stage.of("something unrelated"))
        assertEquals("Fusing 2/${Stage.entries.size}",stageLabel(Stage.FUSE))
        assertEquals("Working",stageLabel(null))
    }

    @Test fun everyStageHasADistinctPrefixSet() {
        val all=Stage.entries.flatMap { it.prefixes }
        assertEquals(all.size,all.toSet().size)
        assertTrue(Stage.entries.all { it.prefixes.isNotEmpty() })
    }

    @Test fun elapsedIsMinutesAndSeconds() {
        assertEquals("0:00",formatElapsed(0))
        assertEquals("0:09",formatElapsed(9))
        assertEquals("1:05",formatElapsed(65))
        assertEquals("61:01",formatElapsed(3661))
        assertEquals("0:00",formatElapsed(-4))
    }

    @Test fun badPhotographNamesTheFrameToEscortTo() {
        val f=failureOf(IllegalStateException("No reliable foreground in left."))
        assertEquals("No outline found in left.",f.short)
        assertEquals("left",f.photo)
        assertEquals("No reliable foreground in left.",f.detail)
    }

    @Test fun failuresAreOneDryLineWithTheRawReasonBehind() {
        assertEquals("Not enough memory.",failureOf(OutOfMemoryError()).short)
        assertEquals("No connection.",failureOf(RuntimeException("Unable to resolve host x")).short)
        assertEquals("Download was damaged. Again.",failureOf(RuntimeException("SHA-256 mismatch")).short)
        val long=failureOf(RuntimeException("Something odd happened. And then a very long second sentence that should not be on the stage at all.\nstack"))
        assertEquals("Something odd happened.",long.short)
        assertTrue(long.detail.contains("second sentence"))
        assertTrue(failureOf(RuntimeException()).short.isNotBlank())
    }

    @Test fun frameLabelsAreFullSentencesForAssistiveTech() {
        assertEquals("Reference 1 of 4, front, front",Copy.frameLabel(0,4,"front",true))
        assertEquals("Reference 3 of 4, back",Copy.frameLabel(2,4,"back",false))
    }
}
