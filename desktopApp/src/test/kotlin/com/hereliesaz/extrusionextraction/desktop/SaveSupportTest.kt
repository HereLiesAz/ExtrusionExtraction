package com.hereliesaz.extrusionextraction.desktop

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SaveSupportTest {
    private fun dir(): File = Files.createTempDirectory("ee-save-").toFile()

    @Test fun `extension is appended only when missing and kept in any case`() {
        assertEquals(File("/a/foo.glb"), withExtension(File("/a/foo"), ".glb"))
        assertEquals(File("/a/foo.GLB"), withExtension(File("/a/foo.GLB"), ".glb"))
        assertEquals(File("/a/foo.model.glb"), withExtension(File("/a/foo.model"), ".glb"))
        assertEquals(File("/a/job.eejob"), withExtension(File("/a/job"), ".eejob"))
    }

    @Test fun `a typed name that resolves onto an existing file is not written blindly`() {
        val d = dir(); val existing = File(d, "foo.glb").apply { writeText("precious") }
        // The OS confirmed overwrite of "foo" (which does not exist), not of foo.glb.
        assertEquals(SaveDecision.Reprompt(existing), decideSave(File(d, "foo"), ".glb"))
    }

    @Test fun `no prompt is needed when the name already has the extension or the resolved file is new`() {
        val d = dir(); File(d, "foo.glb").writeText("x")
        // The OS already asked about foo.glb itself.
        assertEquals(SaveDecision.Write(File(d, "foo.glb")), decideSave(File(d, "foo.glb"), ".glb"))
        assertEquals(SaveDecision.Write(File(d, "bar.glb")), decideSave(File(d, "bar"), ".glb"))
    }

    @Test fun `the dialog is reopened preselected with the resolved name until the OS has confirmed it`() {
        val d = dir(); File(d, "foo.glb").writeText("old")
        val asked = mutableListOf<Pair<String, File?>>()
        val result = resolveSaveTarget(".glb", "model.glb") { name, directory ->
            asked += name to directory
            if (asked.size == 1) File(d, "foo") else File(directory, name) // second round: user accepts the preselection
        }
        assertEquals(File(d, "foo.glb"), result)
        assertEquals(listOf("model.glb", "foo.glb"), asked.map { it.first })
        assertNull(asked[0].second)
        assertEquals(d.absoluteFile, asked[1].second)
    }

    @Test fun `cancel at any round returns null and writes nothing`() {
        val d = dir(); File(d, "foo.glb").writeText("old")
        assertNull(resolveSaveTarget(".glb", "m.glb") { _, _ -> null })
        var n = 0
        assertNull(resolveSaveTarget(".glb", "m.glb") { _, _ -> if (n++ == 0) File(d, "foo") else null })
        assertEquals("old", File(d, "foo.glb").readText())
    }

    @Test fun `a person who keeps dropping the extension is stopped after a bounded number of rounds`() {
        val d = dir(); File(d, "foo.glb").writeText("old")
        var rounds = 0
        val failure = assertFailsWith<IOException> { resolveSaveTarget(".glb", "m.glb") { _, _ -> rounds++; File(d, "foo") } }
        assertEquals(MAX_SAVE_ROUNDS, rounds)
        assertTrue(failure.message!!.contains(".glb"))
    }

    @Test fun `atomic write creates and replaces and leaves no temporary file`() {
        val d = dir(); val target = File(d, "out.glb")
        writeAtomically(target, byteArrayOf(1, 2, 3))
        assertEquals(listOf<Byte>(1, 2, 3), target.readBytes().toList())
        writeAtomically(target, byteArrayOf(9))
        assertEquals(listOf<Byte>(9), target.readBytes().toList())
        assertEquals(listOf("out.glb"), d.list()!!.toList())
    }

    @Test fun `a failure part way keeps the previous file intact and cleans up`() {
        val d = dir(); val target = File(d, "out.glb").apply { writeText("previous export") }
        assertFailsWith<IOException> {
            writeAtomically(target) { out -> out.write("partial".toByteArray()); throw IOException("disk full") }
        }
        assertEquals("previous export", target.readText())
        assertEquals(listOf("out.glb"), d.list()!!.toList(), "temp file must not be left behind")
    }

    @Test fun `a failed first write leaves no destination at all`() {
        val d = dir(); val target = File(d, "new.glb")
        assertFailsWith<IllegalStateException> { writeAtomically(target) { error("boom") } }
        assertFalse(target.exists()); assertEquals(0, d.list()!!.size)
    }

    @Test fun `missing parent directories are created`() {
        val d = dir(); val target = File(d, "a/b/c.glb")
        writeAtomically(target, byteArrayOf(5))
        assertTrue(target.isFile)
    }
}
