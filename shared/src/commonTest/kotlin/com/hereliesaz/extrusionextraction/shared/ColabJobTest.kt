package com.hereliesaz.extrusionextraction.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Independent byte-level fixtures establish ordering and strict decoding. */
class ColabJobTest {
    private val refs=List(4){i->ViewImage("duplicate",IntArray(504*504){if(it==0) 0x12345678+i else 0})}
    private val imageBytes=20+504*504*4

    @Test fun declaredFormatNameIsTheWireMagic() {
        val bytes=encodeColabJob(ColabJob(refs,72,true,false,true))
        assertEquals(COLAB_JOB_FORMAT,bytes.copyOfRange(0,4).decodeToString())
    }

    @Test fun wireHeaderAndPixelsAreStable() {
        val bytes=encodeColabJob(ColabJob(refs,72,true,false,true))
        assertEquals(16+4*imageBytes,bytes.size)
        assertContentEquals(byteArrayOf(69,69,74,50,0,0,0,72,0,0,0,5,0,0,0,4),bytes.copyOfRange(0,16))
        // Reference 1: full-grid bounds, flags (the fixture has transparent pixels, so source mask=1), then pixels.
        assertContentEquals(byteArrayOf(0,0,0,0,0,0,0,0,0,0,1,-8,0,0,1,-8,0,0,0,1),bytes.copyOfRange(16,36))
        assertContentEquals(byteArrayOf(18,52,86,120),bytes.copyOfRange(36,40))
        assertContentEquals(byteArrayOf(18,52,86,121),bytes.copyOfRange(16+imageBytes+20,16+imageBytes+24))
        val decoded=decodeColabJob(bytes)
        assertEquals(72,decoded.cells)
        assertEquals(true,decoded.mask)
        assertEquals(false,decoded.template)
        assertEquals(true,decoded.learned)
        assertEquals(listOf(0x12345678,0x12345679,0x1234567a,0x1234567b),decoded.images.map{it.argb[0]})
    }

    @Test fun malformedJobsAreRejected() {
        val bytes=encodeColabJob(ColabJob(refs,32,false,true,false))
        assertFailsWith<IllegalArgumentException>{decodeColabJob(bytes.copyOf(bytes.size-1))}
        assertFailsWith<IllegalArgumentException>{decodeColabJob(bytes.copyOf(bytes.size+1))}
        for((offset,value) in listOf(3 to 51,7 to 31,11 to 8,15 to 25)){
            val corrupt=bytes.copyOf().apply{this[offset]=value.toByte()}
            assertFailsWith<IllegalArgumentException>{decodeColabJob(corrupt)}
        }
        // Per-image metadata: negative, empty, out-of-grid bounds and unknown image flag bits.
        val mutations=mapOf<String,(ByteArray)->Unit>(
            "negative left" to {b->b[16]=0x80.toByte()},
            "negative top" to {b->b[20]=0x80.toByte()},
            "empty box (right=0)" to {b->b[26]=0;b[27]=0},
            "right beyond grid" to {b->b[25]=0x7f},
            "bottom beyond grid" to {b->b[28]=1},
            "unknown image flag" to {b->b[35]=4})
        for((name,mutate) in mutations){
            val corrupt=bytes.copyOf().also(mutate)
            assertFailsWith<IllegalArgumentException>(name){decodeColabJob(corrupt)}
        }
    }

    @Test fun supersededEej1IsRejectedWithAClearMessage() {
        val bytes=encodeColabJob(ColabJob(refs,32,false,true,false))
        val legacy=bytes.copyOf().apply{this[3]=49} // magic EEJ1
        val failure=assertFailsWith<IllegalArgumentException>{decodeColabJob(legacy)}
        assertTrue(failure.message!!.contains("EEJ1") && failure.message!!.contains("Export the job again"),failure.message)
        // A genuine EEJ1 file (16-byte header + ARGB only) is rejected on version, not misparsed.
        val real=ByteArray(16+4*504*504*4).apply{this[0]=69;this[1]=69;this[2]=74;this[3]=49;this[7]=32;this[11]=2;this[15]=4}
        val realFailure=assertFailsWith<IllegalArgumentException>{decodeColabJob(real)}
        assertTrue(realFailure.message!!.contains("EEJ1"),realFailure.message)
    }

    /** An opaque non-square photo has transparent padding around real bounds. Colab must not turn that
     * padding into a "hand-made silhouette", which would skip segmentation and count padding as background.
     */
    @Test fun nonSquareOpaquePhotoSurvivesTheRoundTripExactly() {
        val photo=IntArray(300*200){0xFF000000.toInt() or (0x203040+it)}
        val fitted=fitReferenceImage("photo",300,200,photo)
        assertFalse(hasForegroundMask(fitted),"Opaque photos have no source mask.")
        assertTrue(fitted.argb.any{it.ushr(24)<128},"Fixture must contain transparent padding.")
        assertTrue(fitted.sourceBounds!=ReferenceBounds(0,0,IMAGE_SIZE,IMAGE_SIZE))
        // The pre-EEJ2 decode rebuilt images with default bounds and a mask inferred from alpha:
        assertTrue(ViewImage("x",fitted.argb).sourceMask,"Old inference would have flagged the padding as a cutout.")
        val cutout=fitReferenceImage("cut",64,64,IntArray(64*64){if(it%64<32) 0xFFAA5533.toInt() else 0}).let{
            // 64x64 with a transparent half touching the opaque half at the crop edge: masked and cropped.
            assertTrue(it.sourceMask && it.croppedForeground);it
        }
        val tall=fitReferenceImage("tall",58,187,IntArray(58*187){if(it%58 in 10..47 && it/58 in 20..179) 0xFFAA5533.toInt() else 0})
        val job=ColabJob(listOf(fitted,cutout,tall,fitted),48,true,true,false)
        val decoded=decodeColabJob(encodeColabJob(job))
        for((expected,actual) in job.images.zip(decoded.images)) {
            assertEquals(expected.sourceBounds,actual.sourceBounds)
            assertEquals(expected.sourceMask,actual.sourceMask)
            assertEquals(expected.croppedForeground,actual.croppedForeground)
            assertContentEquals(expected.argb,actual.argb)
        }
        assertFalse(hasForegroundMask(decoded.images[0]),"Segmentation must still run for the opaque photo.")
        assertTrue(hasForegroundMask(decoded.images[1]))
        assertTrue(decoded.images[1].croppedForeground)
        assertEquals(job.images[0].observed(0),decoded.images[0].observed(0))
        assertFalse(decoded.images[0].observed(0),"Padding must stay unobserved.")
    }
}
