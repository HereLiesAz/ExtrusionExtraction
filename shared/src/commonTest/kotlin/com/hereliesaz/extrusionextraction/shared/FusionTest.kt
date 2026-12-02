package com.hereliesaz.extrusionextraction.shared

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.*

/** Fusion against a known ellipsoid (radii .2 x .35 x .15, Y up), imaged by cameras on a ring. */
class FusionTest {
    private val radii=floatArrayOf(.2f,.35f,.15f)
    private val focal=420f
    private val ring=1.4

    private fun extrinsic(azimuthDegrees:Double):FloatArray {
        val a=azimuthDegrees*PI/180
        val cx=ring*sin(a);val cz=ring*cos(a)
        // Camera looks at the origin: forward -c/|c|, image-down = world -Y, right = down x forward.
        val fx=-cx/ring;val fz=-cz/ring
        val down=doubleArrayOf(0.0,-1.0,0.0);val fwd=doubleArrayOf(fx,0.0,fz)
        val right=doubleArrayOf(down[1]*fwd[2]-down[2]*fwd[1],down[2]*fwd[0]-down[0]*fwd[2],down[0]*fwd[1]-down[1]*fwd[0])
        val rows=arrayOf(right,down,fwd);val c=doubleArrayOf(cx,0.0,cz)
        val out=FloatArray(12)
        for(r in 0..2) {
            for(k in 0..2) out[r*4+k]=rows[r][k].toFloat()
            out[r*4+3]=(-(rows[r][0]*c[0]+rows[r][1]*c[1]+rows[r][2]*c[2])).toFloat()
        }
        return out
    }

    /** Analytic z-depth and silhouette of the ellipsoid for one camera. */
    private fun render(azimuthDegrees:Double,edgeGarbagePixels:Int=0,silhouetteShiftX:Int=0,depthBias:Float=0f):CameraView {
        val e=extrinsic(azimuthDegrees);val size=IMAGE_SIZE
        val depth=FloatArray(size*size);val conf=FloatArray(size*size){1f};val argb=IntArray(size*size)
        val c=doubleArrayOf(-(e[0]*e[3]+e[4]*e[7]+e[8]*e[11]).toDouble(),-(e[1]*e[3]+e[5]*e[7]+e[9]*e[11]).toDouble(),
            -(e[2]*e[3]+e[6]*e[7]+e[10]*e[11]).toDouble())
        val hit=BooleanArray(size*size)
        for(y in 0 until size) for(x in 0 until size) {
            val dx=(x-252.0)/focal;val dy=(y-252.0)/focal
            // world direction = R^T * (dx, dy, 1)
            val dw=DoubleArray(3){k->e[k].toDouble()*dx+e[4+k].toDouble()*dy+e[8+k].toDouble()}
            var qa=0.0;var qb=0.0;var qc=-1.0
            for(k in 0..2) { val r=radii[k].toDouble();qa+=dw[k]*dw[k]/(r*r);qb+=2*c[k]*dw[k]/(r*r);qc+=c[k]*c[k]/(r*r) }
            val disc=qb*qb-4*qa*qc
            if(disc>=0) { depth[y*size+x]=((-qb-sqrt(disc))/(2*qa)).toFloat();hit[y*size+x]=true }
        }
        // Optional artefacts: a ring of 'flying' pixels just outside the silhouette (foreground, far depth),
        // and a sideways shift of the silhouette (pose error) while depth stays put.
        val alpha=BooleanArray(size*size){hit[it]}
        if(edgeGarbagePixels>0) {
            val grown=BooleanArray(size*size)
            for(y in 0 until size) for(x in 0 until size) if(hit[y*size+x])
                for(oy in -edgeGarbagePixels..edgeGarbagePixels) for(ox in -edgeGarbagePixels..edgeGarbagePixels) {
                    val nx=x+ox;val ny=y+oy
                    if(nx in 0 until size && ny in 0 until size) grown[ny*size+nx]=true
                }
            // Mixed-pixel depths between the object and the background, some in front of the surface.
            for(i in alpha.indices) if(grown[i] && !hit[i]) { alpha[i]=true;depth[i]=(ring+((i*7919)%1000-500)/1000.0*.8).toFloat() }
        }
        if(silhouetteShiftX!=0) {
            val shifted=BooleanArray(size*size)
            for(y in 0 until size) for(x in 0 until size) {
                val nx=x+silhouetteShiftX
                if(nx in 0 until size) shifted[y*size+nx]=alpha[y*size+x]
            }
            for(i in alpha.indices) alpha[i]=shifted[i]
        }
        if(depthBias!=0f) for(i in depth.indices) if(hit[i]) depth[i]+=depthBias
        for(i in argb.indices) argb[i]=if(alpha[i]) 0xFFB08060.toInt() else 0
        return CameraView(ViewImage("view $azimuthDegrees",argb),depth,conf,
            floatArrayOf(focal,0f,252f,0f,focal,252f,0f,0f,1f),e)
    }

    private fun components(mesh:Mesh):List<Int> {
        val parent=IntArray(mesh.vertices.size){it}
        fun find(a:Int):Int { var x=a;while(parent[x]!=x) { parent[x]=parent[parent[x]];x=parent[x] };return x }
        for(f in 0 until mesh.indices.size/3) {
            val a=find(mesh.indices[f*3]);val b=find(mesh.indices[f*3+1]);val c=find(mesh.indices[f*3+2])
            parent[b]=a;parent[find(c)]=a
        }
        val faces=HashMap<Int,Int>()
        for(f in 0 until mesh.indices.size/3) { val root=find(mesh.indices[f*3]);faces[root]=(faces[root] ?: 0)+1 }
        return faces.values.sortedDescending()
    }
    private fun extent(mesh:Mesh,axis:(Vec3)->Float):Float = mesh.vertices.maxOf(axis)-mesh.vertices.minOf(axis)
    /** Extent in the units the cameras were built in. [fuse] normalises the mesh to height 1, so the mesh's own Y extent is 1 by
     * construction and says nothing; the real size is the normalised extent times [ReconstructionFrame.height]. */
    private fun metric(surface:ReconstructedSurface,axis:(Vec3)->Float):Float = extent(surface.mesh,axis)*surface.frame.height

    private val azimuths=listOf(0.0,45.0,90.0,135.0,180.0,225.0,270.0,315.0)

    @Test fun consistentViewsRecoverOneSolidWithTheRightProportions() {
        val surface=fuse(azimuths.map { render(it) },48)
        val sizes=components(surface.mesh);val total=sizes.sum()
        assertTrue(sizes.first()>=total*.98,"Expected one surface, got components $sizes")
        // The mesh is normalised to height 1 (so its Y extent is 1 whatever fuse recovered); the recovered size is in the frame.
        // The ellipsoid is 0.4 wide, 0.3 deep and 0.7 tall. Measured on this fixture: 0.403 x 0.298 and 0.647 tall: the poles come out
        // short (fusion drops depth within FUSION_EDGE_ERODE_PX of the silhouette, which is the likely cause; not isolated).
        assertEquals(.7f,surface.frame.height,.07f)
        assertEquals(.4f,metric(surface){it.x},.015f)
        assertEquals(.3f,metric(surface){it.z},.015f)
    }

    // Per-view depth errors of a couple of voxels, as DA3 shows between near-identical viewpoints.
    private val biases=listOf(.03f,-.025f,.02f,-.03f,.025f,-.02f,.03f,-.015f)

    @Test fun flyingEdgePixelsDoNotShatterOrStretchTheSurface() {
        val surface=fuse(azimuths.map { render(it,edgeGarbagePixels=3) },48)
        val sizes=components(surface.mesh)
        assertTrue(sizes.first()>=sizes.sum()*.95,"Edge artefacts split the surface into $sizes")
        // Measured 0.406 x 0.299 and 0.694 tall; a stretched surface would be far outside these bounds.
        assertEquals(.7f,surface.frame.height,.07f)
        assertEquals(.4f,metric(surface){it.x},.02f)
        assertEquals(.3f,metric(surface){it.z},.02f)
    }

    @Test fun inconsistentDepthBiasesStillGiveOneSurface() {
        val views=azimuths.mapIndexed { i,a -> render(a,depthBias=biases[i]) }
        val sizes=components(fuse(views,48).mesh)
        assertTrue(sizes.first()>=sizes.sum()*.9,"Depth errors shattered the surface into $sizes")
        assertTrue(sizes.size<=6,"Too many fragments: $sizes")
    }

    @Test fun realisticallyDirtyViewsStillGiveOneSurface() {
        // Everything at once: flying pixels, a few pixels of silhouette error, and depth biases.
        val views=azimuths.mapIndexed { i,a ->
            render(a,edgeGarbagePixels=3,silhouetteShiftX=if(i%3==0) 6 else if(i%3==1) -5 else 0,depthBias=biases[i]) }
        val sizes=components(fuse(views,48).mesh)
        assertTrue(sizes.first()>=sizes.sum()*.85,"Dirty views shattered the surface into $sizes")
    }

    @Test fun fieldBlurMakesTheFusedSurfaceSmootherWithoutChangingItsShape() {
        // Depth noise of the size DA3 shows would otherwise be meshed as-is.
        val views=azimuths.mapIndexed { i,a -> render(a,depthBias=biases[i]) }
        val raw=fuse(views,48,smoothPasses=0);val blurred=fuse(views,48)
        assertTrue(faceNormalRoughness(blurred.mesh)<faceNormalRoughness(raw.mesh),
            "roughness ${faceNormalRoughness(raw.mesh)} -> ${faceNormalRoughness(blurred.mesh)}")
        // Compared in real units: the normalised mesh would hide a height change entirely.
        assertEquals(metric(raw){it.x},metric(blurred){it.x},.015f)
        assertEquals(metric(raw){it.z},metric(blurred){it.z},.015f)
        assertEquals(raw.frame.height,blurred.frame.height,.03f)
    }
}
