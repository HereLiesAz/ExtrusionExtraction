package com.hereliesaz.extrusionextraction.shared

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.*

class MeshSmoothingTest {
    /** UV sphere of radius .5 with deterministic radial noise. Each pole is one vertex (a fan of [segments] triangles), so
     * there are no coincident vertices or zero-area faces. With [hemisphere] the mesh stops at the equator, leaving that
     * ring of [segments] vertices as an open rim.
     */
    private fun noisySphere(noise:Float,rings:Int=24,segments:Int=36,hemisphere:Boolean=false,seed:Int?=null):Mesh {
        val random=seed?.let { kotlin.random.Random(it) }
        val vertices=mutableListOf(Vec3(0f,.5f,0f));val faces=mutableListOf<Int>()
        val lastRing=if(hemisphere) rings/2 else rings-1
        for(r in 1..lastRing) {
            val phi=PI*r/rings
            for(s in 0 until segments) {
                val theta=2*PI*s/segments
                // The default pattern is a smooth, repeatable lattice; [seed] switches to white noise.
                val radius=.5f+noise*(if(random!=null) random.nextFloat()*2f-1f else ((r*7919+s*104729)%1000)/500f-1f)
                vertices.add(Vec3((radius*sin(phi)*cos(theta)).toFloat(),(radius*cos(phi)).toFloat(),(radius*sin(phi)*sin(theta)).toFloat()))
            }
        }
        for(s in 0 until segments) faces.addAll(listOf(0,1+(s+1)%segments,1+s))
        for(r in 0 until lastRing-1) for(s in 0 until segments) {
            val a=1+r*segments+s;val b=1+r*segments+(s+1)%segments
            val c=1+(r+1)*segments+s;val d=1+(r+1)*segments+(s+1)%segments
            faces.addAll(listOf(a,b,c,b,d,c))
        }
        if(!hemisphere) {
            val south=vertices.size;vertices.add(Vec3(0f,-.5f,0f))
            val base=1+(lastRing-1)*segments
            for(s in 0 until segments) faces.addAll(listOf(south,base+s,base+(s+1)%segments))
        }
        return Mesh(vertices,vertices.map { Vec3(.5f,.5f,.5f) },faces.toIntArray())
    }
    private fun volume(mesh:Mesh):Float {
        var v=0f
        for(f in 0 until mesh.indices.size/3) {
            val a=mesh.vertices[mesh.indices[f*3]];val b=mesh.vertices[mesh.indices[f*3+1]];val c=mesh.vertices[mesh.indices[f*3+2]]
            v+=a.dot(b.cross(c))/6f
        }
        return abs(v)
    }
    private fun distance(a:Vec3,b:Vec3):Float { val d=a-b;return sqrt(d.dot(d)) }

    private fun edgeUses(mesh:Mesh):Map<Pair<Int,Int>,Int> {
        val uses=HashMap<Pair<Int,Int>,Int>()
        for(i in mesh.indices.indices step 3) for(j in 0..2) {
            val a=mesh.indices[i+j];val b=mesh.indices[i+(j+1)%3];val key=minOf(a,b) to maxOf(a,b)
            uses[key]=(uses[key] ?: 0)+1
        }
        return uses
    }
    @Test fun theFixtureIsAClosedSphereWithSinglePoleVerticesAndNoZeroAreaFaces() {
        val mesh=noisySphere(.02f)
        assertEquals(mesh.vertices.size,mesh.vertices.toSet().size,"coincident vertices")
        val uses=edgeUses(mesh)
        assertTrue(uses.values.all { it==2 },"open or non-manifold edge")
        assertEquals(2,mesh.vertices.size-uses.size+mesh.indices.size/3,"not a sphere (Euler characteristic)")
        for(f in 0 until mesh.indices.size/3) {
            val a=mesh.vertices[mesh.indices[f*3]]
            val n=(mesh.vertices[mesh.indices[f*3+1]]-a).cross(mesh.vertices[mesh.indices[f*3+2]]-a)
            assertNotNull(n.unitOrNull(),"zero-area face $f")
        }
        assertContentEquals(mesh.indices,repairMesh(mesh).indices,"repair would change the fixture")
        // The two poles are single vertices: the fan around each has one vertex per segment.
        assertEquals(36,mesh.indices.count { it==0 })
    }
    @Test fun theHemisphereFixtureIsOpenOnlyAtItsRim() {
        val mesh=noisySphere(.02f,hemisphere=true)
        assertEquals(mesh.vertices.size,mesh.vertices.toSet().size,"coincident vertices")
        val open=edgeUses(mesh).filter { it.value!=2 }
        assertEquals(36,open.size);assertTrue(open.values.all { it==1 })
        val rim=mesh.vertices.size-36 until mesh.vertices.size
        assertTrue(open.keys.all { it.first in rim && it.second in rim },"boundary edge away from the rim")
    }

    @Test fun zeroAmountReturnsTheSameMesh() {
        val mesh=noisySphere(.02f)
        assertSame(mesh,smoothSurface(mesh,0f))
    }
    @Test fun smoothingReducesRoughnessWithoutShrinkingTheVolume() {
        val mesh=noisySphere(.02f)
        val smoothed=smoothSurface(mesh,1f,maxDisplacement=1f)
        assertTrue(faceNormalRoughness(smoothed)<faceNormalRoughness(mesh)*.7f,
            "roughness ${faceNormalRoughness(mesh)} -> ${faceNormalRoughness(smoothed)}")
        assertEquals(volume(mesh),volume(smoothed),volume(mesh)*.05f)
    }
    @Test fun roughnessGrowsWithTheSmoothingAmount() {
        val mesh=noisySphere(.02f)
        val half=faceNormalRoughness(smoothSurface(mesh,.5f,maxDisplacement=1f))
        val full=faceNormalRoughness(smoothSurface(mesh,1f,maxDisplacement=1f))
        assertTrue(full<half && half<faceNormalRoughness(mesh),"raw ${faceNormalRoughness(mesh)}, half $half, full $full")
    }
    @Test fun sharpeningRaisesRoughness() {
        val mesh=noisySphere(.004f)
        assertTrue(faceNormalRoughness(smoothSurface(mesh,-1f,maxDisplacement=1f))>faceNormalRoughness(mesh))
    }
    @Test fun noVertexMovesFartherThanTheCap() {
        val mesh=noisySphere(.03f)
        for(amount in listOf(1f,-1f)) {
            val out=smoothSurface(mesh,amount,maxDisplacement=.004f)
            assertNotSame(mesh,out,"the result was rejected, so no vertex moved at all (amount $amount)")
            var farthest=0f;var moved=0
            for(i in mesh.vertices.indices) {
                val d=distance(mesh.vertices[i],out.vertices[i])
                assertTrue(d<=.004f*1.001f)
                farthest=maxOf(farthest,d);if(d>0f) moved++
            }
            // The noise (.03) is far above the cap (.004), so the cap must be what limits the motion.
            assertTrue(farthest>=.004f*.99f,"no vertex reached the cap: $farthest (amount $amount)")
            assertTrue(moved>mesh.vertices.size/2,"only $moved of ${mesh.vertices.size} vertices moved (amount $amount)")
        }
    }
    @Test fun topologyColorsAndVertexOrderAreUntouched() {
        val mesh=noisySphere(.02f);val out=smoothSurface(mesh,1f)
        assertNotEquals(mesh.vertices,out.vertices,"the mesh was returned unsmoothed")
        assertContentEquals(mesh.indices,out.indices)
        assertSame(mesh.colors,out.colors)
        assertEquals(mesh.vertices.size,out.vertices.size)
    }
    @Test fun openBoundariesStayPut() {
        val mesh=noisySphere(.02f,hemisphere=true)
        val out=smoothSurface(mesh,1f,maxDisplacement=1f)
        val last=mesh.vertices.size-1
        for(i in last-35..last) assertEquals(mesh.vertices[i],out.vertices[i],"rim vertex $i moved")
        assertNotEquals(mesh.vertices[40],out.vertices[40])
    }
    @Test fun protectedRegionsStayPut() {
        val mesh=noisySphere(.02f)
        val out=smoothSurface(mesh,1f,maxDisplacement=1f,protected={ it.y>.2f })
        for(i in mesh.vertices.indices) if(mesh.vertices[i].y>.2f) assertEquals(mesh.vertices[i],out.vertices[i])
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it].y<=.2f && mesh.vertices[it]!=out.vertices[it] })
    }
    // --- fold-overs: a surface can pass the repair and intersection checks and still have faces turned inside out ---
    /** Fine mesh (edge about .016, one voxel) with white radial noise of a third of an edge: sharpening folds faces. */
    private fun fineNoisySphere(noise:Float=.02f)=noisySphere(noise,rings=96,segments=144,seed=7)

    @Test fun sharpeningAFineNoisySurfaceDoesNotFoldFacesOver() {
        val mesh=fineNoisySphere()
        // Precondition, independent of the fix: the full sharpening step does fold faces on this mesh.
        val full=smoothedCandidate(mesh,-1f,.02f,{ false },{})
        assertTrue(foldedFaceCount(mesh,full)>0,"fixture no longer folds: ${foldedFaceCount(mesh,full)}")
        val out=smoothSurface(mesh,-1f)
        assertEquals(0,foldedFaceCount(mesh,out),"smoothSurface returned a mesh with folded faces")
        assertNotEquals(mesh.vertices,out.vertices,"the step was dropped instead of shortened")
        assertNotEquals(full.vertices,out.vertices,"the folding step was applied at full length")
        // The shortened step moves every vertex along the same direction as the full one, by no more than it.
        for(i in mesh.vertices.indices step 97) {
            assertTrue(distance(mesh.vertices[i],out.vertices[i])<=distance(mesh.vertices[i],full.vertices[i])*1.001f+1e-7f)
        }
    }
    @Test fun smoothingAndMildSharpeningOfTheSameSurfaceAreNotShortened() {
        val mesh=fineNoisySphere()
        // Smoothing re-orients the faces of a noisy surface's spikes, but they end up agreeing with their neighbours.
        val smooth=smoothSurface(mesh,1f)
        assertEquals(smoothedCandidate(mesh,1f,.02f,{ false },{}).vertices,smooth.vertices)
        val mild=fineNoisySphere(.005f)
        assertEquals(smoothedCandidate(mild,-1f,.02f,{ false },{}).vertices,smoothSurface(mild,-1f).vertices)
    }

    /** Octahedron: vertices +x +y -x -y +z -z; the four faces around +z (index 4) are 0..3. */
    private fun octahedron(top:Vec3):Mesh {
        val v=listOf(Vec3(1f,0f,0f),Vec3(0f,1f,0f),Vec3(-1f,0f,0f),Vec3(0f,-1f,0f),top,Vec3(0f,0f,-1f))
        val f=mutableListOf<Int>()
        for(i in 0..3) f.addAll(listOf(i,(i+1)%4,4))
        for(i in 0..3) f.addAll(listOf((i+1)%4,i,5))
        return Mesh(v,v.map { Vec3(.5f,.5f,.5f) },f.toIntArray())
    }
    @Test fun aVertexPushedThroughItsNeighboursFoldsTheFacesAroundIt() {
        val before=octahedron(Vec3(0f,0f,1f))
        assertEquals(0,foldedFaceCount(before,before))
        assertEquals(4,foldedFaceCount(before,octahedron(Vec3(0f,0f,-1f))))
        assertEquals(0,foldedFaceCount(before,octahedron(Vec3(0f,0f,.2f))),"a dent that keeps every face's orientation")
    }
    @Test fun aFoldingStepIsHalvedUntilItFoldsNothingOrGivenUp() {
        val before=octahedron(Vec3(0f,0f,1f))
        // Full step to z=-1 folds; half of it lands the apex on the equator plane, where no face has turned over.
        val half=assertNotNull(withoutFoldOvers(before,octahedron(Vec3(0f,0f,-1f))))
        assertEquals(Vec3(0f,0f,0f),half.vertices[4])
        assertContentEquals(before.indices,half.indices)
        // A clean step is returned as it is.
        val clean=octahedron(Vec3(0f,0f,.5f))
        assertSame(clean,withoutFoldOvers(before,clean))
        // A step so long that even an eighth of it folds is refused.
        assertNull(withoutFoldOvers(before,octahedron(Vec3(0f,0f,-100f))))
    }

    @Test fun aRejectedResultReturnsTheOriginalMesh() {
        val mesh=noisySphere(.02f)
        assertSame(mesh,smoothSurface(mesh,1f,valid={ false }))
    }
    @Test fun resultIsDeterministic() {
        val mesh=noisySphere(.02f)
        val first=smoothSurface(mesh,.7f)
        assertNotEquals(mesh.vertices,first.vertices,"the mesh was returned unsmoothed")
        assertEquals(first.vertices,smoothSurface(mesh,.7f).vertices)
    }
    @Test fun amountOutsideRangeIsRejected() {
        assertFailsWith<IllegalArgumentException> { smoothSurface(noisySphere(.01f),1.5f) }
        assertFailsWith<IllegalArgumentException> { smoothSurface(noisySphere(.01f),Float.NaN) }
    }
    @Test fun theRoughnessMeasureOrdersACleanSphereBelowANoisyOne() {
        assertTrue(faceNormalRoughness(noisySphere(0f))<faceNormalRoughness(noisySphere(.02f)))
    }

    // --- field blur used before meshing ---
    @Test fun fieldBlurLeavesAConstantFieldAndBorderAlone() {
        val n=8;val field=FloatArray(n*n*n){1f}
        smoothField(field,n,2)
        assertTrue(field.all { it==1f })
    }
    @Test fun fieldBlurSpreadsAStepAndKeepsTheBorderOutside() {
        val n=9;val field=FloatArray(n*n*n){1f}
        for(z in 1 until n-1) for(y in 1 until n-1) for(x in 1 until 4) field[(z*n+y)*n+x]=-1f
        smoothField(field,n,1)
        val mid=(4*n+4)*n
        assertTrue(field[mid+3]<0f && field[mid+3]>-1f,"edge voxel ${field[mid+3]}")
        assertTrue(field[mid+4]>0f && field[mid+4]<1f,"outer voxel ${field[mid+4]}")
        assertEquals(1f,field[0]);assertEquals(1f,field[n*n*n-1]);assertEquals(1f,field[(4*n+4)*n])
    }
    @Test fun blurResetsExactlyTheOuterShellOfAnInsideFilledField() {
        // Layout is index=(z*n+y)*n+x. Every face voxel must be 1 afterwards and no interior voxel may be forced to 1.
        val n=7;val field=FloatArray(n*n*n){-1f}
        smoothField(field,n,2)
        for(z in 0 until n) for(y in 0 until n) for(x in 0 until n) {
            val shell=x==0||y==0||z==0||x==n-1||y==n-1||z==n-1
            val v=field[(z*n+y)*n+x]
            if(shell) assertEquals(1f,v,"shell voxel $x,$y,$z") else assertTrue(v<1f,"interior voxel $x,$y,$z forced to $v")
        }
        assertEquals(-1f,field[(3*n+3)*n+3],1e-6f)
    }
    @Test fun zeroPassesLeaveTheFieldUntouched() {
        val n=6;val field=FloatArray(n*n*n){if(it%5==0) -1f else 1f};val copy=field.copyOf()
        smoothField(field,n,0)
        assertContentEquals(copy,field)
    }
}
