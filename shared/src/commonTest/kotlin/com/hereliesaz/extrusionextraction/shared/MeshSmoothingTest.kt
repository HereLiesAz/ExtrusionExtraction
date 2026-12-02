package com.hereliesaz.extrusionextraction.shared

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.*

class MeshSmoothingTest {
    /** UV sphere of radius .5 with deterministic radial noise; the poles are single vertices. */
    private fun noisySphere(noise:Float,rings:Int=24,segments:Int=36,hemisphere:Boolean=false):Mesh {
        val vertices=mutableListOf<Vec3>();val faces=mutableListOf<Int>()
        val last=if(hemisphere) rings/2 else rings
        for(r in 0..last) {
            val phi=PI*r/rings
            for(s in 0 until segments) {
                val theta=2*PI*s/segments
                val jitter=if(r==0 || r==rings) 0f else noise*(((r*7919+s*104729)%1000)/500f-1f)
                val radius=.5f+jitter
                vertices.add(Vec3((radius*sin(phi)*cos(theta)).toFloat(),(radius*cos(phi)).toFloat(),(radius*sin(phi)*sin(theta)).toFloat()))
            }
        }
        for(r in 0 until last) for(s in 0 until segments) {
            val a=r*segments+s;val b=r*segments+(s+1)%segments
            val c=(r+1)*segments+s;val d=(r+1)*segments+(s+1)%segments
            faces.addAll(listOf(a,c,b,b,c,d))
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
            for(i in mesh.vertices.indices) assertTrue(distance(mesh.vertices[i],out.vertices[i])<=.004f*1.001f)
        }
    }
    @Test fun topologyColorsAndVertexOrderAreUntouched() {
        val mesh=noisySphere(.02f);val out=smoothSurface(mesh,1f)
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
    @Test fun aRejectedResultReturnsTheOriginalMesh() {
        val mesh=noisySphere(.02f)
        assertSame(mesh,smoothSurface(mesh,1f,valid={ false }))
    }
    @Test fun resultIsDeterministic() {
        val mesh=noisySphere(.02f)
        assertEquals(smoothSurface(mesh,.7f).vertices,smoothSurface(mesh,.7f).vertices)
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
