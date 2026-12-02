package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The app follows the Conveyance standard through the convey library: a blocked act resists and escorts instead of
 * going grey, the wait is a deformation of the element rather than a spinner, and nothing narrates its own gestures.
 */
@OptIn(ExperimentalTestApi::class)
class ConveyanceTest {
    private var generated=0

    @Composable
    private fun TestApp(images:List<ViewImage>) = App(
        modelInstalled={true},selectModel={_,_->},download={},segmentationInstalled={true},downloadForeground={},
        selectForeground={_,_->},learnedAvailable={true},learnedRuntimeIssue={null},learnedInstalled={true},
        downloadLearned={},selectLearned={_,_->},selectImages={ done -> done(Result.success(images)) },
        save={_,_->},saveColabJob={_,_->},importColabResult={},openColab={error("no browser")},authorizeColab={},
        bitmap={ ImageBitmap(8,8) },decodeTexture={ IntArray(0) },desktop=true,
        generate={ _,_,_,_ -> generated++;error("not reached in these tests") },reshape={ model,_ -> model })

    private val sheetHandle=SemanticsMatcher("sheet handle") { it.config.getOrNull(SemanticsActions.OnClick)?.label=="Expand or collapse panel" }

    /** Generate with too few photos must not run; it escorts to Add and opens the sheet if it was collapsed. */
    @Test fun blockedGenerateEscortsToAddInsteadOfDoingNothing() = runComposeUiTest {
        generated=0
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(emptyList()) } }
        onNode(sheetHandle).performClick(); waitForIdle()                       // collapse to the peek
        onNode(hasText("Add (0/",substring=true)).assertIsNotDisplayed()
        onNode(hasText("Generate") and hasClickAction()).performClick()
        waitUntil(timeoutMillis=5_000) { onAllNodes(hasText("Add (0/",substring=true) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        onNode(hasText("Add (0/",substring=true)).assertIsDisplayed()
        assertEquals(0,generated,"a blocked Generate must not run")
    }

    /** Export has no model to save; it escorts to Generate, the act that produces one. */
    @Test fun exportWithoutModelEscortsToGenerate() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(emptyList()) } }
        onNode(hasText("Export GLB") and hasClickAction()).performClick()
        waitUntil(timeoutMillis=5_000) { onAllNodes(hasText("Generate") and isFocused()).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Neither blocked act is rendered disabled: both stay live and answer to a press. */
    @Test fun blockedActsAreNeverDisabled() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(emptyList()) } }
        onNode(hasText("Generate") and hasClickAction()).assertIsEnabled()
        onNode(hasText("Export GLB") and hasClickAction()).assertIsEnabled()
    }

    private fun image(name:String)=ViewImage(name,IntArray(IMAGE_SIZE*IMAGE_SIZE){0xff808080.toInt()})
    private val removeFront=SemanticsMatcher("remove front") { it.config.getOrNull(SemanticsActions.OnClick)?.label=="Remove front" }

    /** A removed photo collapses in place into a tappable residue (no confirm dialog, no status-line undo); tapping restores it. */
    @Test fun removedPhotoLeavesAReversibleResidueInPlace() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(listOf("front","left","back","right").map(::image)) } }
        onNode(hasText("Add (0/",substring=true) and hasClickAction()).performScrollTo().performClick(); waitForIdle()
        onNode(removeFront).performScrollTo().performClick(); waitForIdle()
        onNode(hasText("Add (3/",substring=true)).assertExists()
        val residue=onNode(hasContentDescription("Restore front"))
        residue.performScrollTo().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        residue.performClick(); waitForIdle()
        onNode(hasText("Add (4/",substring=true)).assertExists()
        onAllNodes(hasContentDescription("Restore front")).assertCountEquals(0)
    }

    /** Left alone, the residue lets go and the removal stands. */
    @Test fun residueLetsGoAfterItsWindow() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(listOf("front","left","back","right").map(::image)) } }
        onNode(hasText("Add (0/",substring=true) and hasClickAction()).performScrollTo().performClick(); waitForIdle()
        onNode(removeFront).performScrollTo().performClick(); waitForIdle()
        onAllNodes(hasContentDescription("Restore front")).assertCountEquals(1)
        mainClock.advanceTimeBy(6_000); waitForIdle()
        onAllNodes(hasContentDescription("Restore front")).assertCountEquals(0)
        onNode(hasText("Add (3/",substring=true)).assertExists()
    }

    /** Spinners, progress bars and dialogs are replaced by deformation and in-place reversal; narrated gestures are gone. */
    @Test fun sourceHasNoSpinnersDialogsOrNarratedGestures() {
        val root=File("src/commonMain/kotlin/com/hereliesaz/extrusionextraction/shared")
        val banned=Regex("""(CircularProgressIndicator|LinearProgressIndicator|AlertDialog|Snackbar|pinch zooms|double-tap resets|drag rotates)""")
        val offenders=listOf(File(root,"App.kt"),File(root,"ui/PhotoStrip.kt"),File(root,"ui/Preview.kt"),File(root,"ui/DetentSheet.kt"))
            .flatMap { f -> f.readLines().withIndex().filter { banned.containsMatchIn(it.value) }.map { "${f.name}:${it.index+1}: ${it.value.trim()}" } }
        assertEquals(emptyList(),offenders)
    }

    /** Nothing is ever disabled: a control either answers, escorts, or is not drawn. */
    @Test fun noControlIsEverDisabled() {
        val root=File("src/commonMain/kotlin/com/hereliesaz/extrusionextraction/shared")
        val offenders=listOf("App.kt","ui/Touch.kt","ui/Act.kt","ui/PhotoStrip.kt").map { File(root,it) }
            .flatMap { f -> f.readLines().withIndex()
                .filter { Regex("""\benabled\s*=""").containsMatchIn(it.value) }
                .map { "${f.name}:${it.index+1}: ${it.value.trim()}" } }
        assertEquals(emptyList(),offenders)
    }

    /** Export Colab job needs reference photos; with none it escorts to Add instead of exporting. */
    @Test fun gatedColabExportEscortsToAdd() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(emptyList()) } }
        onNode(hasText("Advanced",substring=true) and hasClickAction()).performScrollTo().performClick(); waitForIdle()
        val export=onNode(hasText("Export Colab job") and hasClickAction())
        export.performScrollTo().assertIsEnabled().performClick()
        waitUntil(timeoutMillis=5_000) { onAllNodes(hasText("Add (0/",substring=true) and isFocused()).fetchSemanticsNodes().isNotEmpty() }
    }

    /** A control for something that does not exist is not drawn: no model means no Surface slider, no rig, no Rig chip. */
    @Test fun inapplicableControlsAreAbsent() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(emptyList()) } }
        onAllNodes(hasText("Surface")).assertCountEquals(0)
        onAllNodes(hasText("Rig")).assertCountEquals(0)
        onAllNodes(hasText("Play") or hasText("Pause")).assertCountEquals(0)
    }

    /** The sheet's motion is a declared grammar meaning, not a raw spring. */
    @Test fun sheetMotionComesFromTheGrammar() {
        val sheet=File("src/commonMain/kotlin/com/hereliesaz/extrusionextraction/shared/ui/DetentSheet.kt").readText()
        assertTrue("LocalConveyGrammar.current[\"reveal\"]" in sheet)
        assertEquals(0,Regex("""\b(spring|tween)\(""").findAll(sheet).count(),"raw animation spec in DetentSheet")
    }

    /** Every source file that composes the app surface: App.kt plus everything under ui/, so moving a composable between them
     * (or adding a file) cannot hide a second Hero. Comments are dropped so documentation may mention the names. */
    private fun appSurfaceSources():List<Pair<String,String>> {
        val root=File("src/commonMain/kotlin/com/hereliesaz/extrusionextraction/shared")
        val files=listOf(File(root,"App.kt"))+File(root,"ui").walkTopDown().filter { it.isFile && it.extension=="kt" }.sortedBy { it.path }
        assertTrue(files.all { it.isFile },"missing source file in ${files.filterNot { it.isFile }}")
        return files.map { f ->
            f.name to f.readLines().filterNot { it.trim().let { l -> l.startsWith("*") || l.startsWith("/*") } }
                .joinToString("\n") { it.substringBefore("//") }
        }
    }

    /** The headline acts are convey offers, and exactly one Hero is declared app-wide (a second makes convey throw on desktop). */
    @Test fun headlineActsAreConveyOffersWithOneHero() {
        val sources=appSurfaceSources()
        val all=sources.joinToString("\n") { it.second }
        assertTrue(Regex("""ConveyOffer\(purpose=""").findAll(all).count()>=2,"Generate and Export must be ConveyOffer")
        val heroes=sources.flatMap { (name,text) -> Regex("""ConveyWeight\.Hero""").findAll(text).map { name } }
        assertEquals(1,heroes.size,"exactly one Hero across App.kt and ui/, found in $heroes")
        assertTrue("ConveySystem {" in all,"the surface must be inside ConveySystem")
    }
}
