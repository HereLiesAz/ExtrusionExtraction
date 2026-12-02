package com.hereliesaz.extrusionextraction.desktop

import com.hereliesaz.extrusionextraction.shared.IMAGE_SIZE
import com.hereliesaz.extrusionextraction.shared.ViewImage
import com.hereliesaz.extrusionextraction.shared.decodeBatch
import com.hereliesaz.extrusionextraction.shared.describeRejections
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ReferenceDecoderTest {
    private val dir: File = Files.createTempDirectory("ee-ref-").toFile()

    /** Left half red, right half blue. */
    private fun jpegBytes(w: Int, h: Int, orientation: Int?): ByteArray {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until h) for (x in 0 until w) image.setRGB(x, y, if (x < w / 2) 0xFF0000 else 0x0000FF)
        val jpeg = ByteArrayOutputStream().also { check(ImageIO.write(image, "jpeg", it)) }.toByteArray()
        if (orientation == null) return jpeg
        fun u16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
        fun u32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        val tiff = "II".toByteArray() + u16(42) + u32(8) + u16(1) + u16(0x0112) + u16(3) + u32(1) + u16(orientation) + u16(0) + u32(0)
        val payload = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff
        val app1 = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), ((payload.size + 2) shr 8).toByte(), (payload.size + 2).toByte()) + payload
        return jpeg.copyOfRange(0, 2) + app1 + jpeg.copyOfRange(2, jpeg.size)
    }

    private fun file(name: String, bytes: ByteArray) = File(dir, name).apply { writeBytes(bytes) }

    private fun ViewImage.at(fx: Double, fy: Double): Int {
        val b = sourceBounds
        val x = (b.left + (b.right - b.left) * fx).toInt().coerceIn(0, IMAGE_SIZE - 1)
        val y = (b.top + (b.bottom - b.top) * fy).toInt().coerceIn(0, IMAGE_SIZE - 1)
        return argb[y * IMAGE_SIZE + x]
    }
    private fun isRed(p: Int) = (p shr 16 and 0xFF) > 180 && (p and 0xFF) < 90
    private fun isBlue(p: Int) = (p and 0xFF) > 180 && (p shr 16 and 0xFF) < 90

    @Test fun `a landscape photo without EXIF stays landscape`() {
        val view = decodeReference(file("plain.jpg", jpegBytes(128, 64, null)))
        assertTrue(view.sourceBounds.right - view.sourceBounds.left > view.sourceBounds.bottom - view.sourceBounds.top)
        assertTrue(isRed(view.at(0.1, 0.5))); assertTrue(isBlue(view.at(0.9, 0.5)))
    }

    @Test fun `a phone photo tagged rotate 90 clockwise arrives upright`() {
        val view = decodeReference(file("portrait.jpg", jpegBytes(128, 64, 6)))
        val width = view.sourceBounds.right - view.sourceBounds.left
        val height = view.sourceBounds.bottom - view.sourceBounds.top
        assertTrue(height > width, "orientation 6 turns a 128x64 sensor image into a portrait")
        // The stored left half (red) becomes the top after a clockwise quarter turn.
        assertTrue(isRed(view.at(0.5, 0.1))); assertTrue(isBlue(view.at(0.5, 0.9)))
    }

    @Test fun `orientation 8 turns the other way`() {
        val view = decodeReference(file("ccw.jpg", jpegBytes(128, 64, 8)))
        assertTrue(isBlue(view.at(0.5, 0.1))); assertTrue(isRed(view.at(0.5, 0.9)))
    }

    @Test fun `HEIC is rejected with an actionable reason before ImageIO is consulted`() {
        val heic = "\u0000\u0000\u0000\u0018ftypheic\u0000\u0000\u0000\u0000mif1heic".toByteArray(Charsets.ISO_8859_1) + ByteArray(64)
        val failure = assertFailsWith<ReferenceDecodeException> { decodeReference(file("IMG_0001.HEIC", heic)) }
        assertEquals("HEIC is not supported on desktop; export as JPEG", failure.reason)
        assertTrue(failure.message!!.startsWith("IMG_0001.HEIC"))
    }

    @Test fun `unreadable and oversized input keep their existing messages`() {
        assertEquals("Unsupported image format", assertFailsWith<ReferenceDecodeException> { decodeReference(file("notes.png", "hello".toByteArray())) }.reason)
        val image = BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB)
        val bytes = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        // Declare a 7000x7000 (49M pixel) PNG by rewriting IHDR; the decoder must refuse on the header alone.
        val header = bytes.copyOf()
        fun put(at: Int, v: Int) { header[at] = (v shr 24).toByte(); header[at + 1] = (v shr 16).toByte(); header[at + 2] = (v shr 8).toByte(); header[at + 3] = v.toByte() }
        put(16, 7000); put(20, 7000)
        val crc = java.util.zip.CRC32().apply { update(header, 12, 17) }.value.toInt(); put(29, crc)
        assertEquals("Image exceeds pixel limit.", assertFailsWith<ReferenceDecodeException> { decodeReference(file("huge.png", header)) }.reason)
    }

    @Test fun `a mixed batch keeps the good files and names the bad ones`() {
        val good = file("a.jpg", jpegBytes(64, 64, null))
        val heic = file("b.heic", "\u0000\u0000\u0000\u0014ftypheic\u0000\u0000\u0000\u0000heic".toByteArray(Charsets.ISO_8859_1) + ByteArray(32))
        val junk = file("c.png", "x".toByteArray())
        val batch = decodeBatch(listOf(good, heic, junk), { it.name }) { f ->
            try { decodeReference(f) } catch (e: ReferenceDecodeException) { throw IllegalArgumentException(e.reason) }
        }
        assertEquals(listOf("a.jpg"), batch.accepted.map { it.name })
        assertEquals("Skipped 2 of 3 files: b.heic (HEIC is not supported on desktop; export as JPEG); c.png (Unsupported image format).",
            describeRejections(3, batch.rejected))
    }
}
