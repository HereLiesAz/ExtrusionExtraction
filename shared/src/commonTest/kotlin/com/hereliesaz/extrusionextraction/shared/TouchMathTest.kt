package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

class TouchMathTest {
    private fun near(a:Float,b:Float,e:Float=1e-4f)=assertTrue(kotlin.math.abs(a-b)<=e,"$a != $b")

    @Test fun zoomIsClampedToItsRange() {
        val t=ViewTransform()
        near(MAX_ZOOM,t.zoomedAround(1000f,0f,0f).zoom)
        near(MIN_ZOOM,t.zoomedAround(.001f,0f,0f).zoom)
        near(MIN_ZOOM,t.zoomedAround(3f,0f,0f).zoomedAround(.01f,0f,0f).zoom)
    }

    @Test fun zoomingKeepsTheFocusPointFixed() {
        // A model point at normalized screen position s maps to pan+zoom*m; the focus must not move.
        val before=ViewTransform(2f,.2f,-.1f)
        val fx=.3f;val fy=.25f
        val modelX=(fx-before.panX)/before.zoom;val modelY=(fy-before.panY)/before.zoom
        val after=before.zoomedAround(1.5f,fx,fy)
        near(fx,after.panX+after.zoom*modelX);near(fy,after.panY+after.zoom*modelY)
    }

    @Test fun panningIsBoundedAndAbsentAtRest() {
        val rest=ViewTransform().pannedBy(.4f,-.4f)
        near(0f,rest.panX);near(0f,rest.panY)
        val zoomed=ViewTransform(3f).pannedBy(9f,-9f)
        near(1f,zoomed.panX);near(-1f,zoomed.panY)
    }

    @Test fun zoomingOutRecentresWhenThePanNoLongerFits() {
        val t=ViewTransform(4f,1.5f,1.5f).zoomedAround(.25f,0f,0f)
        near(1f,t.zoom);near(0f,t.panX);near(0f,t.panY)
    }

    @Test fun doubleTapMagnifiesThenResets() {
        val first=ViewTransform().doubleTapped(.2f,.1f)
        assertTrue(first.zoom>1.5f)
        assertEquals(ViewTransform(),first.doubleTapped(-.3f,.3f))
    }

    @Test fun flingDecaysMonotonicallyAndStops() {
        var v=3f;var steps=0
        while(v!=0f && steps<10_000) { val n=decayedVelocity(v,1f/60f);assertTrue(n<v);v=n;steps++ }
        assertEquals(0f,v);assertTrue(steps in 10..600,"settled after $steps frames")
        near(-1f,decayedVelocity(-1f,0f))
    }

    @Test fun reorderLandsInTheSlotUnderTheFinger() {
        assertEquals(2,reorderTarget(0,2.2f*100f,100f,5))
        assertEquals(1,reorderTarget(3,-2.4f*100f,100f,5))
        assertEquals(0,reorderTarget(1,-900f,100f,5))
        assertEquals(4,reorderTarget(1,900f,100f,5))
        assertEquals(3,reorderTarget(3,40f,100f,5),"less than half a slot stays put")
    }

    @Test fun swipeDismissNeedsEnoughTravelEitherWay() {
        assertFalse(swipeDismisses(30f,100f));assertFalse(swipeDismisses(60f,100f),"a pull must travel most of a frame");assertTrue(swipeDismisses(81f,100f));assertTrue(swipeDismisses(-90f,100f))
        assertFalse(swipeDismisses(500f,0f))
    }

    private fun ref(name:String)=ViewImage(name,IntArray(IMAGE_SIZE*IMAGE_SIZE))

    @Test fun removedReferenceReturnsToItsSlot() {
        val a=ref("a");val b=ref("b");val c=ref("c")
        val after=listOf(a,c)
        assertEquals(listOf(a,b,c),restoreReference(after,b,1))
        assertEquals(listOf(b,a,c),restoreReference(after,b,-4))
        assertEquals(listOf(a,c,b),restoreReference(after,b,99))
        assertSame(after,restoreReference(after,a,0),"already present is a no-op")
    }

    /** The azimuth ring puts the first photo at the top and walks clockwise. */
    @Test fun ringPointRunsClockwiseFromTheTop() {
        fun near(a:Float,b:Float)=assertTrue(kotlin.math.abs(a-b)<1e-3f,"$a vs $b")
        val top=ringPoint(0f,10f,50f,50f);near(top.first,50f);near(top.second,40f)
        val right=ringPoint(90f,10f,50f,50f);near(right.first,60f);near(right.second,50f)
        val bottom=ringPoint(180f,10f,50f,50f);near(bottom.first,50f);near(bottom.second,60f)
        val left=ringPoint(270f,10f,50f,50f);near(left.first,40f);near(left.second,50f)
    }
}
