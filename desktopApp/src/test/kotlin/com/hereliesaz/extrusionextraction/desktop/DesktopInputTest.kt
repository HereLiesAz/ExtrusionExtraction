package com.hereliesaz.extrusionextraction.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class DesktopInputTest {
    private fun cmd(key: Key, ctrl: Boolean = false, meta: Boolean = false, shift: Boolean = false, alt: Boolean = false,
                    mac: Boolean = false, type: KeyEventType = KeyEventType.KeyDown) =
        commandFor(key, type, ctrl, meta, shift, alt, mac)

    @Test fun `control or command plus O and E map to add and export`() {
        assertEquals(DesktopCommand.AddReferences, cmd(Key.O, ctrl = true))
        assertEquals(DesktopCommand.ExportGlb, cmd(Key.E, ctrl = true))
        assertEquals(DesktopCommand.AddReferences, cmd(Key.O, meta = true, mac = true))
        assertEquals(DesktopCommand.ExportGlb, cmd(Key.E, meta = true, mac = true))
    }

    @Test fun `the wrong command key for the platform does nothing`() {
        assertNull(cmd(Key.O, meta = true, mac = false), "Windows key is not a shortcut modifier")
        assertNull(cmd(Key.O, ctrl = true, mac = true), "Ctrl+O on a Mac is not Cmd+O")
        assertNull(cmd(Key.E, ctrl = true, meta = true, mac = true))
    }

    @Test fun `extra modifiers do not trigger commands`() {
        assertNull(cmd(Key.O, ctrl = true, shift = true))
        assertNull(cmd(Key.O, ctrl = true, alt = true)) // AltGr combinations on some layouts
        assertNull(cmd(Key.E, ctrl = true, shift = true, alt = true))
    }

    @Test fun `space and enter are the primary act only without any modifier`() {
        for (key in listOf(Key.Spacebar, Key.Enter, Key.NumPadEnter)) {
            assertEquals(DesktopCommand.PrimaryAct, cmd(key), key.toString())
            assertNull(cmd(key, ctrl = true), key.toString())
            assertNull(cmd(key, shift = true), key.toString())
            assertNull(cmd(key, alt = true), key.toString())
        }
    }

    @Test fun `plain letters and key releases are ignored`() {
        assertNull(cmd(Key.O)); assertNull(cmd(Key.E)); assertNull(cmd(Key.A, ctrl = true))
        assertNull(cmd(Key.O, ctrl = true, type = KeyEventType.KeyUp))
        assertNull(cmd(Key.Spacebar, type = KeyEventType.KeyUp))
    }

    @Test fun `hooks route each command and unset hooks consume nothing`() {
        val hooks = DesktopHooks()
        DesktopCommand.entries.forEach { assertNull(hooks.handlerFor(it)) }
        val add: () -> Unit = {}
        hooks.addReferences = add
        assertSame(add, hooks.handlerFor(DesktopCommand.AddReferences))
        assertNull(hooks.handlerFor(DesktopCommand.ExportGlb))
    }

    @Test fun `dropped files are sorted by what the app can do with them`() {
        val dir = Files.createTempDirectory("ee-drop-").toFile()
        val sub = File(dir, "folder").apply { mkdir() }
        val files = listOf("a.JPG", "b.png", "c.heic", "d.eeresult", "e.onnx", "f.GGUF", "g.eejob", "h.txt", "noext")
            .map { File(dir, it).apply { writeText("x") } }
        val dropped = classifyDropped(files + sub)
        assertEquals(listOf("a.JPG", "b.png", "c.heic"), dropped.images.map { it.name })
        assertEquals(listOf("d.eeresult"), dropped.results.map { it.name })
        assertEquals(listOf("e.onnx", "f.GGUF"), dropped.models.map { it.name })
        assertEquals(listOf("g.eejob"), dropped.jobs.map { it.name })
        assertEquals(setOf("h.txt", "noext", "folder"), dropped.ignored.map { it.name }.toSet())
        assertEquals(false, dropped.isEmpty)
        assertEquals(true, classifyDropped(listOf(File(dir, "h.txt"), sub)).isEmpty)
    }

    @Test fun `file URIs from a drag payload become files and anything else is refused`() {
        assertEquals(File("/tmp/a b.png"), fileFromDropUri("file:///tmp/a%20b.png"))
        assertEquals(File("/tmp/x.jpg"), fileFromDropUri("  FILE:///tmp/x.jpg\r\n"))
        assertNull(fileFromDropUri("https://example.com/x.png"))
        assertNull(fileFromDropUri("not a uri at all"))
        assertNull(fileFromDropUri(""))
    }
}
