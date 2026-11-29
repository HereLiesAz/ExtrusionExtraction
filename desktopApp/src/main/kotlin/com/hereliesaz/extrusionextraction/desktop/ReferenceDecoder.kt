package com.hereliesaz.extrusionextraction.desktop

import com.hereliesaz.extrusionextraction.shared.IMAGE_SIZE
import com.hereliesaz.extrusionextraction.shared.ViewImage
import com.hereliesaz.extrusionextraction.shared.fitReferenceImage
import java.io.File
import javax.imageio.ImageIO

/** Decode ordered references identically in the desktop and headless notebook adapters. */
internal fun decodeReference(file: File): ViewImage {
    val image=ImageIO.createImageInputStream(file).use { input->
        val readers=ImageIO.getImageReaders(input)
        require(readers.hasNext()) { "Unsupported image: ${file.name}" }
        val reader=readers.next()
        try {
            reader.input=input
            val width=reader.getWidth(0);val height=reader.getHeight(0)
            require(width.toLong()*height<=40_000_000) { "Image exceeds pixel limit." }
            val step=maxOf(1,maxOf(width,height)/(IMAGE_SIZE*2))
            val params=reader.defaultReadParam
            params.setSourceSubsampling(step,step,0,0)
            reader.read(0,params)
        } finally { reader.dispose() }
    }
    // Same aspect-preserving, alpha-aware framing as the desktop, Android and web workspaces.
    return fitReferenceImage(file.name,image.width,image.height,
        image.getRGB(0,0,image.width,image.height,null,0,image.width))
}
