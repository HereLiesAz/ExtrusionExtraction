package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

class ReconstructionOptionsTest {
    /** The Android and desktop apps must not make the user order references or retry detail by hand. */
    @Test fun appsEnableAutomaticOrderingAndDetailFallback() {
        assertTrue(APP_RECONSTRUCTION_OPTIONS.autoOrder)
        assertTrue(APP_RECONSTRUCTION_OPTIONS.detailFallback)
        assertTrue(APP_RECONSTRUCTION_OPTIONS.skipUnalignable)
    }
    /** The bare options stay off so explicit callers (e.g. .eejob replays) keep the order they were given. */
    @Test fun defaultOptionsStayExplicit() {
        assertFalse(ReconstructionOptions().autoOrder)
        assertFalse(ReconstructionOptions().detailFallback)
        assertFalse(ReconstructionOptions().skipUnalignable)
    }
}
