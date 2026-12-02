package com.hereliesaz.extrusionextraction.shared

import kotlin.math.abs
import kotlin.test.*

class ModelPreviewTest {
    private val red=Vec3(1f,0f,0f)
    private fun triangle(color:Vec3=red,rig:Rig?=null,atlas:TextureAtlas?=null) =
        GeneratedModel(Mesh(listOf(Vec3(-1f,-1f,0f),Vec3(1f,-1f,0f),Vec3(0f,1f,0f)),List(3){ color },intArrayOf(0,1,2)),rig,atlas,byteArrayOf())
    private fun r(p:Int)=(p shr 16) and 255
    private fun g(p:Int)=(p shr 8) and 255
    private fun b(p:Int)=p and 255
    /** A pixel belongs to the (red) model, not the grey stage. */
    private fun isModel(p:Int)=r(p)-g(p)>20

    private fun render(m:GeneratedModel,w:Int=IMAGE_SIZE,h:Int=w,ss:Int=1,view:ViewTransform=ViewTransform(),colour:Boolean=true,wire:Boolean=false,skeleton:Boolean=false,
                       texture:IntArray?=null,relief:IntArray?=null) =
        renderLitPreview(m,texture,relief,0f,0f,colour,wire,skeleton,view,w,h,ss)

    @Test fun colourIsAnOptInAndTheStageIsMonochrome() {
        val frame=render(triangle())
        val centre=frame.argb[(IMAGE_SIZE/2)*IMAGE_SIZE+IMAGE_SIZE/2]
        assertTrue(isModel(centre),"vertex colour shows when colour is on")
        val mono=render(triangle(),colour=false)
        val m=mono.argb[(IMAGE_SIZE/2)*IMAGE_SIZE+IMAGE_SIZE/2]
        assertTrue(r(m)==g(m) && g(m)==b(m),"colour off reduces the albedo to luminance: $m")
        assertTrue(frame.argb.all { p -> isModel(p) || (r(p)==g(p) && g(p)==b(p)) },"nothing but the model has a hue")
    }

    @Test fun wireAndSkeletonAreIndependentLayers() {
        val rig=Rig(listOf(Joint("root",-1,Vec3(0f,0f,0f))),IntArray(12),FloatArray(12))
        val model=triangle(rig=rig)
        val plain=render(model).argb
        assertFalse(plain.contains(PreviewInk.WIRE)); assertFalse(plain.contains(PreviewInk.RIG))
        assertTrue(render(model,wire=true).argb.contains(PreviewInk.WIRE))
        assertFalse(render(model,wire=true).argb.contains(PreviewInk.RIG))
        assertTrue(render(model,skeleton=true).argb.contains(PreviewInk.RIG))
        assertFalse(render(model,skeleton=true).argb.contains(PreviewInk.WIRE))
    }

    @Test fun anAtlasIsSampledAndOverridesVertexColour() {
        val atlas=TextureAtlas(floatArrayOf(0f,0f,1f,0f,.5f,1f),byteArrayOf(),2)
        val blue=0xff0000ff.toInt()
        val p=render(triangle(color=red,atlas=atlas),texture=IntArray(4){ blue }).argb[(IMAGE_SIZE/2)*IMAGE_SIZE+IMAGE_SIZE/2]
        assertTrue(b(p)>r(p)*2,"the texture, not the vertex colour, is drawn: $p")
    }

    private fun coverage(frame:PreviewFrame):Pair<Int,Rect> {
        var count=0;var x0=Int.MAX_VALUE;var x1=-1;var y0=Int.MAX_VALUE;var y1=-1
        for(y in 0 until frame.height) for(x in 0 until frame.width) if(isModel(frame.argb[y*frame.width+x])) {
            count++;x0=minOf(x0,x);x1=maxOf(x1,x);y0=minOf(y0,y);y1=maxOf(y1,y)
        }
        return count to Rect(x0,y0,x1,y1)
    }
    private data class Rect(val x0:Int,val y0:Int,val x1:Int,val y1:Int) { val cx get()=(x0+x1)/2f }

    @Test fun zoomMagnifiesAndPanMovesTheModel() {
        val (rest,restBox)=coverage(render(triangle()))
        val (zoomed,_)=coverage(render(triangle(),view=ViewTransform(2f)))
        assertTrue(zoomed>rest*3,"2x zoom covers about 4x the pixels: $rest -> $zoomed")
        val (_,moved)=coverage(render(triangle(),view=ViewTransform(2f,.5f,0f)))
        assertTrue(moved.cx>restBox.cx+IMAGE_SIZE*.2f,"positive pan moves the model right: ${restBox.cx} -> ${moved.cx}")
    }

    @Test fun theStageTakesAnyShapeAndTheModelStaysWhole() {
        for((w,h) in listOf(300 to 180,180 to 300,1000 to 400)) {
            val frame=render(triangle(),w,h)
            assertEquals(w,frame.width); assertEquals(h,frame.height); assertEquals(w*h,frame.argb.size)
            val (count,box)=coverage(frame)
            assertTrue(count>0)
            assertTrue(box.x0>0 && box.y0>0 && box.x1<w-1 && box.y1<h-1,"the model never touches the edge of a ${w}x$h stage: $box")
            assertTrue(abs(box.cx-w/2f)<w*.05f,"and is centred: ${box.cx} in $w")
        }
    }

    @Test fun theModelFillsAboutAThirdToAHalfOfTheShorterSide() {
        val (_,box)=coverage(render(triangle(),400,400))
        val height=box.y1-box.y0
        assertTrue(height in 120..320,"framed against the shorter side: $height of 400")
    }

    @Test fun supersamplingKeepsTheSizeAndTheSilhouette() {
        val one=coverage(render(triangle(),240,160,1)).first
        val two=render(triangle(),240,160,2)
        assertEquals(240,two.width); assertEquals(160,two.height)
        val s=coverage(two).first
        assertTrue(abs(s-one)<one*.1f,"same silhouette within 10%: $one vs $s")
    }

    /** A quad facing the viewer with a UV layout, to see what a normal map does to the light. */
    private val quad=Mesh(listOf(Vec3(-1f,-1f,0f),Vec3(1f,-1f,0f),Vec3(1f,1f,0f),Vec3(-1f,1f,0f)),List(4){ Vec3(.8f,.8f,.8f) },intArrayOf(0,1,2,0,2,3))
    private val quadAtlas=TextureAtlas(floatArrayOf(0f,0f,1f,0f,1f,1f, 0f,0f,1f,1f,0f,1f),byteArrayOf(),2)
    private fun centre(map:IntArray?):Int {
        val m=GeneratedModel(quad,null,quadAtlas,byteArrayOf())
        val tex=IntArray(4){ 0xffcccccc.toInt() }
        val f=renderLitPreview(m,tex,map,0f,0f,true,false,false,ViewTransform(),200,200,1)
        return f.argb[100*200+100]
    }

    @Test fun aFlatNormalMapChangesNothing() {
        val flat=IntArray(4){ 0xff8080ff.toInt() }
        val without=centre(null); val with=centre(flat)
        for(shift in listOf(16,8,0)) assertTrue(abs(((without shr shift) and 255)-((with shr shift) and 255))<=3,"flat map must not move the shading: $without vs $with")
    }

    @Test fun aTiltedNormalMapChangesTheLightInAConsistentDirection() {
        val tiltRight=centre(IntArray(4){ 0xffff80a0.toInt() })
        val tiltLeft=centre(IntArray(4){ 0xff0080a0.toInt() })
        val flat=centre(IntArray(4){ 0xff8080ff.toInt() })
        assertTrue(abs(g(tiltRight)-g(flat))>6 || abs(g(tiltLeft)-g(flat))>6,"a tilted map must be visible in the shading")
        assertNotEquals(tiltRight,tiltLeft,"opposite tilts light differently")
    }
}
