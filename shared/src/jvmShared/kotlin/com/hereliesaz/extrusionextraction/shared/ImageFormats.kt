package com.hereliesaz.extrusionextraction.shared

/** Container families that the desktop's ImageIO cannot decode and that phones commonly produce. */
enum class UnsupportedImageKind(val label: String) { HEIF("HEIC"), AVIF("AVIF") }

private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs", "mif1", "msf1")
private val AVIF_BRANDS = setOf("avif", "avis")

/**
 * Sniffs an ISO base media `ftyp` box. Returns the family when the major brand (or, for HEIF, a compatible brand)
 * names a format ImageIO has no reader for, else null. An AVIF file also lists `mif1`, so AVIF is tested first.
 */
fun detectUnsupportedImage(head: ByteArray): UnsupportedImageKind? {
    if (head.size < 12) return null
    if (!(head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() && head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte())) return null
    fun brand(at: Int) = String(head, at, 4, Charsets.ISO_8859_1)
    val boxSize = ((head[0].toInt() and 0xFF) shl 24) or ((head[1].toInt() and 0xFF) shl 16) or
        ((head[2].toInt() and 0xFF) shl 8) or (head[3].toInt() and 0xFF)
    val end = if (boxSize in 16..head.size) boxSize else head.size
    val brands = buildList {
        add(brand(8))
        var at = 16 // bytes 12..15 are the minor version
        while (at + 4 <= end) { add(brand(at)); at += 4 }
    }
    return when {
        brands[0] in AVIF_BRANDS -> UnsupportedImageKind.AVIF
        brands.any { it in AVIF_BRANDS } && brands[0] !in HEIF_BRANDS -> UnsupportedImageKind.AVIF
        brands[0] in HEIF_BRANDS -> UnsupportedImageKind.HEIF
        brands.any { it == "heic" || it == "heix" } -> UnsupportedImageKind.HEIF
        else -> null
    }
}

/** The per-file reason shown when [kind] cannot be decoded on this platform. */
fun unsupportedImageReason(kind: UnsupportedImageKind): String = when (kind) {
    UnsupportedImageKind.HEIF -> "HEIC is not supported on desktop; export as JPEG"
    UnsupportedImageKind.AVIF -> "AVIF is not supported on desktop; export as JPEG or PNG"
}
