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
    private fun fakeInfer(windows:MutableList<List<Int>> = mutableListOf(),az:List<Double> = azimuths,imgs:List<ViewImage> = images):(List<ViewImage>,List<ViewImage>)->List<CameraView> {
        return { refs,masked->
            // Every window reports its own world frame, scale-free here but rotated differently.
            val frame=windows.size*.7
            windows.add(refs.map { imgs.indexOf(it) })
            refs.mapIndexed { i,image->
                CameraView(masked[i],FloatArray(IMAGE_SIZE*IMAGE_SIZE){4f},FloatArray(IMAGE_SIZE*IMAGE_SIZE){1f},k,
                    extrinsic(pose(az[imgs.indexOf(image)]),frame))
            }
        }
    }

    @Test fun recoversViewpointOrderWithoutCrossWindowAlignment() {
        val log=mutableListOf<String>();val windows=mutableListOf<List<Int>>()
        val order=estimateViewOrder(images,images,fakeInfer(windows),progress={log.add(it)}).order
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
}
