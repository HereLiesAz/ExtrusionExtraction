package com.hereliesaz.extrusionextraction.shared

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.*

class GlbHierarchyTest {
    private fun fixture(joints:Int,parent:(Int)->Int):Pair<Mesh,Rig> {
        val v=listOf(Vec3(0f,0f,0f),Vec3(1f,0f,0f),Vec3(0f,1f,0f))
        val mesh=Mesh(v,v.map { Vec3(.5f,.5f,.5f) },intArrayOf(0,1,2))
        val js=List(joints) { Joint("j$it",if(it==0) -1 else parent(it),Vec3(it*.001f,0f,0f)) }
        return mesh to Rig(js,IntArray(12){if(it%4==1) minOf(1,joints-1) else 0},FloatArray(12){if(it%4==0) 1f else 0f})
    }
    private fun json(glb:ByteArray):String {
        val b=ByteBuffer.wrap(glb).order(ByteOrder.LITTLE_ENDIAN)
        val length=b.getInt(12)
        return String(glb,20,length,Charsets.UTF_8)
    }
    /** Children listed for each joint node ("name":"jN"), as node numbers, from the exported JSON. */
    private fun exportedChildren(glb:ByteArray):Map<String,List<Int>> {
        val pattern=Regex("""\{"name":"(\w+)","translation":\[[^\]]*\](?:,"children":\[([\d, ]*)\])?\}""")
        return pattern.findAll(json(glb)).associate { m->
            m.groupValues[1] to (m.groupValues[2].takeIf { it.isNotBlank() }?.split(",")?.map { it.trim().toInt() } ?: emptyList())
        }
    }
    /** The pre-fix algorithm, kept here as the reference: scan every joint for every joint. */
    private fun scannedChildren(rig:Rig)=rig.joints.indices.associate { i->
        "j$i" to rig.joints.indices.filter { rig.joints[it].parent==i }.map { it+1 }
    }

    @Test fun branchingHierarchyListsEachJointsChildrenInJointOrder() {
        // parents of j1..j6: j0 j0 j1 j1 j2 j5
        val (mesh,rig)=fixture(7) { intArrayOf(0,0,0,1,1,2,5)[it] }
        val glb=writeGlb(mesh,rig)
        assertEquals(scannedChildren(rig),exportedChildren(glb))
        assertEquals(listOf(2,3),exportedChildren(glb).getValue("j0"))
        assertEquals(listOf(4,5),exportedChildren(glb).getValue("j1"))
        assertEquals(listOf(7),exportedChildren(glb).getValue("j5"))
        assertEquals(emptyList<Int>(),exportedChildren(glb).getValue("j6"))
    }
    @Test fun aChainAndASingleJointStillExport() {
        val (mesh,chain)=fixture(5) { it-1 }
        assertEquals(scannedChildren(chain),exportedChildren(writeGlb(mesh,chain)))
        val (m1,one)=fixture(1) { 0 }
        assertEquals(mapOf("j0" to emptyList<Int>()),exportedChildren(writeGlb(m1,one)))
    }
    @Test fun aRigWithTensOfThousandsOfJointsExportsInLinearTime() {
        // A learned rig may carry up to 65,535 joints. Scanning every joint for every joint took about 3 s at 20,000 on the
        // development machine (about 12 s at 40,000); the indexed export takes well under 0.2 s. The bound is generous.
        val (mesh,rig)=fixture(40_000) { (it-1)/2 }
        val start=System.nanoTime()
        val glb=writeGlb(mesh,rig)
        val millis=(System.nanoTime()-start)/1_000_000
        assertTrue(millis<3_000,"writeGlb took $millis ms for ${rig.joints.size} joints")
        val kids=exportedChildren(glb)
        assertEquals(listOf(2,3),kids.getValue("j0"))
        assertEquals(emptyList<Int>(),kids.getValue("j39999"))
    }
}
