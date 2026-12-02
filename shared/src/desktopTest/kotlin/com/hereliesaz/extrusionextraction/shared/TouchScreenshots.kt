package com.hereliesaz.extrusionextraction.shared

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.math.*
import kotlin.test.Test
import org.junit.Assume

/** Renders the real app at phone and tablet sizes to PNG for before/after comparison.
 * Off unless EE_SCREENS=<dir> is set (EE_SCREENS_TAG names the run): `EE_SCREENS=/out ./gradlew :shared:desktopTest --tests '*TouchScreenshots'`.
 * Also reports whether Begin and Generate are on screen from a cold start (they always should be: there is no scrolling sheet).
 */
@OptIn(ExperimentalTestApi::class)
class TouchScreenshots {
    private fun photo(name:String,hue:Int):ViewImage {
        val px=IntArray(IMAGE_SIZE*IMAGE_SIZE) { i ->
            val x=i%IMAGE_SIZE-IMAGE_SIZE/2;val y=i/IMAGE_SIZE-IMAGE_SIZE/2
            if(x*x+y*y<190*190) { val s=1f-sqrt((x*x+y*y).toFloat())/260f
                val c=((hue+(x+y)/6) and 0xff)
                0xff000000.toInt() or ((c*s).toInt() shl 16) or (((255-c)*s).toInt() shl 8) or (140*s).toInt() }
            else 0xff1c1f22.toInt()
        }
        return ViewImage(name,px)
    }

    private fun sphere():GeneratedModel {
        val rings=24;val sectors=36
        val v=ArrayList<Vec3>();val c=ArrayList<Vec3>()
        for(r in 0..rings) for(s in 0..sectors) {
            val a=PI*r/rings;val b=2*PI*s/sectors
            val p=Vec3((sin(a)*cos(b)).toFloat(),cos(a).toFloat(),(sin(a)*sin(b)).toFloat())
            v+=Vec3(p.x*(1f+.12f*sin(5f*p.y)),p.y*1.3f,p.z);val t=.45f+.4f*p.y
            c+=Vec3(t,t*.9f,t*.8f)
        }
        val idx=ArrayList<Int>()
        for(r in 0 until rings) for(s in 0 until sectors) {
            val a=r*(sectors+1)+s;val b=a+sectors+1
            idx+=listOf(a,b,a+1,a+1,b,b+1)
        }
        return GeneratedModel(Mesh(v,c,idx.toIntArray()),null,null,ByteArray(8))
    }

    private fun toBitmap(argb:IntArray,w:Int,h:Int):ImageBitmap = ImageBitmap(w,h).also { b ->
        val sk=b.asSkiaBitmap();sk.installPixels(sk.imageInfo,
            ByteArray(w*h*4).also { out -> argb.forEachIndexed { i,p ->
                out[i*4]=p.toByte();out[i*4+1]=(p shr 8).toByte();out[i*4+2]=(p shr 16).toByte();out[i*4+3]=(p ushr 24).toByte() } },w*4)
    }

    private fun capture(dir:File,name:String,image:ImageBitmap) {
        val data=Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!
        File(dir,"$name.png").writeBytes(data.bytes)
    }

    private fun scene(dir:File,tag:String,device:String,widthDp:Int,heightDp:Int,generated:Boolean) {
        val photos=listOf(photo("front",20),photo("left",80),photo("back",150),photo("right",210))
        val model=sphere()
        runDesktopComposeUiTest(width=widthDp*2,height=heightDp*2) {
            setContent {
              androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides Density(2f)) {
                App(modelInstalled={true},selectModel={_,_->},download={},segmentationInstalled={true},downloadForeground={},
                    selectForeground={_,_->},learnedAvailable={false},learnedRuntimeIssue={null},learnedInstalled={false},
                    downloadLearned={},selectLearned={_,_->},selectImages={ done -> done(Result.success(photos)) },
                    save={_,_->},saveColabJob={_,_->},importColabResult={},openColab={error("no browser")},authorizeColab={},
                    bitmap={ v -> toBitmap(v.argb,IMAGE_SIZE,IMAGE_SIZE) },
                    decodeTexture={ IntArray(0) },desktop=true,
                    generate={ _,_,_,_ -> ReconstructionSession(model,{ _,_ -> model }) },reshape={ m,_ -> m },
                    deviceFrame={ argb,w,h -> toBitmap(argb,w,h) })
              }
            }
            waitForIdle()
            fun reachable(label:String)=onAllNodes(hasText(label,substring=true) and hasClickAction()).fetchSemanticsNodes()
                .isNotEmpty() && runCatching { onAllNodes(hasText(label,substring=true) and hasClickAction())[0].assertIsDisplayed() }.isSuccess
            println("SHOT $tag $device cold: Begin visible=${reachable("Begin")}")
            capture(dir,"$tag-$device-1-cold",onRoot().captureToImage())
            onAllNodes(hasText("Begin") and hasClickAction())[0].performClick()
            waitForIdle()
            println("SHOT $tag $device with photos: Generate visible=${reachable("Generate")}")
            capture(dir,"$tag-$device-2-photos",onRoot().captureToImage())
            if(generated) {
                onAllNodes(hasText("Generate") and hasClickAction())[0].performClick()
                waitUntil(timeoutMillis=20_000) { onAllNodesWithContentDescription("3D model").fetchSemanticsNodes().isNotEmpty() }
                waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                capture(dir,"$tag-$device-3-model",onRoot().captureToImage())
                onAllNodes(hasContentDescription("Menu") and hasClickAction())[0].performClick()
                waitForIdle(); mainClock.advanceTimeBy(600); waitForIdle()
                capture(dir,"$tag-$device-4-menu",onRoot().captureToImage())
            }
        }
    }

    /** Reported as SKIPPED (a JUnit assumption) unless `EE_SCREENS=<dir>` is set; the Gradle test task then runs it uncached. */
    @Test fun render() {
        val configured=System.getenv("EE_SCREENS")
        Assume.assumeTrue("Skipped: set EE_SCREENS=<output dir> to render screenshots (see this class's KDoc)",configured!=null)
        val out=configured!!
        val dir=File(out).also { it.mkdirs() }
        val tag=System.getenv("EE_SCREENS_TAG") ?: "after"
        scene(dir,tag,"phone",412,892,true)
        scene(dir,tag,"tablet",1280,800,true)
    }
}
