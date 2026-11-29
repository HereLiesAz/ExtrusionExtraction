package com.hereliesaz.extrusionextraction.desktop

import com.hereliesaz.extrusionextraction.shared.RigMode
import com.hereliesaz.extrusionextraction.shared.ReferenceBounds
import com.hereliesaz.extrusionextraction.shared.OnnxDevice
import com.hereliesaz.extrusionextraction.shared.LearnedRigDevice
import com.hereliesaz.extrusionextraction.shared.parseReconstructionAcceleration
import com.hereliesaz.extrusionextraction.shared.checkOnnxExecution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

/** Tests independent variant orchestration without requiring neural models. */
class HeadlessTest {
    @Test fun deviceSelectionIsExplicitAndIndependent() {
        val defaults=parseReconstructionAcceleration(null,null)
        assertEquals(OnnxDevice.CPU,defaults.onnx)
        assertEquals(LearnedRigDevice.CPU,defaults.learnedRig)
        val gpu=parseReconstructionAcceleration("cuda","vulkan")
        assertEquals(OnnxDevice.CUDA,gpu.onnx)
        assertEquals(LearnedRigDevice.VULKAN,gpu.learnedRig)
        assertEquals(LearnedRigDevice.CPU,parseReconstructionAcceleration("cuda","cpu").learnedRig)
        assertFailsWith<IllegalStateException>{parseReconstructionAcceleration("auto","cpu")}
        assertFailsWith<IllegalStateException>{parseReconstructionAcceleration("cpu","cuda")}
    }

    @Test fun cpuProbeExecutesRealOnnxGraph() {
        checkOnnxExecution(OnnxDevice.CPU)
    }

    @Test fun failedVariantDoesNotPreventAnother() = runBlocking {
        val completed = mutableListOf<RigMode>()
        val failures = runRigVariants(listOf(RigMode.LEARNED, RigMode.TEMPLATE)) {
            if (it == RigMode.LEARNED) error("fixture failure")
            completed.add(it)
        }
        assertEquals(listOf(RigMode.TEMPLATE), completed)
        assertEquals(listOf("LEARNED: fixture failure"), failures)
    }

    @Test fun cancellationDoesNotStartLaterVariant() = runBlocking {
        val attempted = mutableListOf<RigMode>()
        assertFailsWith<CancellationException> {
            runRigVariants(listOf(RigMode.LEARNED, RigMode.TEMPLATE)) {
                attempted.add(it)
                throw CancellationException("fixture cancellation")
            }
        }
        assertEquals(listOf(RigMode.LEARNED), attempted)
    }

    private fun thinReference(edgeContact:Boolean):DecodedFixture {
        val file=java.io.File.createTempFile("thin",".png")
        val image=BufferedImage(58,187,BufferedImage.TYPE_INT_ARGB)
        for(y in 20 until 180) for(x in 10 until 48) image.setRGB(x,y,0xFFAA5533.toInt())
        if(edgeContact) for(y in 20 until 180) image.setRGB(0,y,0xFFAA5533.toInt())
        ImageIO.write(image,"png",file)
        return DecodedFixture(file,decodeReference(file))
    }
    private class DecodedFixture(val file:java.io.File,val view:com.hereliesaz.extrusionextraction.shared.ViewImage)

    /** Regression: headless decoding once stretched thin references to a square grid. */
    @Test fun nonSquareReferenceKeepsAspectAndMask() {
        val fixture=thinReference(false)
        try {
            val v=fixture.view
            // 58x187 scales by 456/187 onto the 504 grid and is centered.
            assertEquals(ReferenceBounds(181,24,322,480),v.sourceBounds)
            assertTrue(v.sourceMask,"Source transparency was not detected.")
            assertTrue(!v.croppedForeground,"Interior subject must not be flagged as cropped.")
            assertTrue(v.observed(200*504+250),"Opaque source pixel must be observed.")
            for(p in listOf(0 to 0,503 to 0,0 to 503,503 to 503,180 to 100,322 to 100,250 to 23,250 to 480))
                assertTrue(!v.observed(p.second*504+p.first),"Padding must be unobserved at $p.")
            assertEquals(0xFF,v.argb[200*504+250] ushr 24,"Opaque pixel lost alpha.")
            assertEquals(0,v.argb[0] ushr 24,"Padding must stay transparent.")
        } finally { fixture.file.delete() }
    }

    @Test fun referenceTouchingCropEdgeIsFlagged() {
        val fixture=thinReference(true)
        try { assertTrue(fixture.view.croppedForeground,"Crop-edge contact was not reported.") }
        finally { fixture.file.delete() }
    }
}
