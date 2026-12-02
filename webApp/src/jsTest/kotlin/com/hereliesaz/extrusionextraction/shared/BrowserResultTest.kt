package com.hereliesaz.extrusionextraction.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertContentEquals

class BrowserResultTest {
    @Test fun boundedReaderRejectsTruncationAndKeepsSlicesIndependent() {
        val input=ArrayPacketReader(byteArrayOf(0,0,0,7,0,0,0,9))
        val slice=input.slice(4)
        assertEquals(7,slice.readInt())
        assertFails{slice.readInt()}
        assertEquals(9,input.readInt())
        assertEquals(0L,input.remaining)
    }
    @Test fun malformedEnvelopeDoesNotReachModelDecoder() {
        val bytes=byteArrayOf(69,69,82,49,0,0,0,1,0,0,0,0,127,0,0,0,0,0,0,0)
        assertFails {readColabResultBytes(bytes){error("Decoder must not run")}}
    }
    @Test fun modifiedUtfAsciiJointNameDecodes() {
        val input=ArrayPacketReader(byteArrayOf(0,4,114,111,111,116))
        assertEquals("root",input.readUTF())
        assertEquals(0L,input.remaining)
    }

    /** Independently constructed minimal GLB fixture: one RGB triangle with explicit normals. */
    @Test fun embeddedTriangleMatchesPacketAndAlteredPositionDoesNot() {
        val bytes=triangleGlbBytes()
        val mesh=triangleMesh()
        validateBrowserGlb(GeneratedModel(mesh,null,null,bytes))
        val start=bytes.size-120
        val changed=bytes.copyOf()
        changed[start+3]=63
        assertFails {validateBrowserGlb(GeneratedModel(mesh,null,null,changed))}
    }

    @Test fun triangleEnvelopeRoundTripsThroughTheBrowserReader() {
        val models=readColabResultBytes(triangleResultBytes(),::validateBrowserGlb)
        assertEquals(setOf(RigMode.NONE),models.keys)
        assertEquals(3,models.getValue(RigMode.NONE).mesh.vertices.size)
    }
}
