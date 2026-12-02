package com.hereliesaz.extrusionextraction.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ColabBrowserTest {
    @Test fun panelLaunchDoesNotOpenAnotherBrowser() {
        val calls=mutableListOf<String>()
        val surface=launchColabBrowser(ColabBrowserRequest.PANEL,
            {calls.add("panel");true},{calls.add("browser")})
        assertEquals(listOf("panel"),calls)
        assertEquals(ColabBrowserSurface.CUSTOM_TAB,surface)
    }

    @Test fun unavailablePanelFallsBackToBrowser() {
        val calls=mutableListOf<String>()
        val surface=launchColabBrowser(ColabBrowserRequest.PANEL,
            {calls.add("panel");false},{calls.add("browser")})
        assertEquals(listOf("panel","browser"),calls)
        assertEquals(ColabBrowserSurface.BROWSER,surface)
    }

    @Test fun explicitBrowserBypassesPanel() {
        val calls=mutableListOf<String>()
        val surface=launchColabBrowser(ColabBrowserRequest.BROWSER,
            {error("Panel must not open")},{calls.add("browser")})
        assertEquals(listOf("browser"),calls)
        assertEquals(ColabBrowserSurface.BROWSER,surface)
    }

    @Test fun failedLaunchDoesNotReportSuccess() {
        assertFailsWith<IllegalStateException>{
            launchColabBrowser(ColabBrowserRequest.PANEL,{false},{error("No browser")})
        }
    }

    @Test fun notebookIsPinnedToAnImmutableRefNotABranch() {
        assertTrue(Regex("v[0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+|[0-9a-f]{40}").matches(COLAB_NOTEBOOK_REF),
            "ref must be a four-part release tag or a full commit SHA: $COLAB_NOTEBOOK_REF")
        assertEquals("https://colab.research.google.com/github/HereLiesAz/ExtrusionExtraction/blob/$COLAB_NOTEBOOK_REF/notebooks/ExtrusionExtraction.ipynb",COLAB_NOTEBOOK_URL)
        for(branch in listOf("main","master","HEAD","develop")) assertFalse("/blob/$branch/" in COLAB_NOTEBOOK_URL)
    }

    @Test fun refShapeRejectsMutableNames() {
        val shape=Regex("v[0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+|[0-9a-f]{40}")
        for(bad in listOf("main","master","HEAD","v0.4","v0.4.0","abc123","refs/heads/main")) assertFalse(shape.matches(bad),bad)
        assertTrue(shape.matches("v0.4.0.303"))
        assertTrue(shape.matches("2c55d38ffe01871c6956103926cc4a40bd7acc8a"))
    }
}
