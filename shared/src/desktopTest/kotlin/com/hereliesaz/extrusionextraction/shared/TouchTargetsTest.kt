package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every interactive node, with references loaded, a generated model showing and Advanced open, must be at least
 * 48dp in both dimensions on a phone-sized and a tablet-sized window. The Colab pairing controls that only appear
 * after Google authorization are not composed here; they use the same wrappers, which the source guard enforces.
 */
@OptIn(ExperimentalTestApi::class)
class TouchTargetsTest {
    private fun image(name:String)=ViewImage(name,IntArray(IMAGE_SIZE*IMAGE_SIZE){0xff808080.toInt()})

    @Composable
    private fun TestApp(images:List<ViewImage>) = App(
        modelInstalled={true},selectModel={_,_->},download={},segmentationInstalled={true},downloadForeground={},
        selectForeground={_,_->},learnedAvailable={true},learnedRuntimeIssue={null},learnedInstalled={true},
        downloadLearned={},selectLearned={_,_->},selectImages={ done -> done(Result.success(images)) },
        save={_,_->},saveColabJob={_,_->},importColabResult={},openColab={error("no browser")},authorizeColab={},
        bitmap={ ImageBitmap(8,8) },decodeTexture={ IntArray(0) },desktop=true,
        generate={ _,_,_,_ -> ReconstructionSession(triangle,{ _,_ -> triangle }) },reshape={ model,_ -> model })

    private val triangle=GeneratedModel(Mesh(listOf(Vec3(-1f,-1f,0f),Vec3(1f,-1f,0f),Vec3(0f,1f,0f)),
        List(3){ Vec3(.5f,.5f,.5f) },intArrayOf(0,1,2)),null,null,ByteArray(8))

    private val interactive=SemanticsMatcher("interactive") {
        it.config.contains(SemanticsActions.OnClick) || it.config.contains(SemanticsActions.SetProgress) ||
            it.config.contains(SemanticsActions.SetText)
    }

    /** Interactive controls as (label, width dp, height dp). Semantics sizes are pixels, so they are divided by the
     * density the content was actually composed with; comparing raw pixels to 48dp is only right at density 1.0. */
    private fun measure(width:Int,height:Int):List<Triple<String,Float,Float>> {
        val found=mutableListOf<Triple<String,Float,Float>>()
        runComposeUiTest {
            var pixelsPerDp=0f
            setContent {
                pixelsPerDp=LocalDensity.current.density
                Box(Modifier.size(width.dp,height.dp)) { TestApp(listOf("front","left","back","right").map(::image)) }
            }
            onNode(hasText("Add (0/",substring=true) and hasClickAction()).performScrollTo().performClick()
            waitForIdle()
            onNode(hasText("Generate") and hasClickAction()).performClick()
            waitUntil(timeoutMillis=20_000) { onAllNodesWithContentDescription("Generated model").fetchSemanticsNodes().isNotEmpty() }
            // A generated model collapses the sheet to its peek; reopen it so the controls below can be scrolled to.
            val handle=SemanticsMatcher("sheet handle") { it.config.getOrNull(SemanticsActions.OnClick)?.label=="Expand or collapse panel" }
            if(onAllNodes(handle).fetchSemanticsNodes().isNotEmpty()) { onNode(handle).performClick();waitForIdle() }
            onNode(hasText("Advanced",substring=true) and hasClickAction()).performScrollTo().performClick()
            waitForIdle()
            fun describe(n:SemanticsNode):String =
                n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text }
                    ?: n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.joinToString()
                    ?: "#${n.id}"
            assertTrue(pixelsPerDp>0f,"the composition density was not captured")
            val count=onAllNodes(interactive).fetchSemanticsNodes().size
            for(i in 0 until count) {
                // Scroll each control into view first: clipped nodes report empty touch bounds.
                val target=onAllNodes(interactive)[i]
                runCatching { target.performScrollTo() }
                waitForIdle()
                val node=target.fetchSemanticsNode()
                // Touch bounds are the area Compose actually hit-tests, including the Material minimum expansion.
                // Clipped or disabled nodes can report empty bounds, so the laid-out size is the floor.
                val b=node.touchBoundsInRoot
                val w=if(b.isEmpty) node.size.width.toFloat() else minOf(b.width,node.size.width.toFloat())
                val h=if(b.isEmpty) node.size.height.toFloat() else minOf(b.height,node.size.height.toFloat())
                found+=Triple(describe(node),w/pixelsPerDp,h/pixelsPerDp)
            }
        }
        return found
    }

    @Test fun everyInteractiveControlIsAtLeast48dpOnPhoneAndTablet() {
        for((w,h) in listOf(412 to 892,1280 to 800)) {
            val nodes=measure(w,h)
            println("TOUCH $w x $h: ${nodes.size} interactive controls ${nodes.map { it.first }}")
            val small=nodes.filter { minOf(it.second,it.third)<48f-.5f }
            println("TOUCH $w x $h: below 48dp -> ${small.map { "${it.first} ${it.second}x${it.third}" }}")
            assertTrue(nodes.any { it.first=="Surface" } && nodes.any { it.first=="Texture" },"preview chips must be measured")
            assertTrue(nodes.none { it.first=="Rig" },"a model without a rig has no Rig chip")
            assertTrue(nodes.size>30,"expected the full control set, found ${nodes.size}")
            assertEquals(emptyList(),small,"controls under 48dp at ${w}x$h")
        }
    }

    /** Fails if a raw Material control sneaks back into the app screen instead of a Touch wrapper. */
    @Test fun appUsesTouchWrappersForEveryControl() {
        val root=File("src/commonMain/kotlin/com/hereliesaz/extrusionextraction/shared")
        val raw=Regex("""(?<![A-Za-z.])(Button|OutlinedButton|TextButton|FilterChip|Checkbox|Switch|Slider|IconButton)\(""")
        val offenders=listOf(File(root,"App.kt"),File(root,"ui/PhotoStrip.kt")).flatMap { f ->
            f.readLines().withIndex().filter { raw.containsMatchIn(it.value) }.map { "${f.name}:${it.index+1}: ${it.value.trim()}" }
        }
        assertEquals(emptyList(),offenders)
    }
}
