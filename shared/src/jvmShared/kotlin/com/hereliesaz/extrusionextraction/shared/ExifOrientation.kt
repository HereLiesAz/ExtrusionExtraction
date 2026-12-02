package com.hereliesaz.extrusionextraction.shared

import java.io.InputStream

/**
 * EXIF orientation support for JPEG references, shared by the desktop (ImageIO) and Android (BitmapFactory)
 * adapters. Neither decoder applies the orientation tag, so a phone photo taken in portrait arrives sideways
 * unless the pixels are turned afterwards.
 *
 * Orientation values follow the EXIF/TIFF definition (what must be done to the stored pixels to display them):
 * 1 none, 2 mirror horizontally, 3 rotate 180, 4 mirror vertically, 5 transpose, 6 rotate 90 clockwise,
 * 7 transverse, 8 rotate 90 counter-clockwise.
 */
const val EXIF_ORIENTATION_NORMAL = 1

/** Upper bound on the bytes inspected: EXIF lives in a single APP1 segment, which JPEG limits to 64 KiB. */
const val EXIF_HEADER_SCAN_BYTES = 128 * 1024

/** Pixels (ARGB, row-major) with their dimensions. */
class OrientedPixels(val pixels: IntArray, val width: Int, val height: Int)

/** Orientation 1..8 declared by a JPEG's EXIF APP1 segment; 1 when absent, malformed, or not a JPEG. */
fun readExifOrientation(jpeg: ByteArray): Int = try { parseExifOrientation(jpeg) } catch (_: RuntimeException) { EXIF_ORIENTATION_NORMAL }

/** Reads only the header of [input] (it is not closed) and returns its EXIF orientation, 1 on any problem. */
fun readExifOrientation(input: InputStream): Int {
    val head = ByteArray(EXIF_HEADER_SCAN_BYTES)
    var filled = 0
    while (filled < head.size) {
        val n = input.read(head, filled, head.size - filled)
        if (n <= 0) break
        filled += n
    }
    return readExifOrientation(head.copyOf(filled))
}

private fun parseExifOrientation(b: ByteArray): Int {
    if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return EXIF_ORIENTATION_NORMAL
    var p = 2
    while (p + 4 <= b.size) {
        if (b[p] != 0xFF.toByte()) return EXIF_ORIENTATION_NORMAL
        var marker = b[p + 1].toInt() and 0xFF
        // Fill bytes: any number of 0xFF may precede the marker code.
        while (marker == 0xFF && p + 2 < b.size) { p++; marker = b[p + 1].toInt() and 0xFF }
        p += 2
        if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) continue // standalone markers
        if (marker == 0xDA || marker == 0xD9) return EXIF_ORIENTATION_NORMAL // image data reached: no EXIF
        if (p + 2 > b.size) return EXIF_ORIENTATION_NORMAL
        val length = u16(b, p, false)
        if (length < 2) return EXIF_ORIENTATION_NORMAL
        val end = p + length
        if (marker == 0xE1 && length >= 2 + 6 + 8 && end <= b.size && matchesExifHeader(b, p + 2)) {
            return tiffOrientation(b, p + 8, end)
        }
        p = end
    }
    return EXIF_ORIENTATION_NORMAL
}

private fun matchesExifHeader(b: ByteArray, at: Int): Boolean {
    val magic = byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0)
    return magic.indices.all { b[at + it] == magic[it] }
}

/** [tiff] is the offset of the TIFF header; [limit] the exclusive end of the segment. */
private fun tiffOrientation(b: ByteArray, tiff: Int, limit: Int): Int {
    val little = when {
        b[tiff] == 'I'.code.toByte() && b[tiff + 1] == 'I'.code.toByte() -> true
        b[tiff] == 'M'.code.toByte() && b[tiff + 1] == 'M'.code.toByte() -> false
        else -> return EXIF_ORIENTATION_NORMAL
    }
    if (u16(b, tiff + 2, little) != 42) return EXIF_ORIENTATION_NORMAL
    val ifd = tiff.toLong() + u32(b, tiff + 4, little)
    if (ifd < 0 || ifd + 2 > limit) return EXIF_ORIENTATION_NORMAL
    val count = u16(b, ifd.toInt(), little)
    for (i in 0 until count) {
        val entry = ifd.toInt() + 2 + i * 12
        if (entry + 12 > limit) return EXIF_ORIENTATION_NORMAL
        if (u16(b, entry, little) != 0x0112) continue
        val type = u16(b, entry + 2, little)
        val n = u32(b, entry + 4, little)
        if (type != 3 || n < 1) return EXIF_ORIENTATION_NORMAL // orientation is one SHORT
        val value = u16(b, entry + 8, little)
        return if (value in 1..8) value else EXIF_ORIENTATION_NORMAL
    }
    return EXIF_ORIENTATION_NORMAL
}

private fun u16(b: ByteArray, at: Int, little: Boolean): Int {
    val x = b[at].toInt() and 0xFF
    val y = b[at + 1].toInt() and 0xFF
    return if (little) y shl 8 or x else x shl 8 or y
}

private fun u32(b: ByteArray, at: Int, little: Boolean): Long {
    var v = 0L
    for (i in 0 until 4) {
        val byte = (b[at + (if (little) 3 - i else i)].toLong() and 0xFF)
        v = v shl 8 or byte
    }
    return v
}

/** True when displaying the orientation swaps width and height (5..8). */
fun exifSwapsAxes(orientation: Int): Boolean = orientation in 5..8

/**
 * Returns the pixels as they must be displayed for [orientation]. Orientation 1 (and any value outside 2..8)
 * returns the input unchanged without copying.
 */
fun applyExifOrientation(pixels: IntArray, width: Int, height: Int, orientation: Int): OrientedPixels {
    require(width > 0 && height > 0 && pixels.size >= width * height) { "Pixel buffer does not match $width x $height." }
    if (orientation !in 2..8) return OrientedPixels(pixels, width, height)
    val swap = exifSwapsAxes(orientation)
    val dw = if (swap) height else width
    val dh = if (swap) width else height
    val out = IntArray(dw * dh)
    for (y in 0 until dh) for (x in 0 until dw) {
        val sx: Int
        val sy: Int
        when (orientation) {
            2 -> { sx = width - 1 - x; sy = y }
            3 -> { sx = width - 1 - x; sy = height - 1 - y }
            4 -> { sx = x; sy = height - 1 - y }
            5 -> { sx = y; sy = x }
            6 -> { sx = y; sy = height - 1 - x }
            7 -> { sx = width - 1 - y; sy = height - 1 - x }
            else -> { sx = width - 1 - y; sy = x } // 8
        }
        out[y * dw + x] = pixels[sy * width + sx]
    }
    return OrientedPixels(out, dw, dh)
}
