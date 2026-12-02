package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The app follows the Conveyance standard through the convey library: a blocked act resists instead of going grey,
 * the wait is a deformation of the element rather than a spinner, a removal leaves its reversal in place, and nothing
 * narrates its own gestures.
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

    private fun image(name:String)=ViewImage(name,IntArray(IMAGE_SIZE*IMAGE_SIZE){0xff808080.toInt()})
    private val four=listOf("front","left","back","right").map(::image)
    private fun hero(label:String)=hasText(label) and hasClickAction()

    /** With nothing loaded the one act is Begin; it is live (never disabled), and it is the only act on the screen. */
    @Test fun emptyStageOffersOnlyBegin() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(emptyList()) } }
        onNode(hero("Begin")).assertIsEnabled()
        onAllNodes(hasText("Generate")).assertCountEquals(0)
        onAllNodes(hasText("Export")).assertCountEquals(0)
        onAllNodes(hasContentDescription("Rig")).assertCountEquals(0)
        onAllNodes(hasContentDescription("Surface")).assertCountEquals(0)
    }

    /** Begin adds the photographs, and the same Hero becomes Generate: one act that follows the state of the work. */
    @Test fun beginBecomesGenerateOnceThereAreFourPhotographs() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(four) } }
        onNode(hero("Begin")).performClick(); waitForIdle()
        onNode(hero("Generate")).assertIsEnabled()
        onAllNodes(hasText("Begin")).assertCountEquals(0)
    }

    /** Short of four, the Hero says how many are missing and pressing it adds more. */
    @Test fun heroSaysHowManyPhotographsAreMissing() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(four.take(3)) } }
        onNode(hero("Begin")).performClick(); waitForIdle()
        onNode(hero("Add 1 more")).assertIsEnabled()
        assertEquals(0,generated,"Generate must not run with too few photographs")
    }

    private fun frame(index:Int)=hasContentDescription("Reference ${index+1} of",substring=true)
    private fun custom(node:SemanticsNode,label:String)=node.config[SemanticsActions.CustomActions].first { it.label==label }

    /** A removed photo leaves a tappable residue in place (no confirm dialog, no status-line undo); tapping restores it. */
    @Test fun removedPhotoLeavesAReversibleResidueInPlace() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(four) } }
        onNode(hero("Begin")).performClick(); waitForIdle()
        val node=onAllNodes(frame(0))[0].fetchSemanticsNode()
        runOnUiThread { custom(node,"Remove").action() }; waitForIdle()
        onAllNodes(hasContentDescription("Reference ",substring=true) and hasContentDescription(" of ",substring=true)).assertCountEquals(3)
        val residue=onNode(hasContentDescription("Restore front"))
        residue.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        residue.performClick(); waitForIdle()
        onAllNodes(hasContentDescription("Restore front")).assertCountEquals(0)
        onNode(hero("Generate")).assertExists()
    }

    /** Left alone, the residue lets go and the removal stands. */
    @Test fun residueLetsGoAfterItsWindow() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(four) } }
        onNode(hero("Begin")).performClick(); waitForIdle()
        val node=onAllNodes(frame(0))[0].fetchSemanticsNode()
        runOnUiThread { custom(node,"Remove").action() }; waitForIdle()
        onAllNodes(hasContentDescription("Restore front")).assertCountEquals(1)
        mainClock.advanceTimeBy(REMOVAL_WINDOW_MILLIS+2_000); waitForIdle()
        onAllNodes(hasContentDescription("Restore front")).assertCountEquals(0)
        onNode(hero("Add 1 more")).assertExists()
    }

    /** Every frame can be moved and removed without a gesture: the actions are published for assistive tech. */
    @Test fun frameActionsArePublishedWithoutGestures() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(four) } }
        onNode(hero("Begin")).performClick(); waitForIdle()
        val labels=onAllNodes(frame(1))[0].fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertEquals(listOf("Move earlier","Move later","Remove"),labels)
        val first=onAllNodes(frame(0))[0].fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertEquals(listOf("Move later","Remove"),first,"the first frame cannot move earlier")
    }

    private val root=File("src/commonMain/kotlin/com/hereliesaz/extrusionextraction/shared")
    /** Every file that draws the app. A new composable file is added here or the conformance tests below miss it. */
    private val uiFiles get()=listOf(File(root,"App.kt"))+File(root,"ui").listFiles { f -> f.extension=="kt" }!!.sorted()

    /** Spinners, progress bars and dialogs are replaced by deformation and in-place reversal; narrated gestures are gone. */
    @Test fun sourceHasNoSpinnersDialogsOrNarratedGestures() {
        val banned=Regex("""(CircularProgressIndicator|LinearProgressIndicator|AlertDialog|Snackbar|pinch zooms|double-tap resets|drag rotates)""")
        val offenders=uiFiles.flatMap { f -> f.readLines().withIndex().filter { banned.containsMatchIn(it.value) }.map { "${f.name}:${it.index+1}: ${it.value.trim()}" } }
        assertEquals(emptyList(),offenders)
    }

    /** Nothing is ever disabled: a control either answers, escorts, or is not drawn. */
    @Test fun noControlIsEverDisabled() {
        val offenders=uiFiles.flatMap { f -> f.readLines().withIndex()
            .filter { Regex("""\benabled\s*=\s*(?!true\b)""").containsMatchIn(it.value) && "BackHandler(" !in it.value }
            .map { "${f.name}:${it.index+1}: ${it.value.trim()}" } }
        assertEquals(emptyList(),offenders)
    }

    /** A control for something that does not exist is not drawn: no model means no Surface slider, no rig, no layers. */
    @Test fun inapplicableControlsAreAbsent() = runComposeUiTest {
        setContent { Box(Modifier.size(412.dp,892.dp)) { TestApp(emptyList()) } }
        onAllNodes(hasContentDescription("Surface")).assertCountEquals(0)
        onAllNodes(hasContentDescription("Rig")).assertCountEquals(0)
        onAllNodes(hasContentDescription("Colour")).assertCountEquals(0)
        onAllNodes(hasContentDescription("Wireframe")).assertCountEquals(0)
    }

    /** Motion is a declared grammar meaning, never a raw spec: the only place a spec is written is the grammar itself. */
    @Test fun motionComesFromTheGrammar() {
        val raw=Regex("""(?<![A-Za-z.])(spring|tween|keyframes|snap|infiniteRepeatable)\(""")
        val implicit=Regex("""\b(animate[A-Za-z]*AsState|rememberInfiniteTransition|AnimatedVisibility|Crossfade|animateContentSize)\b""")
        val offenders=uiFiles.filter { it.name!="Theme.kt" }.flatMap { f -> f.readLines().withIndex()
            .filter { (raw.containsMatchIn(it.value) || implicit.containsMatchIn(it.value)) && !it.value.trimStart().startsWith("import") && !it.value.trimStart().startsWith("*") }
            .map { "${f.name}:${it.index+1}: ${it.value.trim()}" } }
        assertEquals(emptyList(),offenders)
    }

    /** Every meaning the app asks the grammar for is one it declares (the grammar errors on an unknown name at runtime). */
    @Test fun everyRequestedMeaningIsDeclared() {
        val asked=uiFiles.flatMap { f -> Regex("""EeMotion\.([A-Z_]+)""").findAll(f.readText()).map { it.groupValues[1] }.toList() }.toSet()
        val declared=EeMotion::class.java.declaredFields.map { it.name }.toSet()
        assertTrue(declared.containsAll(asked),"undeclared: ${asked-declared}")
        assertEquals(8,EeMotion.vocabulary.size)
        assertEquals(EeMotion.vocabulary.size,EeMotion.vocabulary.toSet().size)
    }

    /** The headline acts are convey offers; exactly one Hero is declared (a second makes convey throw on desktop). */
    @Test fun headlineActsAreConveyOffersWithOneHero() {
        val all=uiFiles.flatMap { it.readLines() }.filter { !it.trimStart().startsWith("*") && !it.trimStart().startsWith("//") }.joinToString("\n")
        assertEquals(1,Regex("""ConveyWeight\.Hero""").findAll(all).count(),"exactly one Hero")
        assertTrue("ConveyMigration(" in File(root,"App.kt").readText(),"the Hero migrates from empty to corner")
        assertTrue("EeTheme" in File(root,"App.kt").readText(),"the surface must be inside the app theme, which installs ConveySystem")
    }

    /** The app's own design tokens are used: no raw hex colour literal outside the palette. */
    @Test fun noColourLiteralsOutsideThePalette() {
        val offenders=uiFiles.filter { it.name!="Theme.kt" }.flatMap { f -> f.readLines().withIndex()
            .filter { Regex("""Color\(0x""").containsMatchIn(it.value) }.map { "${f.name}:${it.index+1}: ${it.value.trim()}" } }
        assertEquals(emptyList(),offenders)
    }
}
