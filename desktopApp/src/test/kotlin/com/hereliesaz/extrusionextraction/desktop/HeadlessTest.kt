package com.hereliesaz.extrusionextraction.desktop

import com.hereliesaz.extrusionextraction.shared.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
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

    /** A photo atlas with relief carries a normal map and a TANGENT/normalTexture GLB. The worker's
     * publish path must still produce a bundle the importers accept (they reject the trailer).
     */
    @Test fun publishedColabBundleFromAReliefAtlasIsImportable() {
        val n=IMAGE_SIZE
        val view=CameraView(ViewImage("t",IntArray(n*n){0xff808080.toInt()}),
            FloatArray(n*n){2f+.005f*kotlin.math.sin(2f*Math.PI.toFloat()*((it%n)-252)/24f)},FloatArray(n*n){1f},
            floatArrayOf(100f,0f,252f,0f,100f,252f,0f,0f,1f),floatArrayOf(1f,0f,0f,1f,0f,1f,0f,2f,0f,0f,1f,3f))
        val mesh=Mesh(listOf(Vec3(0f,0f,0f),Vec3(.1f,0f,0f),Vec3(0f,.1f,0f)),List(3){Vec3(0f,0f,1f)},intArrayOf(0,1,2))
        val atlas=assertNotNull(bakeTextureAtlas(mesh,PhotoTexture(ReconstructionFrame(view,Vec3(0f,0f,-2f),2f,.01f),listOf(view))))
        assertNotNull(atlas.normalPng,"Fixture needs relief.")
        val model=GeneratedModel(mesh,null,atlas,writeGlb(mesh,null,atlas))
        val root=java.nio.file.Files.createTempDirectory("ee-headless-publish").toFile()
        try {
            val staging=java.io.File(root,"staging").also{it.mkdirs()}
            val output=java.io.File(root,"out").also{it.mkdirs()}
            publishColabBundle(staging,output,emptyMap(),RigMode.NONE,model)
            val decoded=java.io.File(output,"reconstruction.eeresult").inputStream().buffered().use(::readColabResult)
            val imported=decoded.getValue(RigMode.NONE)
            assertNull(assertNotNull(imported.atlas).normalPng)
            val json=String(imported.glb,Charsets.ISO_8859_1)
            assertFalse(json.contains("TANGENT") || json.contains("normalTexture"))
            assertContentEquals(atlas.png,imported.atlas!!.png)
            assertTrue(java.io.File(staging,"NONE").isFile,"The staged packet is kept for later bundle rewrites.")
        } finally { root.deleteRecursively() }
    }

    @Test fun failedBundlePublishLeavesNothingBehind() {
        val root=java.nio.file.Files.createTempDirectory("ee-headless-publish").toFile()
        try {
            val staging=java.io.File(root,"staging").also{it.mkdirs()}
            val output=java.io.File(root,"out").also{it.mkdirs()}
            val mesh=Mesh(listOf(Vec3(0f,0f,0f),Vec3(1f,0f,0f),Vec3(0f,1f,0f)),List(3){Vec3(0f,0f,1f)},intArrayOf(0,1,2))
            val glb=writeGlb(mesh,null)
            // A bundle must start with the unrigged result; offering only a template variant is refused.
            assertFailsWith<IllegalArgumentException>{
                publishColabBundle(staging,output,emptyMap(),RigMode.TEMPLATE,GeneratedModel(mesh,null,null,glb))
            }
            assertFalse(java.io.File(output,"reconstruction.eeresult").exists())
            assertEquals(emptyList(),staging.list()!!.toList())
        } finally { root.deleteRecursively() }
    }
}
