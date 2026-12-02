package com.hereliesaz.extrusionextraction.desktop

import com.hereliesaz.extrusionextraction.shared.EXIF_HEADER_SCAN_BYTES
import com.hereliesaz.extrusionextraction.shared.IMAGE_SIZE
import com.hereliesaz.extrusionextraction.shared.ViewImage
import com.hereliesaz.extrusionextraction.shared.applyExifOrientation
import com.hereliesaz.extrusionextraction.shared.detectUnsupportedImage
import com.hereliesaz.extrusionextraction.shared.fitReferenceImage
import com.hereliesaz.extrusionextraction.shared.readExifOrientation
import com.hereliesaz.extrusionextraction.shared.unsupportedImageReason
import java.io.File
import javax.imageio.ImageIO

/** A reference that cannot be decoded. [reason] is file-name free (the batch names the file); [message] names it. */
internal class ReferenceDecodeException(val fileName: String, val reason: String) :
    IllegalArgumentException("$fileName: $reason")

/**
 * Decode one ordered reference identically in the desktop and headless notebook adapters.
 * HEIC/AVIF are rejected with an actionable reason (ImageIO has no reader), and the EXIF orientation of a JPEG is
 * applied so a portrait phone photo arrives upright.
 */
internal fun decodeReference(file: File): ViewImage {
    val head = file.inputStream().use { it.readNBytes(EXIF_HEADER_SCAN_BYTES) }
    detectUnsupportedImage(head)?.let { throw ReferenceDecodeException(file.name, unsupportedImageReason(it)) }
    val image=ImageIO.createImageInputStream(file).use { input->
        val readers=ImageIO.getImageReaders(input)
        if(!readers.hasNext()) throw ReferenceDecodeException(file.name,"Unsupported image format")
        val reader=readers.next()
        try {
            reader.input=input
            val width=reader.getWidth(0);val height=reader.getHeight(0)
            if(width.toLong()*height>40_000_000) throw ReferenceDecodeException(file.name,"Image exceeds pixel limit.")
            val step=maxOf(1,maxOf(width,height)/(IMAGE_SIZE*2))
            val params=reader.defaultReadParam
            params.setSourceSubsampling(step,step,0,0)
            reader.read(0,params)
        } finally { reader.dispose() }
    }
    val oriented=applyExifOrientation(image.getRGB(0,0,image.width,image.height,null,0,image.width),
        image.width,image.height,readExifOrientation(head))
    // Same aspect-preserving, alpha-aware framing as the desktop, Android and web workspaces.
    return fitReferenceImage(file.name,oriented.width,oriented.height,oriented.pixels)
}
