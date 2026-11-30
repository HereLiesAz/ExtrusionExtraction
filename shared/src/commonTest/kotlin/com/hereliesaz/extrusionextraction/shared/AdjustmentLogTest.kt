package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

class AdjustmentLogTest {
    @Test fun forwardsEveryMessageUnchangedAndKeepsOnlyAdjustments() {
        val log=AdjustmentLog();val seen=mutableListOf<String>()
        val progress=log.wrap { seen.add(it) }
        val messages=listOf("ONNX execution provider: CPU","Reference 2: azimuth 210°",
            "Skipping reference 9: same viewpoint as reference 5 (1°)","Viewpoint order: 1, 8, 5, 4, 2, 7, 3, 6",
            "Mesh detail 64 failed (Ambiguous hole boundary.); retrying at 48 cells","Fusing calibrated depth at 48 cells")
        messages.forEach(progress)
        assertEquals(messages,seen)
        assertEquals(listOf("Skipping reference 9: same viewpoint as reference 5 (1°)",
            "References reordered by viewpoint: 1, 8, 5, 4, 2, 7, 3, 6",
            "Mesh detail 64 failed (Ambiguous hole boundary.); retrying at 48 cells"),log.notes)
    }

    @Test fun anUnchangedOrderIsNotWorthANoteEvenWhenReferencesWereDropped() {
        val log=AdjustmentLog();val progress=log.wrap {}
        progress("Viewpoint order: 1, 2, 3, 4");progress("Viewpoint order: 1, 2, 4, 6")
        assertTrue(log.notes.isEmpty(),log.notes.toString())
    }

    @Test fun aSkippedReferenceBecauseItCouldNotBeAlignedIsKept() {
        val log=AdjustmentLog()
        log.wrap {}("Skipping reference 6: it cannot be aligned with the others (Camera poses disagree across windows)")
        assertEquals(1,log.notes.size)
    }

    @Test fun notesAreASnapshot() {
        val log=AdjustmentLog();val progress=log.wrap {}
        progress("Skipping reference 3: x")
        val first=log.notes;progress("Skipping reference 4: y")
        assertEquals(1,first.size);assertEquals(2,log.notes.size)
    }
}
