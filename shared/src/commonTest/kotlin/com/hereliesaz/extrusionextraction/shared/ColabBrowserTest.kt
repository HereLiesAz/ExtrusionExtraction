package com.hereliesaz.extrusionextraction.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    /** Structure only: https, the Colab host, a `/github/<owner>/<repo>/blob/<ref>/<path>.ipynb` path, no userinfo, query or
     * fragment. Which ref the URL pins (branch, tag or commit) is deliberately not asserted here; the URL's owner tests that. */
    @Test fun notebookUrlIsAnHttpsColabGithubNotebookLink() {
        val url=COLAB_NOTEBOOK_URL
        assertTrue(url.startsWith("https://"),"must be https: $url")
        val rest=url.removePrefix("https://")
        val host=rest.substringBefore('/')
        val path="/"+rest.substringAfter('/',"")
        assertEquals("colab.research.google.com",host,"host must be exactly Colab (no userinfo, port or lookalike)")
        assertTrue(url.none { it.isWhitespace() || it=='?' || it=='#' || it=='@' },"no whitespace, query, fragment or userinfo: $url")
        val segments=path.removePrefix("/").split('/')
        assertEquals("github",segments[0],"a Colab link to a GitHub notebook: $path")
        assertTrue(segments.size>=6,"expected /github/<owner>/<repo>/blob/<ref>/<file>: $path")
        assertTrue(segments.all { it.isNotEmpty() },"no empty path segments: $path")
        assertEquals("blob",segments[3],"owner/repo then blob: $path")
        assertTrue(segments.last().endsWith(".ipynb"),"must point at a notebook file: $path")
    }
}
