package com.hereliesaz.extrusionextraction.shared

import kotlin.math.*

/** A rendered preview frame: [width] by [height] ARGB pixels. Not a [ViewImage], which is fixed to the inference grid. */
internal class PreviewFrame(val width:Int,val height:Int,val argb:IntArray) {
    init { require(argb.size==width*height) }
}

/** Colours the stage is drawn in. Greys only: the model is the one thing allowed to have colour. */
internal object PreviewInk {
    const val STAGE=0xff050505.toInt()
    const val WIRE=0xffe8e8e8.toInt()
    const val RIG=0xffffffff.toInt()
    const val CLAY=0xffc8c8c8.toInt()
}

/** Fraction of the stage's shorter side the model's bounding sphere fills. */
private const val FIT=.62f

/** View-space light directions (x right, y up, z toward the viewer): a key from upper left, a weak fill from lower right,
 * a rim from behind the right shoulder. Directions are fixed to the camera, so orbiting turns the model through the light.
 */
private val KEY=Vec3(-.45f,.65f,.62f).unit()
private val FILL=Vec3(.6f,-.3f,.5f).unit()
private val RIM=Vec3(.8f,.2f,-.4f).unit()
private const val AMBIENT=.10f

private val toLinear=FloatArray(256){ linear(it) }
private val encode=IntArray(4097){ i ->
    val x=i/4096f
    ((if(x<=.0031308f) 12.92f*x else 1.055f*x.pow(1f/2.4f)-.055f)*255f).roundToInt().coerceIn(0,255)
}
private fun gamma(v:Float)=encode[(v.coerceIn(0f,1f)*4096f).toInt()]

/** Orthographic, depth-tested, lit preview of the exact exported mesh and UV atlas.
 * Shading is Lambert from [KEY] and [FILL] plus a rim, over the exported vertex normals; when the atlas carries a
 * normal map ([normalPixels], decoded raw RGB) it perturbs them in the same tangent frame the GLB exports.
 * The model stands on a pool of light with a contact shadow, inside a soft vignette.
 * [textured] means colour: off, the albedo is reduced to its luminance (the stage is monochrome until colour is asked for).
 * Wire edges use projected pixel distances; the rig is an X-ray overlay. [view] zooms and pans the camera; the identity
 * view is the framed whole model. [supersample] renders at that multiple and averages down, for the settled frame.
 * A missing atlas uses the mesh's linear vertex colors rather than inventing a texture.
 */
internal fun renderLitPreview(model:GeneratedModel,texturePixels:IntArray?,normalPixels:IntArray?,yaw:Float,pitch:Float,
                              textured:Boolean,wire:Boolean,skeleton:Boolean,view:ViewTransform=ViewTransform(),
                              width:Int=IMAGE_SIZE,height:Int=width,supersample:Int=1,checkpoint:()->Unit={}):PreviewFrame {
    require(width>0 && height>0 && supersample in 1..4)
    val mesh=model.mesh
    val nw=width*supersample;val nh=height*supersample
    val n=minOf(nw,nh)                   // the model is framed against the shorter side, so it never leaves a narrow stage
    val pixels=IntArray(nw*nh)
    val depth=FloatArray(nw*nh){Float.NEGATIVE_INFINITY}
    val center=Vec3((mesh.vertices.minOf{it.x}+mesh.vertices.maxOf{it.x})/2,
        (mesh.vertices.minOf{it.y}+mesh.vertices.maxOf{it.y})/2,
        (mesh.vertices.minOf{it.z}+mesh.vertices.maxOf{it.z})/2)
    val extent=mesh.vertices.maxOf{val p=it-center;sqrt(p.dot(p))}.coerceAtLeast(.001f)
    val scale=n*FIT*.5f/extent*view.zoom
    val cy=cos(yaw);val sy=sin(yaw);val cp=cos(pitch);val sp=sin(pitch)
    fun rotate(p:Vec3):Vec3 {
        val x=p.x*cy+p.z*sy;val z=-p.x*sy+p.z*cy
        return Vec3(x,p.y*cp-z*sp,p.y*sp+z*cp)
    }
    fun project(v:Vec3):Vec3 { val r=rotate(v-center);return Vec3(nw*.5f+n*view.panX+r.x*scale,nh*.5f+n*view.panY-r.y*scale,r.z) }
    val projected=mesh.vertices.map(::project)
    val atlas=model.atlas
    val sample=texturePixels?.takeIf { atlas!=null && it.size==atlas.size*atlas.size }
    val relief=normalPixels?.takeIf { atlas!=null && it.size==atlas.size*atlas.size }
    val normals=vertexNormals(mesh).map(::rotate)
    val frames=if(relief!=null && atlas!=null && atlas.uv.size==mesh.indices.size*2) cornerTangents(mesh,atlas.uv,vertexNormals(mesh)) else null
    val tangents=frames?.tangent?.map(::rotate)

    // Stage: vignette, then a pool of light on the floor under the model with a contact shadow at its core.
    val floorY=projected.maxOf { it.y }
    val floorX=projected.map { it.x }.let { (it.min()+it.max())/2 }
    val half=(projected.maxOf { it.x }-projected.minOf { it.x })/2
    val rx=(half*1.25f).coerceAtLeast(n*.06f);val ry=rx*.14f;val fy=floorY+ry*.35f
    val diagonal=sqrt((nw*nw+nh*nh).toFloat())/2f
    val stage=PreviewInk.STAGE and 0xff
    for(y in 0 until nh) for(x in 0 until nw) {
        val r=sqrt((x-nw/2f).pow(2)+(y-nh/2f).pow(2))/diagonal
        val t=((r-.55f)/.45f).coerceIn(0f,1f);val vignette=1f-.55f*t*t*(3f-2f*t)
        val ex=(x-floorX)/rx;val ey=(y-fy)/ry
        val d2=ex*ex+ey*ey
        val pool=if(d2<1f) (1f-d2).pow(2)*16f else 0f
        val core=if(d2<.36f) (1f-d2/.36f)*(stage+pool) else 0f
        val v=((stage*vignette+pool-core).coerceIn(0f,255f)).roundToInt()
        pixels[y*nw+x]=0xff000000.toInt() or (v shl 16) or (v shl 8) or v
    }

    fun edge(a:Vec3,b:Vec3,x:Float,y:Float)=(b.x-a.x)*(y-a.y)-(b.y-a.y)*(x-a.x)
    fun length(a:Vec3,b:Vec3)=sqrt((a.x-b.x).pow(2)+(a.y-b.y).pow(2)).coerceAtLeast(.001f)
    fun light(nx:Float,ny:Float,nz:Float):Float {
        val key=max(0f,nx*KEY.x+ny*KEY.y+nz*KEY.z)*.95f
        val fill=max(0f,nx*FILL.x+ny*FILL.y+nz*FILL.z)*.12f
        val rim=max(0f,nx*RIM.x+ny*RIM.y+nz*RIM.z).pow(2)*.55f*(1f-nz.coerceIn(0f,1f)).pow(2)
        return AMBIENT+key+fill+rim
    }
    for(i in mesh.indices.indices step 3) {
        if(i%768==0) checkpoint()
        val ia=mesh.indices[i];val ib=mesh.indices[i+1];val ic=mesh.indices[i+2]
        val a=projected[ia];val b=projected[ib];val c=projected[ic]
        val area=edge(a,b,c.x,c.y)
        if(abs(area)<.0001f) continue
        val minX=floor(minOf(a.x,b.x,c.x)).toInt().coerceIn(0,nw-1)
        val maxX=ceil(maxOf(a.x,b.x,c.x)).toInt().coerceIn(0,nw-1)
        val minY=floor(minOf(a.y,b.y,c.y)).toInt().coerceIn(0,nh-1)
        val maxY=ceil(maxOf(a.y,b.y,c.y)).toInt().coerceIn(0,nh-1)
        val ab=length(a,b);val bc=length(b,c);val ca=length(c,a)
        val colorA=mesh.colors[ia];val colorB=mesh.colors[ib];val colorC=mesh.colors[ic]
        val na=normals[ia];val nb=normals[ib];val nc=normals[ic]
        val f=i/3
        for(y in minY..maxY) for(x in minX..maxX) {
            val px=x+.5f;val py=y+.5f
            val ea=edge(b,c,px,py);val eb=edge(c,a,px,py);val ec=edge(a,b,px,py)
            val u=ea/area;val v=eb/area;val w=ec/area
            if(u<0f || v<0f || w<0f) continue
            val d=a.z*u+b.z*v+c.z*w;val index=y*nw+x
            if(d<depth[index]) continue
            depth[index]=d
            val onEdge=minOf(abs(ea)/bc,abs(eb)/ca,abs(ec)/ab)<.9f*supersample
            if(wire && onEdge) { pixels[index]=PreviewInk.WIRE;continue }
            var r:Float;var g:Float;var bl:Float
            if(sample!=null && atlas!=null) {
                val off=i*2
                val tx=((atlas.uv[off]*u+atlas.uv[off+2]*v+atlas.uv[off+4]*w)*atlas.size).toInt().coerceIn(0,atlas.size-1)
                val ty=((atlas.uv[off+1]*u+atlas.uv[off+3]*v+atlas.uv[off+5]*w)*atlas.size).toInt().coerceIn(0,atlas.size-1)
                val s=sample[ty*atlas.size+tx]
                r=toLinear[(s shr 16) and 255];g=toLinear[(s shr 8) and 255];bl=toLinear[s and 255]
            } else {
                val cc=colorA*u+colorB*v+colorC*w
                r=cc.x.coerceIn(0f,1f);g=cc.y.coerceIn(0f,1f);bl=cc.z.coerceIn(0f,1f)
            }
            if(!textured) { val l=.2126f*r+.7152f*g+.0722f*bl;r=l;g=l;bl=l }
            var nx=na.x*u+nb.x*v+nc.x*w;var ny=na.y*u+nb.y*v+nc.y*w;var nz=na.z*u+nb.z*v+nc.z*w
            val len=sqrt(nx*nx+ny*ny+nz*nz)
            if(len>1e-6f) { nx/=len;ny/=len;nz/=len } else { nx=0f;ny=0f;nz=1f }
            if(relief!=null && atlas!=null && tangents!=null && frames!=null) {
                val off=i*2
                val tx=((atlas.uv[off]*u+atlas.uv[off+2]*v+atlas.uv[off+4]*w)*atlas.size).toInt().coerceIn(0,atlas.size-1)
                val ty=((atlas.uv[off+1]*u+atlas.uv[off+3]*v+atlas.uv[off+5]*w)*atlas.size).toInt().coerceIn(0,atlas.size-1)
                val s=relief[ty*atlas.size+tx]
                val mx=((s shr 16) and 255)/127.5f-1f;val my=((s shr 8) and 255)/127.5f-1f;val mz=(s and 255)/127.5f-1f
                val t0=tangents[f*3];val t1=tangents[f*3+1];val t2=tangents[f*3+2]
                var tx2=t0.x*u+t1.x*v+t2.x*w;var ty2=t0.y*u+t1.y*v+t2.y*w;var tz2=t0.z*u+t1.z*v+t2.z*w
                val dot=tx2*nx+ty2*ny+tz2*nz
                tx2-=nx*dot;ty2-=ny*dot;tz2-=nz*dot
                val tl=sqrt(tx2*tx2+ty2*ty2+tz2*tz2)
                if(tl>1e-6f) {
                    tx2/=tl;ty2/=tl;tz2/=tl
                    val sign=frames.sign[f*3]
                    val bx=(ny*tz2-nz*ty2)*sign;val by=(nz*tx2-nx*tz2)*sign;val bz=(nx*ty2-ny*tx2)*sign
                    val px2=tx2*mx+bx*my+nx*mz;val py2=ty2*mx+by*my+ny*mz;val pz2=tz2*mx+bz*my+nz*mz
                    val pl=sqrt(px2*px2+py2*py2+pz2*pz2)
                    if(pl>1e-6f) { nx=px2/pl;ny=py2/pl;nz=pz2/pl }
                }
            }
            val l=light(nx,ny,nz)
            pixels[index]=0xff000000.toInt() or (gamma(r*l) shl 16) or (gamma(g*l) shl 8) or gamma(bl*l)
        }
    }
    if(skeleton) model.rig?.let { rig ->
        val joints=rig.joints.map { project(it.position) }
        val radius=supersample
        fun point(x:Int,y:Int,r:Int) {
            for(dy in -r..r) for(dx in -r..r) if(dx*dx+dy*dy<=r*r && x+dx in 0 until nw && y+dy in 0 until nh)
                pixels[(y+dy)*nw+x+dx]=PreviewInk.RIG
        }
        for((i,joint) in rig.joints.withIndex()) {
            val a=joints[i]
            if(joint.parent>=0) {
                val b=joints[joint.parent];val count=maxOf(abs(a.x-b.x),abs(a.y-b.y)).roundToInt().coerceAtLeast(1)
                for(k in 0..count) { val t=k.toFloat()/count;point((a.x+(b.x-a.x)*t).roundToInt(),(a.y+(b.y-a.y)*t).roundToInt(),radius) }
            }
            point(a.x.roundToInt(),a.y.roundToInt(),3*radius)
        }
    }
    if(supersample==1) return PreviewFrame(width,height,pixels)
    val out=IntArray(width*height)
    val ss=supersample;val area=ss*ss
    for(y in 0 until height) for(x in 0 until width) {
        var r=0;var g=0;var b=0
        for(dy in 0 until ss) for(dx in 0 until ss) {
            val p=pixels[(y*ss+dy)*nw+x*ss+dx];r+=(p shr 16) and 255;g+=(p shr 8) and 255;b+=p and 255
        }
        out[y*width+x]=0xff000000.toInt() or ((r/area) shl 16) or ((g/area) shl 8) or (b/area)
    }
    return PreviewFrame(width,height,out)
}

/** The inference-grid sized, unsupersampled frame as a [ViewImage], for callers that only have the grid bitmap path. */
internal fun renderModelPreview(model:GeneratedModel,texturePixels:IntArray?,yaw:Float,pitch:Float,
                                textured:Boolean,wire:Boolean,skeleton:Boolean,view:ViewTransform=ViewTransform(),
                                checkpoint:()->Unit={},normalPixels:IntArray?=null):ViewImage {
    val frame=renderLitPreview(model,texturePixels,normalPixels,yaw,pitch,textured,wire,skeleton,view,IMAGE_SIZE,IMAGE_SIZE,1,checkpoint)
    return ViewImage("Model preview",frame.argb)
}
