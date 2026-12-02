package com.hereliesaz.extrusionextraction.shared

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.*

class ModelReshapeTest {
    /** Closed, manifold UV sphere with radial noise, as an exportable model. */
    private fun model():GeneratedModel {
        val rings=16;val segments=24
        val vertices=mutableListOf<Vec3>();val faces=mutableListOf<Int>()
        vertices.add(Vec3(0f,.5f,0f))
        for(r in 1 until rings) {
            val phi=PI*r/rings
            for(s in 0 until segments) {
                val theta=2*PI*s/segments
                val radius=.5f+.01f*(((r*7919+s*104729)%1000)/500f-1f)
                vertices.add(Vec3((radius*sin(phi)*cos(theta)).toFloat(),(radius*cos(phi)).toFloat(),(radius*sin(phi)*sin(theta)).toFloat()))
            }
        }
        vertices.add(Vec3(0f,-.5f,0f))
        val south=vertices.lastIndex
        for(s in 0 until segments) faces.addAll(listOf(0,1+(s+1)%segments,1+s))
        for(r in 0 until rings-2) for(s in 0 until segments) {
            val a=1+r*segments+s;val b=1+r*segments+(s+1)%segments;val c=1+(r+1)*segments+s;val d=1+(r+1)*segments+(s+1)%segments
            faces.addAll(listOf(a,b,c,b,d,c))
        }
        for(s in 0 until segments) faces.addAll(listOf(south,1+(rings-2)*segments+s,1+(rings-2)*segments+(s+1)%segments))
        val mesh=Mesh(vertices,vertices.map { Vec3(.5f,.5f,.5f) },faces.toIntArray())
        return GeneratedModel(mesh,null,null,writeGlb(mesh,null,null))
    }

    @Test fun zeroAmountReturnsTheSameModel() {
        val model=model()
        assertSame(model,reshapeModel(model,0f))
    }
    @Test fun smoothingExportsAValidGlbOfTheSameModelWithSmootherGeometry() {
        val model=model();assertTrue(isCleanSurface(model.mesh),"fixture must be a clean surface")
        val out=reshapeModel(model,1f)
        assertNotSame(model,out)
        assertEquals(model.mesh.vertices.size,out.mesh.vertices.size)
        assertContentEquals(model.mesh.indices,out.mesh.indices)
        assertTrue(faceNormalRoughness(out.mesh)<faceNormalRoughness(model.mesh))
        assertEquals("glTF",out.glb.copyOfRange(0,4).decodeToString())
        assertFalse(out.glb.contentEquals(model.glb))
    }
    @Test fun sharpeningProducesAValidModel() {
        val out=reshapeModel(model(),-1f)
        assertEquals("glTF",out.glb.copyOfRange(0,4).decodeToString())
    }
    @Test fun repeatedReshapingStartsFromTheOriginalSoItIsReversible() {
        val model=model()
        reshapeModel(model,1f)
        assertSame(model,reshapeModel(model,0f))
        assertEquals(reshapeModel(model,.5f).mesh.vertices,reshapeModel(model,.5f).mesh.vertices)
    }
    @Test fun isCleanSurfaceRejectsADegenerateMesh() {
        val flat=Mesh(listOf(Vec3(0f,0f,0f),Vec3(1f,0f,0f),Vec3(2f,0f,0f)),List(3){Vec3(0f,0f,0f)},intArrayOf(0,1,2))
        assertFalse(isCleanSurface(flat))
    }
}
