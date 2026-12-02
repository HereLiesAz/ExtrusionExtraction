package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

/** Every validation branch of the external (untrusted) model packet reader, with the message it must give. */
class ModelPacketReaderTest {
    private class J(val name:ByteArray,val parent:Int,val position:Vec3,val declaredLength:Int?=null) {
        constructor(name:String,parent:Int,position:Vec3=Vec3(0f,0f,0f)):this(name.encodeToByteArray(),parent,position)
    }

    private fun png(size:Int=4,length:Int=13,type:Int=0x49484452,width:Int=size,height:Int=size,depth:Int=8,
                    color:Int=2,compression:Int=0,filter:Int=0,interlace:Int=0):ByteArray {
        val out=Bytes()
        out.raw(byteArrayOf(137.toByte(),80,78,71,13,10,26,10));out.int(length);out.int(type);out.int(width);out.int(height)
        out.u8(depth);out.u8(color);out.u8(compression);out.u8(filter);out.u8(interlace);out.int(0)
        return out.toByteArray()
    }

    private class Bytes {
        private val data=ArrayList<Byte>()
        fun u8(v:Int) { data.add(v.toByte()) }
        fun int(v:Int) { for(shift in intArrayOf(24,16,8,0)) u8(v ushr shift) }
        fun float(v:Float) = int(v.toBits())
        fun raw(b:ByteArray) { b.forEach { data.add(it) } }
        fun vec(v:Vec3) { float(v.x);float(v.y);float(v.z) }
        fun toByteArray()=data.toByteArray()
    }

    /** A valid external packet (triangle, two-joint rig, 4x4 atlas); every field can be broken independently. */
    private class Packet {
        var declaredVertices:Int?=null
        var positions=listOf(Vec3(0f,0f,0f),Vec3(1f,0f,0f),Vec3(0f,1f,0f))
        var colors=List(3){Vec3(.5f,.5f,.5f)}
        var indices=intArrayOf(0,1,2)
        var declaredIndices:Int?=null
        var rigFlag=1
        var declaredJoints:Int?=null
        var joints=listOf(J("root",-1),J("child",0,Vec3(0f,1f,0f)))
        var rigIds=IntArray(12){if(it%4==1) 1 else 0}
        var rigWeights=FloatArray(12){if(it%4==0) 1f else 0f}
        var atlasFlag=1
        var atlasSize=4
        var uv:FloatArray?=null
        var png:ByteArray?=null
        var glb=byteArrayOf(1,2,3)
        var trailing=ByteArray(0)

        fun encode(png:(Int)->ByteArray):ByteArray {
            val o=Bytes()
            o.int(declaredVertices ?: positions.size)
            positions.forEach(o::vec);colors.forEach(o::vec)
            o.int(declaredIndices ?: indices.size);indices.forEach(o::int)
            o.u8(rigFlag)
            if(rigFlag==1) {
                o.int(declaredJoints ?: joints.size)
                for(j in joints) {
                    o.u8((j.declaredLength ?: j.name.size) ushr 8);o.u8(j.declaredLength ?: j.name.size)
                    o.raw(j.name);o.int(j.parent);o.vec(j.position)
                }
                o.int(rigIds.size);rigIds.forEach(o::int)
                o.int(rigWeights.size);rigWeights.forEach(o::float)
            }
            o.u8(atlasFlag)
            if(atlasFlag==1) {
                o.int(atlasSize)
                val coordinates=uv ?: FloatArray(indices.size*2){.5f}
                o.int(coordinates.size);coordinates.forEach(o::float)
                val image=this.png ?: png(atlasSize)
                o.int(image.size);o.raw(image)
            }
            o.int(glb.size);o.raw(glb)
            o.raw(trailing)
            return o.toByteArray()
        }
    }

    private fun decode(p:Packet,external:Boolean=true,verify:(GeneratedModel)->Unit={}):GeneratedModel =
        readModelPacketPayload(ArrayPacketReader(p.encode(::png)),external,verify)
    private fun message(external:Boolean=true,build:Packet.()->Unit):String? =
        assertFailsWith<IllegalArgumentException> { decode(Packet().apply(build),external) }.message

    private val length="Invalid model packet length."

    @Test fun aValidPacketDecodesAndTheGlbIsVerifiedAfterEveryCheck() {
        var verified:GeneratedModel?=null
        val model=decode(Packet()) { verified=it }
        assertSame(model,verified)
        assertEquals(3,model.mesh.vertices.size);assertEquals(2,model.rig!!.joints.size);assertEquals(4,model.atlas!!.size)
        assertContentEquals(byteArrayOf(1,2,3),model.glb)
    }
    @Test fun aFailedGlbVerificationRejectsThePacket() {
        val e=assertFailsWith<IllegalStateException> { decode(Packet()) { error("GLB differs") } }
        assertEquals("GLB differs",e.message)
    }
    @Test fun verificationIsNotReachedWhenAnEarlierCheckFails() {
        var called=false
        assertFailsWith<IllegalArgumentException> { decode(Packet().apply { colors=List(3){Vec3(2f,0f,0f)} }) { called=true } }
        assertFalse(called)
    }

    // --- allocation bounds ---
    @Test fun vertexCountMustBeNonNegativeBoundedAndBackedByBytes() {
        assertEquals(length,message { declaredVertices=-1 })
        assertEquals(length,message { declaredVertices=1_000_001 })
        assertEquals(length,message { declaredVertices=100_000 })     // claims more than the packet holds
    }
    @Test fun indexCountMustBeBoundedAndBackedByBytes() {
        assertEquals(length,message { declaredIndices=6_000_001 })
        assertEquals(length,message { declaredIndices=-5 })
        assertEquals(length,message { declaredIndices=100_000 })
    }
    @Test fun jointCountMustBeBoundedAndBackedByBytes() {
        assertEquals(length,message { declaredJoints=1025 })
        assertEquals(length,message { declaredJoints=-1 })
        assertEquals(length,message { declaredJoints=1000 })
    }
    @Test fun skinArraysMustHoldExactlyFourEntriesPerVertex() {
        assertEquals(length,message { rigIds=IntArray(8) })
        assertEquals(length,message { rigWeights=FloatArray(16) })
    }
    @Test fun atlasCoordinatesMustHoldExactlyTwoPerIndex() {
        assertEquals(length,message { uv=FloatArray(5) })
        assertEquals(length,message { uv=FloatArray(8) })
    }

    // --- flags ---
    @Test fun flagsAreZeroOrOne() {
        assertEquals("Invalid model packet flag.",message { rigFlag=2 })
        assertEquals("Invalid model packet flag.",message { atlasFlag=2 })
        assertEquals("Invalid model packet flag.",message { atlasFlag=255 })
        assertNull(decode(Packet().apply { rigFlag=0;atlasFlag=0 }).rig)
    }

    // --- joint names (ArrayPacketReader.readUTF) ---
    @Test fun jointNameLengthIsOneToOneHundredTwentyEightAndWithinThePacket() {
        val bad="Invalid joint name length."
        assertEquals(bad,message { joints=listOf(J("".encodeToByteArray(),-1,Vec3(0f,0f,0f)),J("child",0)) })
        assertEquals(bad,message { joints=listOf(J("a".repeat(129),-1),J("child",0)) })
        assertEquals(bad,message { joints=listOf(J("root".encodeToByteArray(),-1,Vec3(0f,0f,0f),declaredLength=2000),J("child",0)) })
        assertEquals(128,decode(Packet().apply { joints=listOf(J("a".repeat(128),-1),J("child",0)) }).rig!!.joints[0].name.length)
    }
    @Test fun jointNameBytesAreAsciiWithoutNul() {
        val bad="Invalid joint name encoding."
        assertEquals(bad,message { joints=listOf(J(byteArrayOf(65,0,66),-1,Vec3(0f,0f,0f)),J("child",0)) })
        assertEquals(bad,message { joints=listOf(J(byteArrayOf(65,200.toByte()),-1,Vec3(0f,0f,0f)),J("child",0)) })
    }

    // --- rig contents ---
    @Test fun aRigNeedsJoints() {
        assertEquals("Rig has no joints.",message { joints=emptyList() })
    }
    @Test fun jointNamesAreUnique() {
        assertEquals("Duplicate joint names.",message { joints=listOf(J("same",-1),J("same",0)) })
    }
    @Test fun jointNamesUseOnlyLettersDigitsAndUnderscores() {
        for(name in listOf("bad name","a-b","x.y","tab\t")) assertEquals("Invalid joint hierarchy.",message { joints=listOf(J("root",-1),J(name,0)) },name)
        assertEquals("Joint_9",decode(Packet().apply { joints=listOf(J("Joint_9",-1),J("child",0)) }).rig!!.joints[0].name)
    }
    @Test fun theFirstJointIsTheRootAndParentsPrecedeChildren() {
        val bad="Invalid joint hierarchy."
        assertEquals(bad,message { joints=listOf(J("root",0),J("child",0)) })               // root with a parent
        assertEquals(bad,message { joints=listOf(J("root",-1),J("child",-1)) })             // second root
        assertEquals(bad,message { joints=listOf(J("root",-1),J("child",1)) })              // its own parent
        assertEquals(bad,message { joints=listOf(J("root",-1),J("a",2),J("b",0)).also { rigIds=IntArray(12) } }) // parent after child
    }
    @Test fun jointPositionsAreFinite() {
        for(bad in listOf(Float.NaN,Float.POSITIVE_INFINITY))
            assertEquals("Invalid joint hierarchy.",message { joints=listOf(J("root",-1),J("child",0,Vec3(bad,0f,0f))) })
    }
    @Test fun skinInfluencesNameExistingJoints() {
        assertEquals("Invalid joint influence.",message { rigIds=IntArray(12){if(it==0) 2 else 0} })
        assertEquals("Invalid joint influence.",message { rigIds=IntArray(12){if(it==5) -1 else 0} })
    }
    @Test fun skinWeightsAreFiniteInUnitRangeAndNormalised() {
        for(bad in listOf(Float.NaN,-.1f,1.5f,Float.POSITIVE_INFINITY))
            assertEquals("Invalid skin weight.",message { rigWeights=FloatArray(12){if(it==0) bad else if(it%4==0) 1f else 0f} },"$bad")
        assertEquals("Unnormalized skin weights.",message { rigWeights=FloatArray(12){if(it%4==0) .9f else 0f} })
        assertEquals("Unnormalized skin weights.",message { rigWeights=FloatArray(12){if(it%4==0) 1f else if(it==1) .1f else 0f} })
        decode(Packet().apply { rigWeights=FloatArray(12){if(it%4==0) .999f else 0f} })    // within the .002 tolerance
    }

    // --- mesh ---
    @Test fun vertexColoursAreInUnitRange() {
        for(bad in listOf(Vec3(1.5f,0f,0f),Vec3(0f,-.1f,0f),Vec3(0f,0f,2f)))
            assertEquals("Invalid vertex colors.",message { colors=listOf(bad,bad,bad) },"$bad")
    }
    @Test fun externalCoordinatesAreBoundedSoCrossProductsCannotOverflow() {
        // 3e38 is finite, so Mesh accepts it, but its square is infinite: normals and the GLB would be NaN.
        assertEquals("Vertex coordinate out of range.",message { positions=listOf(Vec3(3e38f,0f,0f),Vec3(1f,0f,0f),Vec3(0f,1f,0f)) })
        assertEquals("Vertex coordinate out of range.",message { positions=listOf(Vec3(0f,0f,0f),Vec3(0f,-2_000_000f,0f),Vec3(0f,1f,0f)) })
        assertEquals("Vertex coordinate out of range.",message { positions=listOf(Vec3(0f,0f,0f),Vec3(1f,0f,0f),Vec3(0f,0f,1_000_001f)) })
        val edge=decode(Packet().apply { positions=listOf(Vec3(-1e6f,0f,0f),Vec3(1e6f,0f,0f),Vec3(0f,1e6f,1e6f)) })
        assertEquals(1e6f,edge.mesh.vertices[1].x)
        val unit=edge.mesh.vertices[2]-edge.mesh.vertices[0]
        assertTrue(unit.cross(edge.mesh.vertices[1]-edge.mesh.vertices[0]).finite())
    }
    @Test fun trustedLocalPacketsKeepTheirUnboundedRange() {
        decode(Packet().apply { positions=listOf(Vec3(3e38f,0f,0f),Vec3(1f,0f,0f),Vec3(0f,1f,0f)) },external=false)
    }

    // --- atlas ---
    @Test fun atlasSizeIsAPowerOfTwoUpTo4096() {
        val bad="Invalid texture atlas dimensions."
        for(size in listOf(0,-4,3,6,4097,8192,1 shl 30)) assertEquals(bad,message { atlasSize=size },"$size")
        for(size in listOf(1,2,64,4096)) assertEquals(size,decode(Packet().apply { atlasSize=size }).atlas!!.size)
    }
    @Test fun atlasCoordinatesAreInUnitRange() {
        for(bad in listOf(1.1f,-.1f,Float.NaN,Float.POSITIVE_INFINITY))
            assertEquals("Invalid atlas UVs.",message { uv=FloatArray(6){if(it==3) bad else .5f} },"$bad")
        decode(Packet().apply { uv=floatArrayOf(0f,1f,0f,1f,0f,1f) })
    }
    @Test fun theTexturePngMustCarryAnEightBitRgbHeaderOfTheAtlasSize() {
        val shortPng=ByteArray(32){0}
        assertEquals("Invalid texture PNG.",message { png=shortPng })
        assertEquals("Invalid texture PNG.",message { png=png().also { it[1]=0 } })
        val header="Invalid texture PNG header."
        val cases=mapOf("chunk length" to png(length=12),"chunk type" to png(type=0x49454e44),"width" to png(width=8),
            "height" to png(height=2),"bit depth" to png(depth=16),"colour type" to png(color=6),
            "compression" to png(compression=1),"filter" to png(filter=1),"interlace" to png(interlace=1))
        for((what,bytes) in cases) assertEquals(header,message { png=bytes },what)
    }

    // --- framing ---
    @Test fun nothingMayFollowThePayload() {
        assertEquals("Trailing model packet data.",message { trailing=byteArrayOf(0) })
    }
    @Test fun truncatedPacketsFailWithoutReadingPastTheEnd() {
        val whole=Packet().encode(::png)
        for(cut in listOf(0,3,10,50,whole.size-1)) {
            val e=assertFailsWith<IllegalArgumentException>("cut at $cut") {
                readModelPacketPayload(ArrayPacketReader(whole.copyOfRange(0,cut)),true) {}
            }
            assertTrue(e.message!!.isNotEmpty())
        }
    }

    // --- ArrayPacketReader itself ---
    @Test fun arrayReaderBoundsEveryRead() {
        val r=ArrayPacketReader(byteArrayOf(1,2,3,4,5))
        assertEquals(0x01020304,r.readInt());assertEquals(1L,r.remaining)
        assertEquals("Truncated model packet.",assertFailsWith<IllegalArgumentException> { r.readInt() }.message)
        assertEquals("Truncated model packet.",assertFailsWith<IllegalArgumentException> { ArrayPacketReader(ByteArray(2)).readFully(ByteArray(3)) }.message)
        assertEquals("Truncated result packet.",assertFailsWith<IllegalArgumentException> { ArrayPacketReader(ByteArray(2)).slice(3) }.message)
        assertEquals(2L,ArrayPacketReader(ByteArray(5),1,2).remaining)
        assertFailsWith<IllegalArgumentException> { ArrayPacketReader(ByteArray(5),4,3) }
    }
}
