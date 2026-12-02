package com.hereliesaz.extrusionextraction.shared

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Bake photographic samples or linear vertex colors into padded triangle charts.
 * Missing depth-consistent photographic samples use interpolated vertex colors.
 * With a photo, also bake a tangent-space normal map of fine relief taken from the depth
 * gradients (see [DETAIL_FINE_SIGMA]); it is omitted when no texel received any relief.
 * Return null when the triangle budget cannot fit a 4096px atlas at 8px per chart.
 */
fun bakeTextureAtlas(mesh:Mesh,photo:PhotoTexture?=null,checkpoint:()->Unit={}):TextureAtlas? {
    val count=mesh.indices.size/3
    val tile=listOf(32,16,8).firstOrNull { count<=(4096/it)*(4096/it) } ?: return null
    var size=tile
    while((size/tile)*(size/tile)<count) size*=2
    val columns=size/tile
    val pixels=ByteArray(size*size*3)
    val uv=FloatArray(mesh.indices.size*2)
    val span=(tile-3).toFloat()
    for(face in 0 until count) {
        val u0=(face%columns)*tile+1.5f;val v0=(face/columns)*tile+1.5f
        val corners=floatArrayOf(u0,v0,u0+span,v0,u0,v0+span)
        for(i in corners.indices) uv[face*6+i]=corners[i]/size
    }
    val normals=if(photo!=null) vertexNormals(mesh) else emptyList()
    val tangents=if(photo!=null) cornerTangents(mesh,uv,normals) else null
    val normalPixels=if(photo!=null) ByteArray(size*size*3).also { flat ->
        for(i in 0 until size*size) { flat[i*3]=128.toByte();flat[i*3+1]=128.toByte();flat[i*3+2]=255.toByte() }
    } else null
    var anyRelief=false
    fun srgb(v:Float):Byte {
        val x=v.coerceIn(0f,1f)
        val y=if(x<=.0031308f) 12.92f*x else 1.055f*x.pow(1f/2.4f)-.055f
        return (y*255f).roundToInt().toByte()
    }
    for(face in 0 until count) {
        if(face%256==0) checkpoint()
        val ox=(face%columns)*tile;val oy=(face/columns)*tile
        val c=Array(3){mesh.colors[mesh.indices[face*3+it]]}
        val p=Array(3){mesh.vertices[mesh.indices[face*3+it]]}
        val project=photo?.forFace(p[0],p[1],p[2])
        val relief=photo?.detailForFace(p[0],p[1],p[2])
        for(y in 0 until tile) for(x in 0 until tile) {
            var b=((x-1)/span).coerceIn(0f,1f)
            var d=((y-1)/span).coerceIn(0f,1f)
            if(b+d>1f) { val excess=(b+d-1f)/2f;b-=excess;d-=excess }
            val a=1f-b-d
            val rgb=project?.invoke(p[0]*a+p[1]*b+p[2]*d) ?: (c[0]*a+c[1]*b+c[2]*d)
            val i=((oy+y)*size+ox+x)*3
            pixels[i]=srgb(rgb.x);pixels[i+1]=srgb(rgb.y);pixels[i+2]=srgb(rgb.z)
            val delta=relief?.invoke(p[0]*a+p[1]*b+p[2]*d) ?: continue
            val corner=face*3
            val ids=IntArray(3){mesh.indices[corner+it]}
            val n=(normals[ids[0]]*a+normals[ids[1]]*b+normals[ids[2]]*d).unit()
            val tangentSum=tangents!!.tangent[corner]*a+tangents.tangent[corner+1]*b+tangents.tangent[corner+2]*d
            val t=(tangentSum-n*n.dot(tangentSum)).unit()
            val bitangent=n.cross(t)*tangents.sign[corner]
            val length=sqrt(delta.dot(delta))
            val bent=(n+delta*(if(length>MAX_RELIEF_DELTA) MAX_RELIEF_DELTA/length else 1f)).unit()
            fun encode(v:Float)=((v.coerceIn(-1f,1f)*.5f+.5f)*255f).roundToInt().toByte()
            normalPixels!![i]=encode(bent.dot(t));normalPixels[i+1]=encode(bent.dot(bitangent))
            normalPixels[i+2]=encode(bent.dot(n))
            if(length>MIN_RELIEF_DELTA) anyRelief=true
        }
    }
    checkpoint()
    return TextureAtlas(uv,encodeRgbPng(size,pixels,checkpoint),size,
        if(anyRelief) encodeRgbPng(size,normalPixels!!,checkpoint,srgb=false) else null)
}

/** Below this the whole map is flat noise and is not worth a texture. */
internal const val MIN_RELIEF_DELTA=.002f

/** Largest relief perturbation (length of the added vector, about 31 degrees) a texel may carry. */
internal const val MAX_RELIEF_DELTA=.6f

/** Portable PNG encoder using only Java base APIs available on Android and desktop. */
private fun encodeRgbPng(size:Int,pixels:ByteArray,checkpoint:()->Unit,srgb:Boolean=true):ByteArray {
    val bytes=ByteArrayOutputStream();val out=DataOutputStream(bytes)
    out.write(byteArrayOf(137.toByte(),80,78,71,13,10,26,10))
    fun chunk(name:String,data:ByteArray) {
        val type=name.encodeToByteArray();val crc=CRC32();crc.update(type);crc.update(data)
        out.writeInt(data.size);out.write(type);out.write(data);out.writeInt(crc.value.toInt())
    }
    val header=ByteArrayOutputStream()
    DataOutputStream(header).use { it.writeInt(size);it.writeInt(size);it.write(byteArrayOf(8,2,0,0,0)) }
    chunk("IHDR",header.toByteArray())
    if(srgb) chunk("sRGB",byteArrayOf(0))
    val compressed=ByteArrayOutputStream()
    DeflaterOutputStream(compressed).use { zip->
        for(y in 0 until size) {
            if(y%32==0) checkpoint()
            zip.write(0);zip.write(pixels,y*size*3,size*3)
        }
    }
    chunk("IDAT",compressed.toByteArray());chunk("IEND",byteArrayOf())
    return bytes.toByteArray()
}
