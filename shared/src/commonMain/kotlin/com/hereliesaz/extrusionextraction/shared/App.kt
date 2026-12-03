package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import compose.conveyance.foundation.ConveyGate
import compose.conveyance.foundation.ConveyMigration
import compose.conveyance.foundation.ConveyOfferPhase
import compose.conveyance.foundation.conveyGateLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

private const val NOTICE_MILLIS=4000L
private const val SAVE_QUIET_MILLIS=800L
/** Reference playback is capped at 3 Hz, the rate at which flashing stops being a hazard. */
private const val PLAY_FRAME_MILLIS=340L
private val WIDE=840.dp

/** Shared workspace; platform adapters provide document IO and bitmap conversion.
 *
 * The screen is a stage with one Hero act. Everything else is a position, a glyph or the menu: nothing here explains itself.
 * Optional trailing parameters let a platform opt in without changing existing call sites:
 * - [colabApi] shows the Google-authorized Colab path (off until its client ships).
 * - [store] keeps the workspace across a killed process.
 * - [deviceFrame] turns ARGB pixels of any size into an [ImageBitmap]; with it the stage renders at its own pixel size.
 * - [reducedMotion] replaces the sweep with a fade.
 * - [onWorking] tells the platform when a long job starts and stops, so it can keep the process alive.
 * - [metered] says whether the network is metered; the quiet background download is skipped if so.
 * - [controls] hands the platform the app's own acts (add, export, the Hero, accept dropped files) for menus, shortcuts and drag-and-drop.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun App(modelInstalled:()->Boolean, selectModel:((TransferProgress)->Unit,(Result<Unit>)->Unit)->Unit,
        download:suspend ((TransferProgress)->Unit)->Unit,
        segmentationInstalled:()->Boolean, downloadForeground:suspend ((TransferProgress)->Unit)->Unit,
        selectForeground:((TransferProgress)->Unit,(Result<Unit>)->Unit)->Unit,
        learnedAvailable:()->Boolean, learnedRuntimeIssue:()->String?, learnedInstalled:()->Boolean, downloadLearned:suspend ((TransferProgress)->Unit)->Unit,
        selectLearned:((TransferProgress)->Unit,(Result<Unit>)->Unit)->Unit,
        selectImages:((Result<List<ViewImage>>)->Unit)->Unit,
        save:(ByteArray,(Result<Unit>)->Unit)->Unit,
        saveColabJob:(ByteArray,(Result<Unit>)->Unit)->Unit,
        importColabResult:((Result<Map<RigMode,GeneratedModel>>)->Unit)->Unit,
        openColab:(ColabBrowserRequest)->ColabBrowserSurface,
        authorizeColab:((Result<ColabTransfer>)->Unit)->Unit,
        bitmap:(ViewImage)->ImageBitmap, decodeTexture:(ByteArray)->IntArray, desktop:Boolean,
        generate:suspend (List<ViewImage>,Int,Boolean,(String)->Unit)->ReconstructionSession,
        reshape:suspend (GeneratedModel,Float)->GeneratedModel,
        colabApi:Boolean=false, store:WorkspaceStore?=null,
        deviceFrame:((IntArray,Int,Int)->ImageBitmap)?=null, reducedMotion:Boolean=false,
        onWorking:(Boolean)->Unit={}, metered:()->Boolean={false},
        controls:(AppControls?)->Unit={}) {
    val scope=rememberCoroutineScope()
    val ws=remember {
        Workspace(scope,Platform(modelInstalled,selectModel,download,segmentationInstalled,downloadForeground,selectForeground,
            learnedAvailable,learnedRuntimeIssue,learnedInstalled,downloadLearned,selectLearned,selectImages,save,saveColabJob,
            importColabResult,openColab,authorizeColab,generate,reshape,onWorking,metered))
    }
    DisposableEffect(ws) { onDispose { ws.close() } }
    val clipboard=LocalClipboardManager.current

    DisposableEffect(ws,desktop) {
        controls(AppControls(add=ws::add,export={ if(ws.model!=null) ws.export() },primary={ ws.primary(desktop) },
            accept=ws::accept,acceptResult=ws::acceptColab,hasModel={ ws.model!=null }))
        onDispose { controls(null) }
    }

    // A killed process comes back to the same workspace, and every quiet moment after a change saves it.
    LaunchedEffect(ws,store) { store?.load()?.let(ws::restore) }
    if(store!=null) LaunchedEffect(ws,store) {
        snapshotFlow { ws.snapshot() }.collect { snapshot -> delay(SAVE_QUIET_MILLIS); store.save(snapshot) }
    }

    // Surface smoothing is applied to the raw mesh every time, never to an earlier result, so the slider is reversible.
    LaunchedEffect(ws.raw,ws.appliedSmoothing) {
        val source=ws.raw
        if(source==null || ws.appliedSmoothing==0f) { ws.shaped=null; ws.shaping=false; return@LaunchedEffect }
        ws.shaping=true
        try {
            val result=withContext(Dispatchers.Default) { reshape(source,ws.appliedSmoothing) }
            ws.shaped=source to result
        } catch(e:kotlinx.coroutines.CancellationException) { throw e
        } catch(e:Exception) { ws.notice="Smoothing failed."; ws.shaped=null
        } finally { ws.shaping=false }
    }
    LaunchedEffect(ws.images) {
        val current=ws.images
        ws.edgeFragments=withContext(Dispatchers.Default) {
            val context=currentCoroutineContext()
            current.associateWith { findEdgeFragments(it) { context.ensureActive() } }
        }
    }
    LaunchedEffect(ws.playing,ws.images) {
        while(ws.playing && ws.images.size>1) {
            ws.showMesh=false
            val index=ws.selected?.let { ws.images.indexOf(it) } ?: -1
            ws.selected=ws.images[(index+1)%ws.images.size]
            delay(PLAY_FRAME_MILLIS.milliseconds)
        }
    }
    LaunchedEffect(ws.notice) { if(ws.notice!=null) { delay(NOTICE_MILLIS.milliseconds); ws.notice=null } }
    // The model is the point: once there is one, the menu gets out of its way.
    LaunchedEffect(ws.model!=null) { if(ws.model!=null) ws.menuOpen=false }
    BackHandler(enabled=ws.menuOpen || (ws.model!=null && !ws.showMesh)) {
        if(ws.menuOpen) ws.menuOpen=false else ws.showMesh=true
    }

    // A blocked act is never greyed out: pressing it shakes and escorts the person to what unblocks it.
    val photosGate=remember { ConveyGate("photos") { ws.images.size>=VIEW_COUNT } }
    val modelGate=remember { ConveyGate("model") { ws.model!=null } }
    val mod=if(desktop) Key.CtrlLeft else Key.MetaLeft

    EeTheme { CompositionLocalProvider(LocalReducedMotion provides reducedMotion) { Surface(Modifier.fillMaxSize(),color=EeColor.Black) {
        BoxWithConstraints(Modifier.fillMaxSize().background(EeColor.Black)
            .onPreviewKeyEvent { e ->
                if(e.type!=KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val command=if(desktop) e.isCtrlPressed else e.isMetaPressed || e.isCtrlPressed
                when {
                    command && e.key==Key.O -> { ws.add();true }
                    command && e.key==Key.E -> { if(ws.model!=null) ws.export();true }
                    command && e.key==Key.Z -> { ws.undoRemove();true }
                    e.key==Key.Escape && ws.menuOpen -> { ws.menuOpen=false;true }
                    else -> false
                }
            }) {
            val wide=maxWidth>maxHeight && maxWidth>=WIDE
            Row(Modifier.fillMaxSize()) {
                // One call site for the stage: resizing or opening the menu never rebuilds it, so the camera and the strip keep their place.
                Stage(ws,photosGate,modelGate,bitmap,deviceFrame,decodeTexture,desktop,clipboard::setText,Modifier.weight(1f).fillMaxHeight())
                if(wide && ws.menuOpen) MenuPanel(ws,desktop,colabApi,{ ws.menuOpen=false },Modifier.width(EeSpace.inspector).fillMaxHeight())
            }
            if(!wide && ws.menuOpen) MenuPanel(ws,desktop,colabApi,{ ws.menuOpen=false },Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing))
        }
    } } }
}

@Composable
private fun Stage(ws:Workspace,photosGate:ConveyGate,modelGate:ConveyGate,bitmap:(ViewImage)->ImageBitmap,
                  deviceFrame:((IntArray,Int,Int)->ImageBitmap)?,decodeTexture:(ByteArray)->IntArray,desktop:Boolean,
                  copy:(AnnotatedString)->Unit,modifier:Modifier) {
    BoxWithConstraints(modifier.background(EeColor.Stage)) {
        val model=ws.model
        val selected=ws.selected ?: ws.images.firstOrNull()
        when {
            ws.showMesh && model!=null -> SurfacePreview(model,ws.texture,ws.wire,ws.skeleton,bitmap,deviceFrame,decodeTexture,
                "3D model",Modifier.fillMaxSize())
            selected!=null -> ReferenceViewer(selected,bitmap,"Reference ${selected.name}",Modifier.fillMaxSize())
            else -> {
                StageGrid(Modifier.fillMaxSize())
                Text(Copy.EMPTY,Modifier.align(Alignment.Center).padding(top=240.dp,start=EeSpace.gutter*2,end=EeSpace.gutter*2),
                    color=EeColor.Secondary,style=MaterialTheme.typography.bodySmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        if(ws.generating) StageWait(stageLabel(ws.stage))
        val failed=ws.failure
        if(failed!=null && ws.failedGeneration) StageFailure(failed.short,failed.detail,{ copy(AnnotatedString(it)) })

        // Chrome: the title, the layers, the menu. Insets apply here and not to the stage, which runs under the bars.
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal=EeSpace.tight),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start=EeSpace.tight)) {
                Text(Copy.TITLE,style=MaterialTheme.typography.titleSmall,color=EeColor.Text)
                if(ws.stale) Text(Copy.STALE.uppercase(),style=MaterialTheme.typography.labelSmall,color=EeColor.Secondary)
            }
            if(model!=null) {
                GlyphToggle(Glyph.MODEL,ws.showMesh,{ ws.showMesh=it;ws.playing=false },"Model")
                if(ws.showMesh) {
                    GlyphToggle(Glyph.TEXTURE,ws.texture,{ ws.texture=it },"Colour")
                    GlyphToggle(Glyph.WIRE,ws.wire,{ ws.wire=it },"Wireframe")
                    if(model.rig!=null) GlyphToggle(Glyph.RIG,ws.skeleton,{ ws.skeleton=it },Copy.RIG)
                }
            }
            GlyphButton(Glyph.MENU,ws::toggleMenu,Copy.MENU,badge=ws.session?.notes?.isNotEmpty()==true)
        }
        if(model!=null && ws.showMesh) Column(Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(end=EeSpace.tight),
            horizontalAlignment=Alignment.CenterHorizontally) {
            Text("SMOOTH",style=MaterialTheme.typography.labelSmall,color=EeColor.Secondary)
            VerticalTouchSlider(ws.smoothing,{ if(!ws.busy) ws.smoothing=it },-1f..1f,Copy.SURFACE,
                if(ws.smoothing>0f) "Smoother" else if(ws.smoothing<0f) "Sharper" else "Original",EeSpace.sliderRail,19,
                onFinished={ if(!ws.busy) ws.appliedSmoothing=ws.smoothing })
            Text("SHARP",style=MaterialTheme.typography.labelSmall,color=EeColor.Secondary)
        }

        // The bottom: what just happened, the rig, the photographs, and the one thing to do next.
        val compact=maxWidth-EeSpace.gutter*2
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(bottom=Touch.primary+EeSpace.gutter*2),verticalArrangement=Arrangement.spacedBy(EeSpace.gap)) {
            val line=ws.failure?.takeIf { !ws.failedGeneration } ?: ws.notice?.let { Failure(it,it) }
            val prefetch=ws.prefetching
            if(line!=null || prefetch!=null) LiveLine(line?.short ?: "Depth model ${(prefetch!!*100).toInt()}%",
                Modifier.padding(horizontal=EeSpace.gutter),color=if(ws.failure!=null && line?.short==ws.failure?.short) EeColor.FailureText else EeColor.Secondary)
            if(model!=null) Row(Modifier.padding(horizontal=EeSpace.gutter),horizontalArrangement=Arrangement.spacedBy(EeSpace.gap),
                verticalAlignment=Alignment.CenterVertically) {
                val rigs=RigMode.entries.filter { it in ws.variants || (ws.session!=null && (it!=RigMode.LEARNED || ws.nativeReady)) }
                if(rigs.size>1) Segments(rigs,ws.activeVariant,ws::applyRig,{
                    when(it) { RigMode.NONE->Copy.UNRIGGED;RigMode.TEMPLATE->Copy.HUMANOID;RigMode.LEARNED->Copy.SKINTOKENS }
                },Copy.RIG,Modifier.widthIn(max=RIG_MAX_WIDTH).weight(1f,fill=false),busy=ws.activity==Activity.RIGGING,onBusyPress=ws::cancel)
                else Spacer(Modifier.weight(1f))
                if(rigs.size>1) Spacer(Modifier.weight(1f))
                if(ws.stale) QuietAct("Save the model on screen",Copy.EXPORT,ws::export,gate=modelGate,busy=ws.busy)
                else if(ws.source==ModelSource.LOCAL) QuietAct("Generate the model again",Copy.REDO,ws::again,busy=ws.busy)
            }
            if(ws.images.isNotEmpty()) {
                val notes=ws.session?.notes.orEmpty()
                val skipped=ws.images.filter { image -> notes.any { it.startsWith("Skipping reference") && image.name in it } }.map { it.name }.toSet()
                FilmStrip(ws.images,StripState(selected,ws.flagged,ws.edgeFragments,skipped,ws.busy,if(ws.stale) emptyMap() else ws.viewAzimuths,if(ws.stale) emptyMap() else ws.viewMasks),bitmap,photosGate,
                    onSelect=ws::select,onMove=ws::move,onRemove=ws::remove,onAdd=ws::add,
                    removed=ws.removed,onRestore=ws::undoRemove,onSettle=ws::settleRemoval)
                val flagged=ws.edgeFragments[selected]
                if(selected!=null && flagged!=null && flagged.count>0) Row(Modifier.padding(horizontal=EeSpace.gutter),horizontalArrangement=Arrangement.spacedBy(EeSpace.gap)) {
                    QuietAct("Remove the detached edge fragments","Trim fragments",{ ws.removeFragments(selected,flagged) },busy=ws.busy)
                }
                if(selected!=null && ws.originalReferences[selected]!=null) Row(Modifier.padding(horizontal=EeSpace.gutter)) {
                    QuietAct("Restore the image before fragment removal","Undo trim",{ ws.restoreFragments(selected) },busy=ws.busy)
                }
            }
        }

        // The Hero lives in a migration: centred and small while there is nothing, then it travels to the bottom edge and
        // widens to the full stage width the moment the first photograph arrives.
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            ConveyMigration(isEmpty=ws.images.isEmpty() && model==null,cornerAlignment=Alignment.BottomCenter,fullSize=HERO_EMPTY_WIDTH,
                compactSize=compact.coerceAtLeast(HERO_EMPTY_WIDTH),contentPadding=EeSpace.gutter,content={},
                creationControl={ width -> Hero(ws,photosGate,modelGate,desktop,width) })
        }
    }
}

private val HERO_EMPTY_WIDTH=200.dp
private val RIG_MAX_WIDTH=360.dp

/** The app's own acts, handed to the platform shell for menus, keyboard shortcuts and drag-and-drop. */
class AppControls(val add:()->Unit,val export:()->Unit,val primary:()->Unit,val accept:(List<ViewImage>)->Unit,
                  val acceptResult:(Map<RigMode,GeneratedModel>)->Unit,val hasModel:()->Boolean)

/** The one headline act, whose word and work follow the state of the work. */
@Composable
private fun Hero(ws:Workspace,photosGate:ConveyGate,modelGate:ConveyGate,desktop:Boolean,width:Dp) {
    val elapsed by produceState(0L,ws.startMark) {
        while(true) { value=ws.startMark?.elapsedNow()?.inWholeSeconds ?: 0L; delay(1000.milliseconds) }
    }
    val kind=ws.hero
    val busy=ws.busy
    val prefetch=ws.prefetching
    val download=prefetch?.let { "Depth model ${(it*100).toInt()}%" } ?: Copy.download(ws.pendingMegabytes)
    val common=Modifier.width(width).conveyGateLocation(modelGate)
    val invoke={ ws.primary(desktop) }
    when(kind) {
        HeroKind.BEGIN -> HeroAct("Add reference photographs",Copy.BEGIN,ConveyOfferPhase.Invite,invoke,common)
        HeroKind.ADD_MORE -> HeroAct("Add reference photographs",Copy.photosShort(ws.images.size) ?: Copy.BEGIN,ConveyOfferPhase.Invite,invoke,common)
        HeroKind.GENERATE -> HeroAct("Generate a 3D model from the reference photographs",Copy.GENERATE,ConveyOfferPhase.Invite,invoke,common,
            gate=photosGate,detail=download)
        HeroKind.WORKING -> HeroAct("Stop generating",stageLabel(ws.stage).uppercase()+"  "+formatElapsed(elapsed),ConveyOfferPhase.Progress,{},common,
            onInterrupt=ws::cancel,progress=ws.transfer?.fraction,detail=ws.transfer?.let { "Downloading" })
        HeroKind.EXPORT -> HeroAct("Save the model as a GLB file",if(ws.activity==Activity.EXPORTING) "Saving" else Copy.EXPORT,
            if(ws.activity==Activity.EXPORTING) ConveyOfferPhase.Progress else ConveyOfferPhase.Invite,invoke,common,gate=modelGate)
        HeroKind.AGAIN -> HeroAct("Generate again",Copy.AGAIN,ConveyOfferPhase.Failure,invoke,common,gate=photosGate)
        HeroKind.COLAB -> HeroAct("Send the photographs through Colab",ws.colabStep.caps,
            if(busy) ConveyOfferPhase.Progress else ConveyOfferPhase.Invite,invoke,common,gate=photosGate)
    }
}
