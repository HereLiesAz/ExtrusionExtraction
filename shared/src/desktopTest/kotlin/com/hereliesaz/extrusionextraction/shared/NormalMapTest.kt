package com.hereliesaz.extrusionextraction.shared

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.*

class NormalMapTest {
    private val n=IMAGE_SIZE
    private val k=floatArrayOf(100f,0f,252f,0f,100f,252f,0f,0f,1f)
    private val e=floatArrayOf(1f,0f,0f,1f,0f,1f,0f,2f,0f,0f,1f,3f)
    private fun view(depth:(Int)->Float)=CameraView(ViewImage("t",IntArray(n*n){0xff808080.toInt()}),
        FloatArray(n*n){depth(it%n)},FloatArray(n*n){1f},k,e)
    private val ripple=view{x->2f+.005f*sin(2f*PI.toFloat()*(x-252)/24f)}
    private val flat=view{2f}
    private fun frame(v:CameraView)=ReconstructionFrame(v,Vec3(0f,0f,-2f),2f,.01f)
    private val a=Vec3(0f,0f,0f);private val b=Vec3(.1f,0f,0f);private val c=Vec3(0f,.1f,0f)
    private val mesh=Mesh(listOf(a,b,c),List(3){Vec3(0f,0f,1f)},intArrayOf(0,1,2))
    private fun close(x:Vec3,y:Vec3,tol:Float) {
        assertEquals(x.x,y.x,tol,"x of $x vs $y");assertEquals(x.y,y.y,tol,"y of $x vs $y");assertEquals(x.z,y.z,tol,"z of $x vs $y")
    }
    private fun decode(png:ByteArray,x:Int,y:Int):Vec3 {
        val rgb=ImageIO.read(ByteArrayInputStream(png)).getRGB(x,y)
        fun v(s:Int)=(rgb shr s and 255)/255f*2f-1f
        return Vec3(v(16),v(8),v(0))
    }

    @Test fun modelDirectionInvertsDirection() {
        val rotated=CameraView(ripple.image,ripple.depth,ripple.confidence,k,
            floatArrayOf(0f,-1f,0f,1f,1f,0f,0f,2f,0f,0f,1f,3f))
        for(v in listOf(ripple,rotated)) {
            val f=frame(v);val d=Vec3(.3f,-.5f,.8f)
            close(d,f.modelDirection(f.direction(d)),1e-6f)
            close(d,f.direction(f.modelDirection(d)),1e-6f)
        }
    }

    @Test fun flatDepthHasNoReliefAndUnseenPointsHaveNone() {
        val flatRelief=PhotoTexture(frame(flat),listOf(flat)).detailForFace(a,b,c)(a)
        close(Vec3(0f,0f,0f),assertNotNull(flatRelief),2e-3f)
        val away=PhotoTexture(frame(ripple),listOf(ripple)).detailForFace(a,c,b)
        assertNull(away(a),"back-facing triangles are not observed")
        val behind=CameraView(ripple.image,FloatArray(n*n){1f},FloatArray(n*n){10f},k,e)
        assertNull(PhotoTexture(frame(ripple),listOf(behind)).detailForFace(a,b,c)(a),"occluded by nearer depth")
    }

    @Test fun reliefIsTheCameraSpaceDeltaCarriedIntoTheModelFrame() {
        val d=detailNormalDelta(ripple);val i=(252*n+252)*3
        val expected=Vec3(d[i],-d[i+1],-d[i+2])       // identity rotation: model is (x,-y,-z) of world
        assertTrue(abs(expected.x)>.02f)
        close(expected,assertNotNull(PhotoTexture(frame(ripple),listOf(ripple)).detailForFace(a,b,c)(a)),1e-5f)
    }

    @Test fun bakedMapReconstructsTheBentNormalThroughExportedTangents() {
        val atlas=assertNotNull(bakeTextureAtlas(mesh,PhotoTexture(frame(ripple),listOf(ripple))))
        val png=assertNotNull(atlas.normalPng)
        val image=ImageIO.read(ByteArrayInputStream(png));assertEquals(atlas.size,image.width)
        val normals=vertexNormals(mesh);val tangents=cornerTangents(mesh,atlas.uv,normals)
        // Charts are mirrored seen from outside, so handedness must be explicit and green must still point up.
        assertEquals(-1f,tangents.sign[0])
        val normal=normals[0];val t=tangents.tangent[0];val bitangent=normal.cross(t)*tangents.sign[0]
        assertTrue(bitangent.dot(c-a)<0f,"green points along -v, away from the chart's +v corner")
        assertTrue(t.dot(b-a)>0f,"red points along +u")
        // Texel (1,1) is corner a; the viewer rebuilds the world normal from its own tangent frame.
        val texel=decode(png,1,1)
        val rebuilt=(t*texel.x+bitangent*texel.y+normal*texel.z).unit()
        val d=detailNormalDelta(ripple);val i=(252*n+252)*3
        val expected=(normal+Vec3(d[i],-d[i+1],-d[i+2])).unit()
        close(expected,rebuilt,.02f)
        assertTrue(abs(texel.x)>.02f,"relief moved the normal off flat")
    }

    @Test fun flatSurfacesAndPhotolessBakesOmitTheMap() {
        assertNull(assertNotNull(bakeTextureAtlas(mesh,PhotoTexture(frame(flat),listOf(flat)))).normalPng)
        assertNull(assertNotNull(bakeTextureAtlas(mesh)).normalPng)
    }

    @Test fun unseenTexelsStayFlat() {
        // The right part of the chart (pixels x>=257) sits behind a nearer surface, so it is not observed there.
        val blocked=view{x->if(x>=257) 1f else 2f+.005f*sin(2f*PI.toFloat()*(x-252)/24f)}
        val atlas=assertNotNull(bakeTextureAtlas(mesh,PhotoTexture(frame(blocked),listOf(blocked))))
        val png=assertNotNull(atlas.normalPng)
        assertTrue(abs(decode(png,1,1).x)>.02f,"the observed corner carries relief")
        val hidden=decode(png,28,1)
        assertEquals(0f,hidden.x,.01f);assertEquals(0f,hidden.y,.01f);assertEquals(1f,hidden.z,.01f)
    }

    @Test fun glbExportsTangentsAndNormalTextureOnlyWithAMap() {
        fun json(bytes:ByteArray):String {
            val buffer=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);buffer.position(12)
            val length=buffer.int;buffer.int
            return ByteArray(length).also{buffer.get(it)}.decodeToString()
        }
        val withMap=assertNotNull(bakeTextureAtlas(mesh,PhotoTexture(frame(ripple),listOf(ripple))))
        val mapped=json(writeGlb(mesh,null,withMap))
        for(key in listOf("\"TANGENT\"","normalTexture","baseColorTexture"))
            assertTrue(mapped.contains(key),key)
        assertEquals(2,Regex("image/png").findAll(mapped).count())
        val plain=json(writeGlb(mesh,null,assertNotNull(bakeTextureAtlas(mesh))))
        assertFalse(plain.contains("TANGENT"));assertFalse(plain.contains("normalTexture"))
        assertEquals(1,Regex("image/png").findAll(plain).count())
    }

    @Test fun normalMapIsLinearAndColorMapIsSrgb() {
        val atlas=assertNotNull(bakeTextureAtlas(mesh,PhotoTexture(frame(ripple),listOf(ripple))))
        assertTrue(String(atlas.png,Charsets.ISO_8859_1).contains("sRGB"))
        assertFalse(String(assertNotNull(atlas.normalPng),Charsets.ISO_8859_1).contains("sRGB"))
    }

    @Test fun tangentsAreOrthonormalToTheirNormals() {
        val atlas=assertNotNull(bakeTextureAtlas(mesh))
        val normals=vertexNormals(mesh);val tangents=cornerTangents(mesh,atlas.uv,normals)
        for(corner in 0..2) {
            val t=tangents.tangent[corner]
            assertEquals(1f,t.dot(t),1e-5f);assertEquals(0f,t.dot(normals[corner]),1e-5f)
        }
    }

    private fun packet(model:GeneratedModel)=ByteArrayOutputStream().also{ b->DataOutputStream(b).use{ writeModelPacket(it,model) } }.toByteArray()

    @Test fun desktopPacketCarriesTheNormalMapButColabPacketsDoNot() {
        val atlas=assertNotNull(bakeTextureAtlas(mesh,PhotoTexture(frame(ripple),listOf(ripple))))
        val model=GeneratedModel(mesh,null,atlas,writeGlb(mesh,null,atlas))
        val data=packet(model)
        val back=readModelPacket(ByteArrayInputStream(data),data.size.toLong(),external=false)
        assertContentEquals(atlas.normalPng,assertNotNull(back.atlas).normalPng)
        assertContentEquals(model.glb,writeGlb(back.mesh,back.rig,back.atlas))
        val failure=assertFails { readModelPacket(ByteArrayInputStream(data),data.size.toLong(),external=true) }
        assertTrue(failure.message!!.contains("Trailing"),failure.message)
        // The Colab writer path strips the map: no trailer, a plain GLB, and the external reader accepts it.
        val colab=ByteArrayOutputStream().also{ b->DataOutputStream(b).use{ writeColabModelPacket(it,model) } }.toByteArray()
        assertTrue(colab.size<data.size-atlas.normalPng!!.size,"Colab packet still carries the relief trailer.")
        val imported=readModelPacket(ByteArrayInputStream(colab),colab.size.toLong(),external=true)
        assertNull(assertNotNull(imported.atlas).normalPng)
        val json=String(imported.glb,Charsets.ISO_8859_1)
        assertFalse(json.contains("TANGENT") || json.contains("normalTexture"))
        assertContentEquals(atlas.png,imported.atlas!!.png)
        assertContentEquals(atlas.uv,imported.atlas!!.uv)
    }

    @Test fun colabResultFromAReliefAtlasIsImportable() {
        val atlas=assertNotNull(bakeTextureAtlas(mesh,PhotoTexture(frame(ripple),listOf(ripple))))
        assertNotNull(atlas.normalPng)
        val model=GeneratedModel(mesh,null,atlas,writeGlb(mesh,null,atlas))
        assertTrue(String(model.glb,Charsets.ISO_8859_1).contains("TANGENT"),"Fixture must start with a relief GLB.")
        val dir=java.nio.file.Files.createTempDirectory("ee-relief-colab").toFile()
        try {
            fun bundle(write:(DataOutputStream,GeneratedModel)->Unit):ByteArray {
                val file=java.io.File(dir,"packet").also{ DataOutputStream(it.outputStream()).use{ out->write(out,model) } }
                return ByteArrayOutputStream().also{ writeColabResult(it,mapOf(RigMode.NONE to file)) }.toByteArray()
            }
            // The unstripped writer (the old Headless path) produced bundles the importer refuses.
            val old=bundle(::writeModelPacket)
            assertTrue(assertFails{ readColabResult(ByteArrayInputStream(old)) }.message!!.contains("Trailing"))
            val decoded=readColabResult(ByteArrayInputStream(bundle(::writeColabModelPacket))).getValue(RigMode.NONE)
            assertNull(assertNotNull(decoded.atlas).normalPng)
            assertContentEquals(withoutNormalMap(model).glb,decoded.glb)
            assertFalse(String(decoded.glb,Charsets.ISO_8859_1).let{ it.contains("TANGENT")||it.contains("normalTexture") })
        } finally { dir.deleteRecursively() }
    }

    @Test fun withoutNormalMapLeavesOtherModelsUntouched() {
        val plain=assertNotNull(bakeTextureAtlas(mesh))
        val textured=GeneratedModel(mesh,null,plain,writeGlb(mesh,null,plain))
        assertSame(textured,withoutNormalMap(textured))
        val vertexColors=GeneratedModel(mesh,null,null,writeGlb(mesh,null,null))
        assertSame(vertexColors,withoutNormalMap(vertexColors))
    }

    @Test fun packetWithoutANormalMapKeepsItsLayout() {
        val atlas=assertNotNull(bakeTextureAtlas(mesh))
        val model=GeneratedModel(mesh,null,atlas,writeGlb(mesh,null,atlas))
        val data=packet(model)
        for(external in listOf(false,true)) {
            val back=readModelPacket(ByteArrayInputStream(data),data.size.toLong(),external)
            assertNull(assertNotNull(back.atlas).normalPng)
            assertContentEquals(model.glb,back.glb)
        }
    }
}
