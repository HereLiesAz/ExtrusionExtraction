package com.hereliesaz.extrusionextraction.shared

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class ExifOrientationTest {
    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val yellow = 0xFFFFFF00.toInt()

    /** Four solid quadrants: TL red, TR green, BL blue, BR yellow (solid blocks survive JPEG's loss). */
    private fun quadrants(w: Int, h: Int) = IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        when { y < h / 2 -> if (x < w / 2) red else green; else -> if (x < w / 2) blue else yellow }
    }

    private fun corners(p: OrientedPixels) = listOf(
        p.pixels[0], p.pixels[p.width - 1], p.pixels[(p.height - 1) * p.width], p.pixels[p.height * p.width - 1])

    /** Display corners (TL, TR, BL, BR) per the EXIF specification for a stored image with corners R, G, B, Y. */
    private val expected = mapOf(
        1 to listOf(red, green, blue, yellow),
        2 to listOf(green, red, yellow, blue),
        3 to listOf(yellow, blue, green, red),
        4 to listOf(blue, yellow, red, green),
        5 to listOf(red, blue, green, yellow),
        6 to listOf(blue, red, yellow, green),
        7 to listOf(yellow, green, blue, red),
        8 to listOf(green, yellow, red, blue),
    )

    @Test fun `pixel transform matches the EXIF table for all eight orientations on a non square image`() {
        val w = 6; val h = 4
        for (o in 1..8) {
            val out = applyExifOrientation(quadrants(w, h), w, h, o)
            assertEquals(expected.getValue(o), corners(out), "orientation $o corners")
            if (o in 5..8) { assertEquals(h, out.width); assertEquals(w, out.height) } else { assertEquals(w, out.width); assertEquals(h, out.height) }
        }
    }

    @Test fun `every pixel moves exactly once and quarter turns compose`() {
        val w = 5; val h = 3
        val src = IntArray(w * h) { it + 1 }
        for (o in 2..8) assertContentEquals(src.sortedArray(), applyExifOrientation(src, w, h, o).pixels.sortedArray(), "orientation $o")
        // Rotating 90 CW (6) twice equals rotating 180 (3).
        val once = applyExifOrientation(src, w, h, 6)
        val twice = applyExifOrientation(once.pixels, once.width, once.height, 6)
        assertContentEquals(applyExifOrientation(src, w, h, 3).pixels, twice.pixels)
        // 6 then 8 (CCW) is the identity.
        val back = applyExifOrientation(once.pixels, once.width, once.height, 8)
        assertContentEquals(src, back.pixels); assertEquals(w, back.width); assertEquals(h, back.height)
    }

    @Test fun `exact pixel positions for rotate clockwise`() {
        // 3x2 stored:  1 2 3 / 4 5 6   ->  rotated 90 CW displays 2x3:  4 1 / 5 2 / 6 3
        val out = applyExifOrientation(intArrayOf(1, 2, 3, 4, 5, 6), 3, 2, 6)
        assertEquals(2, out.width); assertEquals(3, out.height)
        assertContentEquals(intArrayOf(4, 1, 5, 2, 6, 3), out.pixels)
    }

    @Test fun `orientation one and out of range values return the input untouched`() {
        val p = intArrayOf(1, 2, 3, 4)
        assertSame(p, applyExifOrientation(p, 2, 2, 1).pixels)
        assertSame(p, applyExifOrientation(p, 2, 2, 0).pixels)
        assertSame(p, applyExifOrientation(p, 2, 2, 9).pixels)
    }

    @Test fun `mismatched buffer is rejected`() {
        assertFailsWith<IllegalArgumentException> { applyExifOrientation(IntArray(3), 2, 2, 6) }
    }

    private fun jpeg(w: Int, h: Int): ByteArray {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, w, h, quadrants(w, h), 0, w)
        return ByteArrayOutputStream().also { check(ImageIO.write(image, "jpeg", it)) }.toByteArray()
    }

    /** An APP1 Exif segment whose IFD0 holds [extra] entries then orientation (or only the extras when null). */
    private fun app1(orientation: Int?, little: Boolean, typeShort: Boolean = true, extraTags: Int = 0): ByteArray {
        fun u16(v: Int) = if (little) byteArrayOf(v.toByte(), (v shr 8).toByte()) else byteArrayOf((v shr 8).toByte(), v.toByte())
        fun u32(v: Int) = if (little) byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        else byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
        val entries = ByteArrayOutputStream()
        var count = 0
        repeat(extraTags) { // Tags below 0x0112, e.g. ImageDescription-like ASCII with inline value.
            entries.write(u16(0x010E + it)); entries.write(u16(2)); entries.write(u32(1)); entries.write(u32(0)); count++
        }
        if (orientation != null) {
            entries.write(u16(0x0112)); entries.write(u16(if (typeShort) 3 else 4)); entries.write(u32(1))
            entries.write(u16(orientation)); entries.write(byteArrayOf(0, 0)); count++
        }
        val tiff = ByteArrayOutputStream()
        tiff.write(if (little) "II".toByteArray() else "MM".toByteArray()); tiff.write(u16(42)); tiff.write(u32(8))
        tiff.write(u16(count)); tiff.write(entries.toByteArray()); tiff.write(u32(0))
        val payload = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff.toByteArray()
        val length = payload.size + 2
        return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) + payload
    }

    private fun inject(jpeg: ByteArray, segment: ByteArray, afterApp0: Boolean): ByteArray {
        var at = 2
        if (afterApp0) {
            check(jpeg[2] == 0xFF.toByte() && jpeg[3] == 0xE0.toByte()) { "ImageIO output should start with JFIF APP0" }
            at = 4 + (((jpeg[4].toInt() and 0xFF) shl 8) or (jpeg[5].toInt() and 0xFF))
        }
        return jpeg.copyOfRange(0, at) + segment + jpeg.copyOfRange(at, jpeg.size)
    }

    @Test fun `reads orientation 1 to 8 in both byte orders before and after JFIF`() {
        val base = jpeg(32, 16)
        for (o in 1..8) for (little in listOf(true, false)) for (afterApp0 in listOf(true, false)) {
            val bytes = inject(base, app1(o, little), afterApp0)
            assertEquals(o, readExifOrientation(bytes), "o=$o little=$little afterApp0=$afterApp0")
            assertEquals(o, readExifOrientation(ByteArrayInputStream(bytes)))
        }
    }

    @Test fun `finds orientation after other IFD entries`() {
        assertEquals(6, readExifOrientation(inject(jpeg(32, 16), app1(6, little = false, extraTags = 3), afterApp0 = true)))
    }

    @Test fun `a JPEG without EXIF is orientation 1`() {
        assertEquals(1, readExifOrientation(jpeg(32, 16)))
    }

    @Test fun `malformed or foreign input never throws and reads as 1`() {
        val good = inject(jpeg(32, 16), app1(6, true), afterApp0 = true)
        assertEquals(1, readExifOrientation(ByteArray(0)))
        assertEquals(1, readExifOrientation(byteArrayOf(1, 2, 3, 4, 5)))
        assertEquals(1, readExifOrientation("\u0089PNG\r\n\u001a\n".toByteArray(Charsets.ISO_8859_1)))
        assertEquals(1, readExifOrientation(inject(jpeg(32, 16), app1(9, true), true)), "value outside 1..8")
        assertEquals(1, readExifOrientation(inject(jpeg(32, 16), app1(6, true, typeShort = false), true)), "wrong tag type")
        // Truncate at every length inside the header region: must never throw.
        for (n in 0 until 80) readExifOrientation(good.copyOf(n))
        // Corrupt every single byte of the EXIF segment: must never throw.
        for (i in 0 until 60) { val c = good.copyOf(); c[i] = (c[i].toInt() xor 0x5A).toByte(); readExifOrientation(c) }
    }

    @Test fun `declared orientation turns real decoded JPEG pixels upright`() {
        val w = 32; val h = 16
        fun nearest(argb: Int) = listOf(red, green, blue, yellow).minBy { c ->
            (0..2).sumOf { s -> val d = ((argb shr (s * 8)) and 0xFF) - ((c shr (s * 8)) and 0xFF); d * d }
        }
        for (o in 1..8) {
            val bytes = inject(jpeg(w, h), app1(o, little = o % 2 == 0), afterApp0 = true)
            val decoded = ImageIO.read(ByteArrayInputStream(bytes))
            val pixels = decoded.getRGB(0, 0, decoded.width, decoded.height, null, 0, decoded.width)
            val out = applyExifOrientation(pixels, decoded.width, decoded.height, readExifOrientation(bytes))
            // Sample a few pixels inside each corner (away from JPEG ringing at the colour boundaries).
            fun at(x: Int, y: Int) = nearest(out.pixels[y * out.width + x])
            val got = listOf(at(2, 2), at(out.width - 3, 2), at(2, out.height - 3), at(out.width - 3, out.height - 3))
            assertEquals(expected.getValue(o), got, "orientation $o")
        }
    }
}
