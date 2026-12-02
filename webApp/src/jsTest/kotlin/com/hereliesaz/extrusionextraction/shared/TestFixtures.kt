package com.hereliesaz.extrusionextraction.shared

/** Independently constructed minimal fixtures shared by the browser tests: one RGB triangle, its GLB, and an EER1 envelope around it. */
internal fun triangleMesh()=Mesh(listOf(Vec3(0f,0f,0f),Vec3(1f,0f,0f),Vec3(0f,1f,0f)),
    listOf(Vec3(1f,0f,0f),Vec3(0f,1f,0f),Vec3(0f,0f,1f)),intArrayOf(0,1,2))

/** The GLB of [triangleMesh]: positions, explicit normals, indices and vertex colors in one 120-byte buffer. */
internal fun triangleGlbBytes():ByteArray {
    val json="""{"asset":{"version":"2.0","generator":"ExtrusionExtraction"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0}],"meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1,"COLOR_0":3},"indices":2}]}],"buffers":[{"byteLength":120}],"bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":36,"target":34962},{"buffer":0,"byteOffset":36,"byteLength":36,"target":34962},{"buffer":0,"byteOffset":72,"byteLength":12,"target":34963},{"buffer":0,"byteOffset":84,"byteLength":36,"target":34962}],"accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},{"bufferView":1,"componentType":5126,"count":3,"type":"VEC3"},{"bufferView":2,"componentType":5125,"count":3,"type":"SCALAR"},{"bufferView":3,"componentType":5126,"count":3,"type":"VEC3"}]}"""
    val raw=json.encodeToByteArray()
    val padded=raw.size+(4-raw.size%4)%4
    val bytes=ByteArray(28+padded+120)
    fun put(at:Int,value:Int) { for(k in 0..3) bytes[at+k]=(value ushr (k*8)).toByte() }
    put(0,0x46546c67);put(4,2);put(8,bytes.size);put(12,padded);put(16,0x4e4f534a)
    bytes.fill(32,20,20+padded);raw.copyInto(bytes,20)
    put(20+padded,120);put(24+padded,0x004e4942)
    val start=28+padded
    val words=intArrayOf(0,0,0,0x3f800000,0,0,0,0x3f800000,0,
        0,0,0x3f800000,0,0,0x3f800000,0,0,0x3f800000,0,1,2,
        0x3f800000,0,0,0,0x3f800000,0,0,0,0x3f800000)
    words.forEachIndexed{i,value->put(start+i*4,value)}
    return bytes
}

/** A complete, valid EER1 result holding only the unrigged triangle. */
internal fun triangleResultBytes():ByteArray {
    val glb=triangleGlbBytes()
    val out=ArrayList<Byte>()
    fun int(value:Int) { for(shift in 24 downTo 0 step 8) out.add((value ushr shift).toByte()) }
    fun float(value:Float)=int(value.toBits())
    val payload=ArrayList<Byte>()
    fun pInt(value:Int) { for(shift in 24 downTo 0 step 8) payload.add((value ushr shift).toByte()) }
    val mesh=triangleMesh()
    pInt(mesh.vertices.size)
    for(v in mesh.vertices) { pInt(v.x.toBits());pInt(v.y.toBits());pInt(v.z.toBits()) }
    for(c in mesh.colors) { pInt(c.x.toBits());pInt(c.y.toBits());pInt(c.z.toBits()) }
    pInt(mesh.indices.size);mesh.indices.forEach { pInt(it) }
    payload.add(0);payload.add(0)          // no rig, no atlas
    pInt(glb.size);glb.forEach { payload.add(it) }
    int(0x45455231);int(1);int(0)
    int(0);int(payload.size)               // 64-bit length
    out.addAll(payload)
    return out.toByteArray()
}

internal fun solid(name:String,argb:Int=0xff808080.toInt())=ViewImage(name,IntArray(IMAGE_SIZE*IMAGE_SIZE){argb})
