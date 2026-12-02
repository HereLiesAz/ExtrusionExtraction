package com.hereliesaz.extrusionextraction.shared

import kotlin.test.*

class ModelPreviewTest {
    @Test fun textureWireAndSkeletonAreIndependentLayers() {
        val mesh=Mesh(listOf(Vec3(-1f,-1f,0f),Vec3(1f,-1f,0f),Vec3(0f,1f,0f)),
            List(3){Vec3(0f,0f,1f)},intArrayOf(0,1,2))
        val atlas=TextureAtlas(floatArrayOf(0f,0f,1f,0f,.5f,1f),byteArrayOf(),2)
        val rig=Rig(listOf(Joint("root",-1,Vec3(0f,0f,0f))),IntArray(12),FloatArray(12))
        val model=GeneratedModel(mesh,rig,atlas,byteArrayOf())
        val red=0xffff0000.toInt()
        val texture=IntArray(4){red}
        fun render(t:Boolean,w:Boolean,s:Boolean)=renderModelPreview(model,texture,0f,0f,t,w,s).argb
        val center=(IMAGE_SIZE/2)*IMAGE_SIZE+IMAGE_SIZE/2
        assertEquals(red,render(true,false,false)[center])
        assertEquals(0xffa3a9af.toInt(),render(false,false,false)[center])
        assertEquals(0xffffb74d.toInt(),render(true,false,true)[center])
        val combined=render(true,true,true)
        assertTrue(combined.contains(red))
        assertTrue(combined.contains(0xff86e1d2.toInt()))
        assertTrue(combined.contains(0xffffb74d.toInt()))
        assertFalse(render(false,true,false).contains(red))
    }

    @Test fun zoomMagnifiesAndPanMovesTheModel() {
        val mesh=Mesh(listOf(Vec3(-1f,-1f,0f),Vec3(1f,-1f,0f),Vec3(0f,1f,0f)),
            List(3){Vec3(0f,0f,1f)},intArrayOf(0,1,2))
        val model=GeneratedModel(mesh,null,null,byteArrayOf())
        val background=0xff202428.toInt()
        fun covered(v:ViewTransform):Pair<Int,Float> {
            val px=renderModelPreview(model,null,0f,0f,false,false,false,v).argb
            val on=px.indices.filter { px[it]!=background }
            return on.size to on.map{it%IMAGE_SIZE}.average().toFloat()
        }
        val (rest,restX)=covered(ViewTransform())
        val (zoomed,_)=covered(ViewTransform(2f))
        assertTrue(zoomed>rest*3,"2x zoom covers about 4x the pixels: $rest -> $zoomed")
        val (_,movedX)=covered(ViewTransform(2f,.5f,0f))
        assertTrue(movedX>restX+IMAGE_SIZE*.3f,"positive pan moves the model right: $restX -> $movedX")
    }
}
