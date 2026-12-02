package com.hereliesaz.extrusionextraction.shared

import kotlin.math.abs

/** Area-weighted unit vertex normals; the same normals the GLB exports. */
internal fun vertexNormals(mesh:Mesh):List<Vec3> {
    val v=mesh.vertices
    val sum=MutableList(v.size){Vec3(0f,0f,0f)}
    for(i in mesh.indices.indices step 3) {
        val a=mesh.indices[i];val b=mesh.indices[i+1];val c=mesh.indices[i+2]
        val n=(v[b]-v[a]).cross(v[c]-v[a])
        for(j in intArrayOf(a,b,c)) sum[j]=sum[j]+n
    }
    return sum.map{it.unit()}
}

/** Per-corner tangent basis of an atlas, shared by the normal-map bake and the GLB writer so a
 * viewer that reads the exported TANGENT attribute reconstructs exactly the frame the bake used.
 * Corner k of face f is entry f*3+k. [tangent] is dP/du orthogonalized against that corner's
 * vertex normal; [sign] is the glTF handedness w with bitangent = cross(normal,tangent)*w
 * pointing along glTF "up" (decreasing v), which is what a normal map's green channel encodes.
 * Charts are not mirror-free (a->b is +u, a->c is +v, which is clockwise seen from outside),
 * so w is -1 on healthy faces. Measured in three.js: with these TANGENTs a baked bump shades correctly under
 * side and top light; with the attribute removed the viewer's own UV-derived frames mis-shade it.
 */
internal class CornerTangents(val tangent:List<Vec3>,val sign:FloatArray)

internal fun cornerTangents(mesh:Mesh,uv:FloatArray,normals:List<Vec3>):CornerTangents {
    require(uv.size==mesh.indices.size*2)
    val tangents=ArrayList<Vec3>(mesh.indices.size)
    val signs=FloatArray(mesh.indices.size)
    for(f in 0 until mesh.indices.size/3) {
        val a=mesh.vertices[mesh.indices[f*3]]
        val e1=mesh.vertices[mesh.indices[f*3+1]]-a
        val e2=mesh.vertices[mesh.indices[f*3+2]]-a
        val du1=uv[f*6+2]-uv[f*6];val dv1=uv[f*6+3]-uv[f*6+1]
        val du2=uv[f*6+4]-uv[f*6];val dv2=uv[f*6+5]-uv[f*6+1]
        val det=du1*dv2-du2*dv1
        val degenerate=abs(det)<1e-12f
        val dpdu=if(degenerate) e1 else (e1*dv2-e2*dv1)*(1f/det)
        val dpdv=if(degenerate) e2 else (e2*du1-e1*du2)*(1f/det)
        val up=dpdv*-1f
        for(k in 0..2) {
            val n=normals[mesh.indices[f*3+k]]
            var t=dpdu-n*n.dot(dpdu)
            if(t.dot(t)<1e-20f) t=e1-n*n.dot(e1)
            t=t.unit()
            tangents.add(t)
            signs[f*3+k]=if(n.cross(t).dot(up)<0f) -1f else 1f
        }
    }
    return CornerTangents(tangents,signs)
}
