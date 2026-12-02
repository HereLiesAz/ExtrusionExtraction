package com.hereliesaz.extrusionextraction.shared

import java.io.File
import java.nio.file.Files
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReferenceInputTest {
    private fun ftyp(major: String, vararg compatible: String, minor: Int = 0): ByteArray {
        val brands = compatible.joinToString("")
        val size = 16 + brands.length
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()))
        out.write("ftyp".toByteArray()); out.write(major.toByteArray())
        out.write(byteArrayOf(0, 0, 0, minor.toByte())); out.write(brands.toByteArray())
        out.write(ByteArray(32)) // meta box etc.
        return out.toByteArray()
    }

    @Test fun `detects HEIC family by major brand`() {
        for (brand in listOf("heic", "heix", "mif1", "msf1", "hevc")) {
            assertEquals(UnsupportedImageKind.HEIF, detectUnsupportedImage(ftyp(brand)), brand)
        }
    }

    @Test fun `detects HEIC by compatible brand when the major brand is generic`() {
        assertEquals(UnsupportedImageKind.HEIF, detectUnsupportedImage(ftyp("isom", "iso2", "heic")))
        assertNull(detectUnsupportedImage(ftyp("isom", "iso2", "mp41")))
    }

    @Test fun `AVIF is told apart from HEIF even though it lists mif1`() {
        assertEquals(UnsupportedImageKind.AVIF, detectUnsupportedImage(ftyp("avif", "mif1", "miaf")))
    }

    @Test fun `ordinary images and short input are not flagged`() {
        assertNull(detectUnsupportedImage(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 0, 1)))
        assertNull(detectUnsupportedImage(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0, 0, 13)))
        assertNull(detectUnsupportedImage(ByteArray(0)))
        assertNull(detectUnsupportedImage(ByteArray(11)))
    }

    @Test fun `the HEIC message is actionable`() {
        assertEquals("HEIC is not supported on desktop; export as JPEG", unsupportedImageReason(UnsupportedImageKind.HEIF))
    }

    @Test fun `a bad file does not discard its neighbours and order is kept`() {
        val batch = decodeBatch(listOf("a.jpg", "b.heic", "c.png", "d.bmp"), { it }) { name ->
            when (name) {
                "b.heic" -> throw IllegalArgumentException("HEIC is not supported on desktop; export as JPEG")
                "d.bmp" -> throw IllegalStateException()
                else -> name.uppercase()
            }
        }
        assertContentEquals(listOf("A.JPG", "C.PNG"), batch.accepted)
        assertEquals(listOf("b.heic", "d.bmp"), batch.rejected.map { it.name })
        assertEquals("HEIC is not supported on desktop; export as JPEG", batch.rejected[0].reason)
        assertEquals("IllegalStateException", batch.rejected[1].reason)
    }

    @Test fun `out of memory becomes a rejection and cancellation propagates`() {
        val batch = decodeBatch(listOf("big"), { it }) { throw OutOfMemoryError() }
        assertEquals("Image is too large to decode", batch.rejected.single().reason)
        assertFailsWith<CancellationException> { decodeBatch(listOf("x"), { it }) { throw CancellationException("stop") } }
    }

    @Test fun `result succeeds with any good file and fails only when every file is bad`() {
        val mixed = BatchDecode(listOf(1), listOf(RejectedInput("b.heic", "HEIC is not supported on desktop; export as JPEG")))
        assertEquals(listOf(1), mixed.toResult(2).getOrThrow())
        val none = BatchDecode<Int>(emptyList(), listOf(RejectedInput("a.heic", "HEIC is not supported on desktop; export as JPEG")))
        assertEquals("Could not read a.heic: HEIC is not supported on desktop; export as JPEG.", none.toResult().exceptionOrNull()?.message)
        assertTrue(BatchDecode<Int>(emptyList(), emptyList()).toResult(0).isSuccess)
    }

    @Test fun `descriptions name every file`() {
        val two = listOf(RejectedInput("a.heic", "HEIC is not supported"), RejectedInput("b.png", "Unsupported image: b.png."))
        assertEquals("Skipped 2 of 5 files: a.heic (HEIC is not supported); b.png (Unsupported image: b.png).", describeRejections(5, two))
        assertEquals("None of the 2 files could be read: a.heic (HEIC is not supported); b.png (Unsupported image: b.png).", describeRejections(2, two))
        assertFailsWith<IllegalArgumentException> { describeRejections(1, emptyList()) }
    }
}

class ModelDirectoriesTest {
    private fun temp(): File = Files.createTempDirectory("ee-home-").toFile()

    @Test fun `default directory is the headless location under home`() {
        val home = temp()
        assertEquals(File(home, ".extrusionextraction/models"), defaultModelDirectory(home, emptyMap()))
        assertEquals(File("/x/models"), defaultModelDirectory(home, mapOf("EE_MODELS_DIR" to "/x/models")))
        assertEquals(File(home, ".extrusionextraction/models"), defaultModelDirectory(home, mapOf("EE_MODELS_DIR" to "  ")))
    }

    @Test fun `legacy models are moved so nothing is downloaded twice`() {
        val home = temp()
        val legacy = legacyModelDirectory(home)
        File(legacy, "da3.onnx").apply { parentFile.mkdirs(); writeText("depth") }
        File(legacy, "skintokens-f16/a.gguf").apply { parentFile.mkdirs(); writeText("gguf") }
        val problems = mutableListOf<String>()
        val dir = migratedModelDirectory(home, emptyMap(), problems::add)
        assertEquals("depth", File(dir, "da3.onnx").readText())
        assertEquals("gguf", File(dir, "skintokens-f16/a.gguf").readText())
        assertTrue(problems.isEmpty(), problems.toString())
        assertTrue(!File(home, ".extrusion-extraction").exists(), "empty legacy tree is pruned")
    }

    @Test fun `files already in the new directory win and legacy copies are kept`() {
        val home = temp()
        val target = defaultModelDirectory(home, emptyMap())
        File(target, "da3.onnx").apply { parentFile.mkdirs(); writeText("new") }
        val legacy = legacyModelDirectory(home)
        File(legacy, "da3.onnx").apply { parentFile.mkdirs(); writeText("old") }
        File(legacy, "u2net.onnx").writeText("seg")
        assertEquals(1, migrateLegacyModels(legacy, target))
        assertEquals("new", File(target, "da3.onnx").readText())
        assertEquals("seg", File(target, "u2net.onnx").readText())
        assertEquals("old", File(legacy, "da3.onnx").readText(), "never destroy a file that could not be merged")
    }

    @Test fun `migration is idempotent and a no-op without a legacy install or with an env override`() {
        val home = temp()
        assertEquals(0, migrateLegacyModels(legacyModelDirectory(home), defaultModelDirectory(home, emptyMap())))
        File(legacyModelDirectory(home), "da3.onnx").apply { parentFile.mkdirs(); writeText("depth") }
        val custom = File(home, "custom")
        migratedModelDirectory(home, mapOf("EE_MODELS_DIR" to custom.path))
        assertTrue(File(legacyModelDirectory(home), "da3.onnx").isFile, "override leaves the legacy install alone")
        migratedModelDirectory(home, emptyMap()); migratedModelDirectory(home, emptyMap())
        assertEquals("depth", File(defaultModelDirectory(home, emptyMap()), "da3.onnx").readText())
    }
}
