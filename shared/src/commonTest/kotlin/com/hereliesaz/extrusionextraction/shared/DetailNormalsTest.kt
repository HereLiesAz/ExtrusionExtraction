package com.hereliesaz.extrusionextraction.shared

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.*

class DetailNormalsTest {
    private val n=IMAGE_SIZE
    private val k=floatArrayOf(100f,0f,252f,0f,100f,252f,0f,0f,1f)
    private val e=floatArrayOf(1f,0f,0f,0f,0f,1f,0f,0f,0f,0f,1f,0f)
    private fun view(depth:(Int,Int)->Float)=masked(depth){_,_->true}
    private fun masked(depth:(Int,Int)->Float,alpha:(Int,Int)->Boolean):CameraView {
        val argb=IntArray(n*n){ if(alpha(it%n,it/n)) 0xff808080.toInt() else 0x00000000 }
        return CameraView(ViewImage("t",argb),FloatArray(n*n){depth(it%n,it/n)},FloatArray(n*n){1f},k,e)
    }
    @Test fun blurKeepsConstantsAndMass() {
        val flat=gaussianBlur(FloatArray(n*n){2f},3f)
        assertTrue(flat.all{abs(it-2f)<1e-4f})
        val spike=FloatArray(n*n).also{it[250*n+250]=1f}
        assertEquals(1f,gaussianBlur(spike,3f).sum(),1e-3f)
    }
    @Test fun flatAndRampedPlanesCarryNoDetail() {
        for(depth in listOf<(Int,Int)->Float>({_,_->2f},{x,_->2f+.002f*x})) {
            val d=detailNormalDelta(view(depth))
            val i=(250*n+250)*3
            assertTrue(abs(d[i])<2e-3f && abs(d[i+1])<2e-3f && abs(d[i+2])<2e-3f)
        }
    }
    @Test fun depthNormalFacesTheCamera() {
        val normal=depthNormals(view{_,_->2f},3f)
        val i=(250*n+250)*3
        assertEquals(0f,normal[i],1e-5f);assertEquals(0f,normal[i+1],1e-5f);assertEquals(-1f,normal[i+2],1e-5f)
        // z grows with x: the surface recedes to the right, so its camera-facing normal tilts toward +x (and still toward -z).
        val ramp=depthNormals(view{x,_->2f+.002f*x},3f)
        assertTrue(ramp[i]>0f && ramp[i+2]<0f)
    }
    @Test fun fineRippleSurvivesButTheCoarseShapeDoesNot() {
        val wave=24f
        val ripple=detailNormalDelta(view{x,_->2f+.005f*sin(2f*PI.toFloat()*(x-252)/wave)})
        val i=(252*n+252)*3
        // Slope of the ripple at its zero crossing is positive, so the fine normal differs from the coarse one in x.
        assertTrue(abs(ripple[i])>.02f,"${ripple[i]}")
        assertEquals(0f,ripple[i+1],1e-3f)
        val smooth=detailNormalDelta(view{x,_->2f+.005f*sin(2f*PI.toFloat()*(x-252)/400f)})
        assertTrue(abs(smooth[i])<abs(ripple[i])/4f)
    }
    @Test fun unreliablePixelsAndSilhouettesAddNothing() {
        val d=detailNormalDelta(masked({x,_->2f+.005f*sin(x/4f)},{x,_->x<200}))
        for(p in 0 until n*n) if(p%n>=200) assertEquals(0f,d[p*3+2],"outside the mask at pixel $p")
        // Pixels whose kernel support is mostly outside the foreground are left flat, too.
        assertEquals(0f,d[(252*n+199)*3+2])
    }
    @Test fun gradientSignMatchesDepthDirection() {
        val i=(252*n+252)*3
        val near=depthNormals(view{x,_->2f-.002f*x},3f)
        assertTrue(near[i]<0f)
    }
}
