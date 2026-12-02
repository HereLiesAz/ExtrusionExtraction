package com.hereliesaz.extrusionextraction.shared

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.*

/** Independent tetrahedral fixtures with known boundaries and topology. */
class MeshRepairTest {
    private val vertices=listOf(Vec3(0f,0f,0f),Vec3(.04f,0f,0f),Vec3(0f,.04f,0f),Vec3(0f,0f,1f))
    private val closed=intArrayOf(0,2,1,0,1,3,1,2,3,2,0,3)
    private fun mesh(v:List<Vec3>,i:IntArray)=Mesh(v,List(v.size){Vec3(1f,0f,0f)},i)

    @Test fun preservesClosedMesh() {
        val result=repairMesh(mesh(vertices,closed))
        assertEquals(vertices,result.vertices)
        assertContentEquals(closed,result.indices)
    }
    @Test fun fillsSmallPlanarHole() {
        val result=repairMesh(mesh(vertices,closed.copyOfRange(3,12)))
        assertEquals(5,result.vertices.size)
        assertEquals(18,result.indices.size)
        assertEquals(0f,result.vertices.last().z)
        assertEquals(Vec3(1f,0f,0f),result.colors.last())
        assertEquals(.013333333f,result.vertices.last().x,.000001f)
        assertEquals(.013333333f,result.vertices.last().y,.000001f)
        assertContentEquals(intArrayOf(0,1,3,1,2,3,2,0,3,1,0,4,2,1,4,0,2,4),result.indices)
    }
    @Test fun removesDuplicatesAndDegenerates() {
        assertContentEquals(closed,repairMesh(mesh(vertices,closed+intArrayOf(1,2,0,0,0,1))).indices)
    }
    @Test fun reconcilesWinding() {
        assertContentEquals(closed,repairMesh(mesh(vertices,intArrayOf(0,2,1,0,3,1,1,2,3,2,0,3))).indices)
    }
    @Test fun rejectsLargeHole() {
        val failure=assertFailsWith<IllegalArgumentException>{repairMesh(mesh(vertices,closed.copyOfRange(0,9)))}
        assertEquals("Hole exceeds safe repair size.",failure.message)
    }
    @Test fun rejectsNonManifoldEdge() {
        val failure=assertFailsWith<IllegalArgumentException>{repairMesh(mesh(vertices+Vec3(1f,1f,1f),closed+intArrayOf(0,1,4)))}
        assertEquals("Non-manifold edge; reconstruction requires better references.",failure.message)
    }
    @Test fun rejectsPinchedVertex() {
        val pinched=vertices+listOf(Vec3(-1f,0f,0f),Vec3(0f,-1f,0f),Vec3(0f,0f,-1f))
        val failure=assertFailsWith<IllegalArgumentException>{
            repairMesh(mesh(pinched,closed+intArrayOf(0,5,4,0,4,6,4,5,6,5,0,6)))
        }
        assertEquals("Disconnected vertex fan; non-manifold surface.",failure.message)
    }

    // --- hole-cap guards: each fixture is a disk (a fan over a boundary loop) whose loop is the only defect ---
    private fun polygon(n:Int,radius:Float=1f,step:Int=1,z:(Int)->Float={0f}):List<Vec3> =
        List(n) { val a=2*PI*step*it/n;Vec3((radius*cos(a)).toFloat(),(radius*sin(a)).toFloat(),z(it)) }
    /** A fan over [loop] from an apex above its middle: open disk whose boundary is exactly [loop], in order. */
    private fun disk(loop:List<Vec3>,far:Boolean=true):Mesh {
        val n=loop.size
        val v=loop+Vec3(0f,0f,.5f)
        val f=(0 until n).flatMap { listOf(it,(it+1)%n,n) }
        if(!far) return mesh(v,f.toIntArray())
        // A distant closed tetrahedron enlarges the bounding box so the loop is small against it (the size guard is
        // 12% of the diagonal); repair keeps disconnected shells.
        val shift=Vec3(100f,0f,0f)
        return mesh(v+vertices.map { it+shift },(f+closed.map { it+n+1 }).toIntArray())
    }
    private fun rejection(m:Mesh):String? = assertFailsWith<IllegalArgumentException> { repairMesh(m) }.message

    @Test fun capsAConvexPlanarLoopOfThirtyTwoEdgesAndNotThirtyThree() {
        val capped=repairMesh(disk(polygon(32)))
        assertEquals(32+1+1+4,capped.vertices.size,"disk loop, apex, cap centre and the tetrahedron")
        assertEquals("Hole exceeds safe repair edge limit.",rejection(disk(polygon(33))))
    }
    @Test fun rejectsAHoleLargerThanTwelvePercentOfTheDiagonal() {
        assertEquals("Hole exceeds safe repair size.",rejection(disk(polygon(6),far=false)))
        assertEquals(6+1+1,repairMesh(disk(polygon(6))).vertices.size-4,"the same loop is capped once the model is large")
    }
    @Test fun rejectsANonPlanarHole() {
        // Alternate vertices .1 above and below the plane: 5% of the 2-wide loop, above the 3% limit.
        val zigzag=polygon(6) { if(it%2==0) .1f else -.1f }
        assertEquals("Non-planar hole.",rejection(disk(zigzag)))
        val slight=polygon(6) { if(it%2==0) .02f else -.02f }
        repairMesh(disk(slight))
    }
    @Test fun rejectsANonConvexHole() {
        val ell=listOf(Vec3(0f,0f,0f),Vec3(2f,0f,0f),Vec3(2f,1f,0f),Vec3(1f,1f,0f),Vec3(1f,2f,0f),Vec3(0f,2f,0f))
        assertEquals("Non-convex or degenerate hole.",rejection(disk(ell)))
    }
    @Test fun rejectsASelfCrossingHole() {
        // A pentagram: every consecutive pair turns the same way, but each edge has vertices on both sides.
        assertEquals("Non-convex or self-crossing hole.",rejection(disk(polygon(5,step=2))))
        repairMesh(disk(polygon(5)))
    }
    @Test fun rejectsADegenerateHole() {
        // A bow-tie: its two lobes have opposite orientation, so the loop encloses no net area.
        val bowtie=listOf(Vec3(-1f,-1f,0f),Vec3(1f,1f,0f),Vec3(1f,-1f,0f),Vec3(-1f,1f,0f))
        assertEquals("Degenerate hole.",rejection(disk(bowtie)))
    }
    @Test fun rejectsANonOrientableSurface() {
        // Five-vertex Moebius band: triangles (i,i+1,i+2) mod 5.
        val v=List(5) { val a=2*PI*it/5;Vec3(cos(a).toFloat(),sin(a).toFloat(),if(it%2==0) .1f else 0f) }
        val faces=(0 until 5).flatMap { listOf(it,(it+1)%5,(it+2)%5) }.toIntArray()
        assertEquals("Non-orientable surface.",rejection(mesh(v,faces)))
    }
    @Test fun rejectsAmbiguousHoleBoundaries() {
        // Two triangles touching at vertex 0: two boundary edges leave it, so the loops cannot be told apart.
        val v=listOf(Vec3(0f,0f,0f),Vec3(1f,0f,0f),Vec3(0f,1f,0f),Vec3(-1f,0f,0f),Vec3(0f,-1f,0f))
        assertEquals("Ambiguous hole boundary.",rejection(mesh(v,intArrayOf(0,1,2,0,3,4))))
    }
    @Test fun rejectsAMeshWithNoUsableFaces() {
        assertEquals("Mesh contains no valid faces.",rejection(mesh(vertices,intArrayOf(0,0,1,1,2,2))))
    }
}
