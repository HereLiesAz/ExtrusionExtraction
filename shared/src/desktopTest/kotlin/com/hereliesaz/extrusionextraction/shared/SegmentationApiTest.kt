package com.hereliesaz.extrusionextraction.shared

import kotlin.test.Test
import kotlin.test.assertEquals

class SegmentationApiTest {
    /** The device-less overload had no caller anywhere (app, headless, web): one entry point stays, so
     * every caller states the execution provider it runs on.
     */
    @Test fun thereIsOneSegmentForegroundEntryPoint() {
        val overloads=Class.forName("com.hereliesaz.extrusionextraction.shared.SegmentationEngineKt")
            .declaredMethods.filter { it.name=="segmentForeground" }
        assertEquals(1,overloads.size,"Unexpected overloads: "+overloads.map { it.toString() })
    }
}
