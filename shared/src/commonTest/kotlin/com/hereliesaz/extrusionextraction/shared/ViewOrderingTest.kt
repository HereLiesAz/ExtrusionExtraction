package com.hereliesaz.extrusionextraction.shared

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.*

class ViewOrderingTest {
    private val subject=Vec3(.3f,.2f,-.1f)
    private val azimuths=listOf(0.0,200.0,45.0,280.0,120.0,80.0,330.0,160.0)
    private fun pose(deg:Double):ViewPose {
        val a=deg*PI/180
        val center=subject+Vec3((4*cos(a)).toFloat(),0f,(4*sin(a)).toFloat())
        return ViewPose(center,(subject-center).unit(),Vec3(0f,1f,0f))
    }

    @Test fun walksNearestNeighbourDirectionFromFirstView() {
        // From 0 degrees the nearest neighbour is 330, so the walk runs 0, 330, 280, ...
        assertEquals(listOf(0,6,3,1,7,4,5,2),orderViewsByAzimuth(azimuths.map(::pose)))
        // Mirror image: nearest neighbour is forward, so ascending.
        assertEquals(listOf(0,6,3,1,7,4,5,2),orderViewsByAzimuth(azimuths.map { pose((360-it)%360) }))
    }

    @Test fun keepsRequestedFirstViewEvenWhenNotInputZero() {
        val order=orderViewsByAzimuth(azimuths.map(::pose),first=3)
        assertEquals(3,order.first())
        assertEquals(azimuths.indices.toList(),order.sorted())
    }

    @Test fun toleratesTiltedUpAxis() {
        val tilt=.2f
        val tilted=azimuths.map(::pose).map { p->
            val down=Vec3(0f,1f,tilt).unit()
            ViewPose(p.center,p.forward,down)
        }
        assertEquals(listOf(0,6,3,1,7,4,5,2),orderViewsByAzimuth(tilted))
    }

    // --- Probe: synthetic windows, each in its own rotated world frame -----------------------
    private val images=List(azimuths.size){ViewImage("view $it",IntArray(IMAGE_SIZE*IMAGE_SIZE){-1})}
    private val k=floatArrayOf(100f,0f,252f,0f,100f,252f,0f,0f,1f)
    /** World-to-camera for a camera at [p] looking at [subject], image-down +Y. */
    private fun extrinsic(p:ViewPose,frame:Double):FloatArray {
        val f=p.forward;val right=p.down.cross(f).unit();val down=f.cross(right)
        val r=floatArrayOf(right.x,right.y,right.z,down.x,down.y,down.z,f.x,f.y,f.z)
        // Express the world in a frame rotated about Y by [frame]: R' = R * Q.
        val c=cos(frame).toFloat();val s=sin(frame).toFloat()
        val q=floatArrayOf(c,0f,s,0f,1f,0f,-s,0f,c)
        val rq=FloatArray(9){i->(0..2).sumOf { j->(r[i/3*3+j]*q[j*3+i%3]).toDouble() }.toFloat()}
        // Camera center in the rotated frame is Q^T c; t = -R' * center'.
        val cw=p.center
        val cc=Vec3(c*cw.x-s*cw.z,cw.y,s*cw.x+c*cw.z)
        val t=Vec3(-(rq[0]*cc.x+rq[1]*cc.y+rq[2]*cc.z),-(rq[3]*cc.x+rq[4]*cc.y+rq[5]*cc.z),-(rq[6]*cc.x+rq[7]*cc.y+rq[8]*cc.z))
        return floatArrayOf(rq[0],rq[1],rq[2],t.x,rq[3],rq[4],rq[5],t.y,rq[6],rq[7],rq[8],t.z)
    }
    /** [bad] gives a wrong azimuth for (window number, view index), modelling DA3 mis-placing an ambiguous view. */
    private fun fakeInfer(windows:MutableList<List<Int>> = mutableListOf(),az:List<Double> = azimuths,imgs:List<ViewImage> = images,
                          bad:(Int,Int)->Double? = { _,_->null }):(List<ViewImage>,List<ViewImage>)->List<CameraView> {
        return { refs,masked->
            // Every window reports its own world frame, scale-free here but rotated differently.
            val number=windows.size
            val frame=number*.7
            windows.add(refs.map { imgs.indexOf(it) })
            refs.mapIndexed { i,image->
                val index=imgs.indexOf(image)
                CameraView(masked[i],FloatArray(IMAGE_SIZE*IMAGE_SIZE){4f},FloatArray(IMAGE_SIZE*IMAGE_SIZE){1f},k,
                    extrinsic(pose(bad(number,index)?:az[index]),frame))
            }
        }
    }

    @Test fun recoversViewpointOrderWithoutCrossWindowAlignment() {
        val log=mutableListOf<String>();val windows=mutableListOf<List<Int>>()
        val order=estimateViewOrder(images,images,fakeInfer(windows),progress={log.add(it)},rounds=1).order
        assertEquals(listOf(0,6,3,1,7,4,5,2),order)
        assertEquals("Viewpoint order: 1, 7, 4, 2, 8, 5, 6, 3",log.last())
        // 7 other views: groups of 3, 3 and 1 (padded); every window anchors on view 0.
        assertEquals(3,windows.size)
        assertTrue(windows.all { it.first()==0 && it.size==VIEW_COUNT && it.distinct().size==VIEW_COUNT })
        assertEquals((0 until 8).toList(),windows.flatten().distinct().sorted())
    }

    @Test fun fourViewsUseOneWindow() {
        val windows=mutableListOf<List<Int>>()
        val sub=images.take(4)
        val order=estimateViewOrder(sub,sub,fakeInfer(windows)).order
        assertEquals(1,windows.size)
        assertEquals(listOf(0,2,1,3),order)   // azimuths 0, 45, 200, 280: nearest neighbour is forward
    }

    private fun sheet(az:List<Double>)=List(az.size){ViewImage("view $it",IntArray(IMAGE_SIZE*IMAGE_SIZE){-1})}

    @Test fun skipsViewsAtTheSameViewpointAndSaysWhich() {
        val az=listOf(0.0,3.0,90.0,92.0,180.0,260.0,265.0,181.0)
        val imgs=sheet(az);val log=mutableListOf<String>()
        val plan=estimateViewOrder(imgs,imgs,fakeInfer(az=az,imgs=imgs),progress={log.add(it)})
        assertEquals(listOf(0,2,4,5),plan.order)
        assertEquals(listOf(1 to 0,3 to 2,6 to 5,7 to 4),plan.skipped)
        assertTrue(log.any { it=="Skipping reference 2: same viewpoint as reference 1 (3°)" },log.toString())
    }

    @Test fun duplicatesNeverReduceBelowOneWindow() {
        val plan=planViews(listOf(0.0,3.0,5.0,8.0,10.0).map { Math.toRadians(it) })
        assertEquals(VIEW_COUNT,plan.order.size)
        assertEquals(0,plan.order.first())
        assertEquals(listOf(3 to 4),plan.skipped)
    }

    @Test fun wrapAroundCountsAsSameViewpoint() {
        val plan=planViews(listOf(1.0,359.0,180.0,90.0,270.0).map { Math.toRadians(it) })
        assertEquals(listOf(1 to 0),plan.skipped)
        assertEquals(setOf(0,2,3,4),plan.order.toSet())
    }

    // --- Repeated measurement ------------------------------------------------------------------
    @Test fun consensusIgnoresOneOutlierAndWrapsAround() {
        fun deg(a:Double)=a*180/PI
        assertEquals(40.0,deg(consensusAzimuth(listOf(40.0,41.0,200.0).map { it*PI/180 })),1.5)
        // 350 and 10 straddle zero; the mean must be near 0, not 180.
        val wrapped=deg(consensusAzimuth(listOf(350.0,10.0,5.0).map { it*PI/180 }))
        assertTrue(wrapped<10.0 || wrapped>350.0,"wrapped=$wrapped")
        assertEquals(77.0,deg(consensusAzimuth(listOf(77.0*PI/180))),1e-6)
    }

    @Test fun everyRoundCoversEveryViewOnceWithFreshCompanions() {
        for(count in 3..11) {
            val others=(1..count).toList()
            val rounds=roundGroups(others,3)
            for(round in rounds) assertEquals(others,round.flatten().sorted(),"count=$count")
        }
        // 7 views, 3 rounds: no full group repeats, and no pair of views shares a window more than twice
        // (a perfect schedule does not exist for every size; the fixed stride layout repeated whole groups).
        val rounds=roundGroups((1..7).toList(),3)
        val groups=rounds.flatten().filter { it.size==VIEW_COUNT-1 }.map { it.toSet() }
        assertEquals(groups.size,groups.distinct().size)
        val pairs=rounds.flatten().flatMap { g->g.flatMap { a->g.filter { it>a }.map { b->a to b } } }
        assertTrue(pairs.groupingBy { it }.eachCount().values.all { it<=2 },"$rounds")
    }

    @Test fun repeatedRoundsOutvoteOneWindowThatMisplacesAView() {
        // View 3 (really 280 degrees) is misplaced at 30 degrees, but only by the first window that contains it.
        val windows=mutableListOf<List<Int>>();var misplaced=false
        val single=estimateViewOrder(images,images,fakeInfer(windows,bad={_,v->if(v==3&&!misplaced) {misplaced=true;30.0} else null}),rounds=1).order
        assertNotEquals(listOf(0,6,3,1,7,4,5,2),single)
        windows.clear();misplaced=false
        val log=mutableListOf<String>()
        val voted=estimateViewOrder(images,images,fakeInfer(windows,bad={_,v->if(v==3&&!misplaced) {misplaced=true;30.0} else null}),progress={log.add(it)}).order
        assertEquals(listOf(0,6,3,1,7,4,5,2),voted)
        assertEquals(9,windows.size)   // 3 rounds x 3 windows
        assertTrue(log.any { it.startsWith("Reference 4: azimuth 280°") && it.contains("estimates") },log.toString())
    }

    @Test fun fourViewsDoNotRepeatTheSameWindow() {
        val windows=mutableListOf<List<Int>>();val sub=images.take(4)
        estimateViewOrder(sub,sub,fakeInfer(windows))
        assertEquals(1,windows.size)
    }

    @Test fun orderIsIndependentOfInputOrderWhenEstimatesAreExact() {
        // Reversing the input (keeping view 0 first) must give the same neighbours.
        val perm=listOf(0)+(1 until 8).toList().reversed()
        val az=perm.map { azimuths[it] };val imgs=sheet(az)
        val order=estimateViewOrder(imgs,imgs,fakeInfer(az=az,imgs=imgs)).order.map { perm[it] }
        assertEquals(listOf(0,6,3,1,7,4,5,2),order)
    }
}
