package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

class ViewPruningTest {
    private val k=floatArrayOf(100f,0f,252f,0f,100f,252f,0f,0f,1f)
    private val identity=floatArrayOf(1f,0f,0f,0f,0f,1f,0f,0f,0f,0f,1f,0f)
    private fun view(name:String)=CameraView(ViewImage(name,IntArray(IMAGE_SIZE*IMAGE_SIZE){-1}),
        FloatArray(IMAGE_SIZE*IMAGE_SIZE),FloatArray(IMAGE_SIZE*IMAGE_SIZE),k,identity)
    private val views=List(8){view("v$it")}
    private fun names(list:List<CameraView>)=list.map { it.image.name }

    /** Fake trial fusion: the surface is one piece only without the views named in [bad]. */
    private fun share(bad:Set<String>,calls:MutableList<List<String>> = mutableListOf()):(List<CameraView>)->Float = { subset->
        calls.add(names(subset))
        if(names(subset).any { it in bad }) .6f else .98f
    }

    @Test fun leavesAnAlreadyConnectedSurfaceAlone() {
        val calls=mutableListOf<List<String>>()
        val result=pruneInconsistentViews(views,share=share(emptySet(),calls))
        assertEquals(names(views),names(result.views));assertTrue(result.dropped.isEmpty())
        assertEquals(1,calls.size)   // one fusion of everything; no trials
    }

    @Test fun dropsTheViewThatFragmentsTheSurfaceAndReportsBothShares() {
        val result=pruneInconsistentViews(views,share=share(setOf("v3")))
        assertEquals(names(views.filter { it.image.name!="v3" }),names(result.views))
        val d=result.dropped.single()
        assertEquals("v3",d.view.image.name);assertEquals(.6f,d.before,1e-6f);assertEquals(.98f,d.after,1e-6f)
    }

    @Test fun neverDropsTheFirstView() {
        val result=pruneInconsistentViews(views,share=share(setOf("v0")))
        assertTrue(result.dropped.isEmpty())   // v0 is protected, and no other view helps
        assertEquals(names(views),names(result.views))
    }

    @Test fun ignoresDropsThatDoNotHelpEnough() {
        // Every trial gains only .01: below PRUNE_MIN_GAIN, so nothing is dropped.
        var n=0
        val result=pruneInconsistentViews(views,share={ if(n++==0) .80f else .81f })
        assertTrue(result.dropped.isEmpty())
    }

    @Test fun neverGoesBelowOneWindowOrDropsMoreThanAQuarter() {
        val four=views.take(4)
        assertEquals(4,pruneInconsistentViews(four,share=share(setOf("v1","v2"))).views.size)
        // Three bad views among eight: the cap is two drops (a quarter), so one bad view remains.
        val bad=setOf("v2","v4","v6")
        // Each bad view present costs 12 points, so every drop of a bad view helps.
        val result=pruneInconsistentViews(views,share={ subset-> .98f-.12f*names(subset).count { it in bad } })
        assertEquals(2,result.dropped.size);assertEquals(6,result.views.size)
        assertEquals(1,names(result.views).count { it in bad })
    }

    @Test fun aFailedTrialFusionCountsAsNoSurface() {
        // Dropping v5 makes fusion fail (share 0); that must not be chosen over the genuinely better drop.
        val result=pruneInconsistentViews(views,share={ subset->
            val n=names(subset)
            if(n.size==8) .6f else if("v5" !in n) 0f else if("v3" !in n) .98f else .6f })
        assertEquals("v3",result.dropped.single().view.image.name)
    }

    @Test fun shareOfOnePieceIsOneAndOfTwoEqualPiecesIsHalf() {
        assertEquals(1f,largestPieceShare(4,intArrayOf(0,1,2,0,2,3)),1e-6f)
        assertEquals(.5f,largestPieceShare(6,intArrayOf(0,1,2,3,4,5)),1e-6f)
        assertEquals(0f,largestPieceShare(3,intArrayOf()))
    }
}
