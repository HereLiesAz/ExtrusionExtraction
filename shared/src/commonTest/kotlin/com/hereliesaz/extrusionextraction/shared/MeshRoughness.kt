package com.hereliesaz.extrusionextraction.shared

import kotlin.math.acos

private const val RADIANS_TO_DEGREES = 57.29578f

/** Offline measure for the smoothing tests, not shipped API: mean angle, in degrees, between the normals of paired
 * faces on each edge. 0 is flat; a clean sphere meshed at this app's grid sizes measures a few degrees, a noisy fused
 * surface tens.
 *
 * An edge's faces are paired in face-index order (first with second, third with fourth, ...), so an edge used by one
 * face contributes nothing, a two-face (manifold) edge one pair, a three-face edge one pair (the third face is left
 * unpaired) and a four-face edge two pairs. Pairs that include a zero-area face are not counted.
 */
fun faceNormalRoughness(mesh:Mesh):Float {
    val faces=mesh.indices.size/3
    // A zero-area face has no normal; it is left out rather than given an invented one.
    val normals=Array(faces) { f->
        val a=mesh.vertices[mesh.indices[f*3]]
        (mesh.vertices[mesh.indices[f*3+1]]-a).cross(mesh.vertices[mesh.indices[f*3+2]]-a).unitOrNull()
    }
    val owners=HashMap<Long,Int>()
    var sum=0.0;var count=0
    for(f in 0 until faces) for(j in 0..2) {
        val a=mesh.indices[f*3+j];val b=mesh.indices[f*3+(j+1)%3]
        val key=(minOf(a,b).toLong() shl 32) or maxOf(a,b).toLong()
        val other=owners.remove(key)
        if(other==null) owners[key]=f else {
            val first=normals[f];val second=normals[other]
            if(first!=null && second!=null) {
                sum+=acos(first.dot(second).coerceIn(-1f,1f))*RADIANS_TO_DEGREES;count++
            }
        }
    }
    return if(count==0) 0f else (sum/count).toFloat()
}
