package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

/** Degenerate vectors must be reported by the callers whose result depends on the direction, not replaced by +Y. */
class UnitVectorTest {
    @Test fun unitOrNullNormalisesOrReportsADegenerateVector() {
        assertEquals(Vec3(.6f,0f,.8f),Vec3(3f,0f,4f).unitOrNull())
        assertNull(Vec3(0f,0f,0f).unitOrNull())
        assertNull(Vec3(1e-12f,0f,0f).unitOrNull())
        assertNull(Vec3(Float.NaN,1f,0f).unitOrNull())
        assertNull(Vec3(Float.POSITIVE_INFINITY,0f,0f).unitOrNull())
    }

    @Test fun unitSubstitutesPlusYOnlyForADegenerateVector() {
        assertEquals(Vec3(0f,1f,0f),Vec3(0f,0f,0f).unit())
        assertEquals(Vec3(1f,0f,0f),Vec3(5f,0f,0f).unit())
    }

    @Test fun roughnessIgnoresZeroAreaFaces() {
        // Two coplanar triangles in the XY plane (normal +Z) plus a collinear, zero-area face on their shared edge.
        // The old fallback gave the zero-area face the normal +Y, which is 90 degrees from the real faces.
        val v=listOf(Vec3(0f,0f,0f),Vec3(1f,0f,0f),Vec3(0f,1f,0f),Vec3(1f,1f,0f),Vec3(2f,0f,0f))
        val mesh=Mesh(v,v.map { Vec3(.5f,.5f,.5f) },intArrayOf(0,1,2,1,3,2,0,1,4))
        assertEquals(0f,faceNormalRoughness(mesh),1e-4f)
    }

    private val k=floatArrayOf(100f,0f,252f,0f,100f,252f,0f,0f,1f)
    private val image=ViewImage("v",IntArray(IMAGE_SIZE*IMAGE_SIZE){-1})
    private fun camera(extrinsic:FloatArray)=CameraView(image,FloatArray(IMAGE_SIZE*IMAGE_SIZE){1f},
        FloatArray(IMAGE_SIZE*IMAGE_SIZE){1f},k,extrinsic)

    @Test fun viewPoseRejectsAnExtrinsicWithAZeroRotationRow() {
        val noForward=floatArrayOf(1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,0f,0f)
        val noDown=floatArrayOf(1f,0f,0f,0f, 0f,0f,0f,0f, 0f,0f,1f,0f)
        for(e in listOf(noForward,noDown)) {
            val failure=assertFailsWith<IllegalArgumentException> { viewPose(camera(e)) }
            assertEquals("Degenerate camera extrinsic: zero rotation row.",failure.message)
        }
    }

    @Test fun viewPoseStillReadsAWellFormedExtrinsic() {
        val pose=viewPose(camera(floatArrayOf(1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f)))
        assertEquals(Vec3(0f,0f,1f),pose.forward);assertEquals(Vec3(0f,1f,0f),pose.down)
    }

    @Test fun azimuthsRejectCamerasWhoseUpDirectionsCancel() {
        // One upright and one upside-down camera: their mean up is the zero vector, so there is no rotation axis.
        val poses=listOf(ViewPose(Vec3(4f,0f,0f),Vec3(-1f,0f,0f),Vec3(0f,1f,0f)),
            ViewPose(Vec3(0f,0f,4f),Vec3(0f,0f,-1f),Vec3(0f,-1f,0f)))
        val failure=assertFailsWith<IllegalArgumentException> { viewAzimuths(poses) }
        assertEquals("Camera up directions cancel out; no rotation axis.",failure.message)
    }

    @Test fun azimuthsSurviveTheFirstCameraSittingOnTheUpAxisThroughTheSubject() {
        // Reference direction collapses to zero (camera above the subject, looking straight down): the in-plane
        // basis must still be orthonormal rather than built from a zero vector.
        val poses=listOf(ViewPose(Vec3(0f,5f,0f),Vec3(0f,-1f,0f),Vec3(0f,0f,1f)),
            ViewPose(Vec3(4f,0f,0f),Vec3(-1f,0f,0f),Vec3(0f,1f,0f)),
            ViewPose(Vec3(0f,0f,4f),Vec3(0f,0f,-1f),Vec3(0f,1f,0f)))
        val azimuths=viewAzimuths(poses)
        assertEquals(3,azimuths.size);assertTrue(azimuths.all { it.isFinite() && it>=0.0 })
    }
}
