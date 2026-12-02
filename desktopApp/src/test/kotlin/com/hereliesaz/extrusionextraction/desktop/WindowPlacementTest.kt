package com.hereliesaz.extrusionextraction.desktop

import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowPlacementTest {
    private val screen = listOf(ScreenBounds(0, 0, 1920, 1080))
    private fun props(vararg pairs: Pair<String, String>) = Properties().apply { pairs.forEach { setProperty(it.first, it.second) } }

    @Test fun `defaults are 1100 by 760 with a 720 by 540 minimum`() {
        assertEquals(1100, DEFAULT_WINDOW_WIDTH); assertEquals(760, DEFAULT_WINDOW_HEIGHT)
        assertEquals(720, MIN_WINDOW_WIDTH); assertEquals(540, MIN_WINDOW_HEIGHT)
        assertEquals(WindowPlacement(1100, 760, null, null, false), placementFrom(Properties(), screen))
    }

    @Test fun `a saved placement round trips`() {
        val saved = WindowPlacement(1300, 900, 120, 80, true)
        assertEquals(saved, placementFrom(saved.toProperties(), screen))
        val noPosition = WindowPlacement(1000, 700, null, null, false)
        assertEquals(noPosition, placementFrom(noPosition.toProperties(), screen))
    }

    @Test fun `sizes under the minimum are raised and nonsense falls back to the default`() {
        val p = placementFrom(props("width" to "100", "height" to "50"), screen)
        assertEquals(MIN_WINDOW_WIDTH, p.width); assertEquals(MIN_WINDOW_HEIGHT, p.height)
        val q = placementFrom(props("width" to "abc", "height" to "999999"), screen)
        assertEquals(DEFAULT_WINDOW_WIDTH, q.width); assertEquals(DEFAULT_WINDOW_HEIGHT, q.height)
        assertEquals(DEFAULT_WINDOW_WIDTH, placementFrom(props("width" to "-5"), screen).width)
    }

    @Test fun `a position on a disconnected monitor is dropped so the window cannot be lost`() {
        assertNull(placementFrom(props("x" to "3000", "y" to "100"), screen).x)
        assertNull(placementFrom(props("x" to "-2500", "y" to "100"), screen).y)
        assertNull(placementFrom(props("x" to "100", "y" to "5000"), screen).x)
        assertEquals(100, placementFrom(props("x" to "100", "y" to "50"), screen).x)
    }

    @Test fun `a window straddling a screen edge is kept while its title bar stays reachable`() {
        val p = placementFrom(props("x" to "1900", "y" to "20"), screen) // 20px on screen, title bar visible
        assertEquals(1900, p.x)
        val two = listOf(ScreenBounds(0, 0, 1920, 1080), ScreenBounds(1920, 0, 1920, 1080))
        assertEquals(2500, placementFrom(props("x" to "2500", "y" to "10"), two).x)
        assertEquals(2500, placementFrom(props("x" to "2500", "y" to "10"), listOf(ScreenBounds(1920, 0, 1920, 1080))).x)
        assertNull(placementFrom(props("x" to "2500", "y" to "10"), screen).x)
    }

    @Test fun `x without y is not a position`() {
        val p = placementFrom(props("x" to "10"), screen)
        assertNull(p.x); assertNull(p.y)
    }

    @Test fun `with no screen information only sane positions are kept`() {
        assertEquals(10, placementFrom(props("x" to "10", "y" to "10"), emptyList()).x)
        assertNull(placementFrom(props("x" to "900000", "y" to "10"), emptyList()).x)
    }

    @Test fun `maximized is read case insensitively`() {
        assertTrue(placementFrom(props("maximized" to "TRUE"), screen).maximized)
        assertEquals(false, placementFrom(props("maximized" to "yes"), screen).maximized)
    }

    @Test fun `file persistence is atomic and tolerant of corruption`() {
        val dir = Files.createTempDirectory("ee-cfg-").toFile()
        val file = windowPlacementFile(File(dir, "nested"))
        assertEquals(WindowPlacement(), loadWindowPlacement(file, screen), "missing file")
        val placement = WindowPlacement(1234, 777, 40, 30, false)
        assertTrue(saveWindowPlacement(file, placement).isSuccess)
        assertEquals(placement, loadWindowPlacement(file, screen))
        assertEquals(listOf("window.properties"), file.parentFile.list()!!.toList())
        file.writeBytes(byteArrayOf(0x5C, 0x75, 0x00, 0x7A)) // invalid unicode escape
        assertEquals(WindowPlacement(), loadWindowPlacement(file, screen), "corrupt file")
    }

    @Test fun `config directory follows each platform's convention`() {
        val home = File("/home/u")
        assertEquals(File("/home/u/.config/extrusionextraction"), appConfigDirectory("Linux", home, emptyMap()))
        assertEquals(File("/xdg/extrusionextraction"), appConfigDirectory("Linux", home, mapOf("XDG_CONFIG_HOME" to "/xdg")))
        assertEquals(File("/home/u/Library/Application Support/ExtrusionExtraction"), appConfigDirectory("Mac OS X", home, emptyMap()))
        assertEquals(File("C:\\Roaming/ExtrusionExtraction"), appConfigDirectory("Windows 11", home, mapOf("APPDATA" to "C:\\Roaming")))
        assertEquals(File(File(home, "AppData/Roaming"), "ExtrusionExtraction"), appConfigDirectory("Windows 11", home, emptyMap()))
    }
}
