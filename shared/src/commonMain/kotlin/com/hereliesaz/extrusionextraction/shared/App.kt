package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.focus.onFocusChanged
import compose.conveyance.ConveySystem
import compose.conveyance.ConveyWeight
import compose.conveyance.foundation.ConveyGate
import compose.conveyance.foundation.ConveyOffer
import compose.conveyance.foundation.ConveyOfferPhase
import compose.conveyance.foundation.ConveyYield
import compose.conveyance.foundation.conveyGateLocation
import compose.conveyance.foundation.conveyYield
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Move a reference by identity, retaining the list object when no move is possible. */
internal fun moveReference(images:List<ViewImage>,image:ViewImage,delta:Int):List<ViewImage> {
    val from=images.indexOf(image)
    if(from<0) return images
    val to=(from.toLong()+delta).coerceIn(0L,images.lastIndex.toLong()).toInt()
    if(from==to) return images
    return images.toMutableList().apply { add(to,removeAt(from)) }
}

/** A reference taken out of the list, kept so the removal can be undone from the status line. */
internal class RemovedReference(val image:ViewImage,val index:Int,val original:ViewImage?)

/** Shared workspace; platform adapters provide document IO and bitmap conversion. */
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
        reshape:suspend (GeneratedModel,Float)->GeneratedModel) {
    var installed by remember { mutableStateOf(modelInstalled()) }
    var foregroundInstalled by remember { mutableStateOf(segmentationInstalled()) }
    var learnedReady by remember { mutableStateOf(learnedInstalled()) }
    val nativeReady=remember { learnedAvailable() }
    val nativeIssue=remember { learnedRuntimeIssue() }
    var automaticMask by remember { mutableStateOf(true) }
    var colabTemplate by remember { mutableStateOf(false) }
    var colabLearned by remember { mutableStateOf(false) }
    var colabBrowserSurface by remember { mutableStateOf<ColabBrowserSurface?>(null) }
    var colabBrowserError by remember { mutableStateOf<String?>(null) }
    var colabTransfer by remember { mutableStateOf<ColabTransfer?>(null) }
    var colabRuntimes by remember { mutableStateOf(emptyList<ColabRuntime>()) }
    var colabRuntime by remember { mutableStateOf<ColabRuntime?>(null) }
    var colabCode by remember { mutableStateOf("") }
    var pairedCode by remember { mutableStateOf<String?>(null) }
    var colabSnapshot by remember { mutableStateOf<ColabSnapshot?>(null) }
    var colabStatusError by remember { mutableStateOf<String?>(null) }
    var images by remember { mutableStateOf(emptyList<ViewImage>()) }
    var selected by remember { mutableStateOf<ViewImage?>(null) }
    var edgeFragments by remember { mutableStateOf(emptyMap<ViewImage,EdgeFragments>()) }
    var originalReferences by remember { mutableStateOf(emptyMap<ViewImage,ViewImage>()) }
    var playing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var resolution by remember { mutableStateOf(72f) }
    var session by remember { mutableStateOf<ReconstructionSession?>(null) }
    var variants by remember { mutableStateOf(emptyMap<RigMode,GeneratedModel>()) }
    var activeVariant by remember { mutableStateOf(RigMode.NONE) }
    val raw=variants[activeVariant]
    // Surface smoothing is applied to the raw mesh every time, never to an earlier result, so the slider is reversible.
    var smoothing by remember { mutableStateOf(0f) }
    var appliedSmoothing by remember { mutableStateOf(0f) }
    var shaped by remember { mutableStateOf<Pair<GeneratedModel,GeneratedModel>?>(null) }
    var shaping by remember { mutableStateOf(false) }
    val model=if(appliedSmoothing==0f) raw else shaped?.takeIf { it.first===raw }?.second ?: raw
    val output=if(shaping) null else model?.glb
    var generationResult by remember { mutableStateOf("No model generated") }
    // Generation is the only act that reports through the Generate element itself; other work reports through the status row.
    val generating=busy && generationResult=="3D reconstruction"
    var generationFailed by remember { mutableStateOf(false) }
    var wire by remember { mutableStateOf(false) }
    var texture by remember { mutableStateOf(true) }
    var skeleton by remember { mutableStateOf(true) }
    var showMesh by remember { mutableStateOf(false) }
    var removed by remember { mutableStateOf<RemovedReference?>(null) }
    var detent by remember { mutableStateOf(1) }
    var sheetHeight by remember { mutableStateOf(0.dp) }
    var advanced by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Ready") }
    var transfer by remember { mutableStateOf<TransferProgress?>(null) }
    val scope=rememberCoroutineScope()
    fun launchNotebook(request:ColabBrowserRequest) {
        try {
            colabBrowserSurface=openColab(request)
            colabBrowserError=null
        } catch(e:Exception) {
            colabBrowserError=e.message ?: "No browser available."
        }
    }
    DisposableEffect(session) {
        val current=session
        onDispose { current?.close?.invoke() }
    }
    fun invalidate() {
        session=null; variants=emptyMap(); activeVariant=RigMode.NONE; showMesh=false
        smoothing=0f; appliedSmoothing=0f; shaped=null
        generationResult="Inputs changed. Generate a model."; generationFailed=false
    }
    fun refresh() {
        installed=modelInstalled(); foregroundInstalled=segmentationInstalled(); learnedReady=learnedInstalled()
    }
    fun begin(label:String) { busy=true; status=label; transfer=null; removed=null }
    fun finish(result:Result<Unit>,label:String) {
        refresh(); transfer=null; busy=false
        result.onSuccess { status=label }.onFailure { status="Failed: "+(it.message ?: it::class.simpleName ?: "Operation failed.") }
    }
    val report:(TransferProgress)->Unit={ value -> scope.launch { if(busy) { transfer=value; status=value.label } } }
    fun acquire(label:String,action:suspend ((TransferProgress)->Unit)->Unit) {
        begin(label)
        scope.launch {
            val result=try { action(report); Result.success(Unit) }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { Result.failure(e) }
            finally { busy=false }
            finish(result,"Model installed.")
        }
    }
    fun importGraph(label:String,action:((TransferProgress)->Unit,(Result<Unit>)->Unit)->Unit) {
        begin(label); action(report) { finish(it,"Model installed.") }
    }
    fun runModelOperation(label:String,task:suspend ((String)->Unit)->Unit) {
        playing=false; begin(label)
        generationResult=label; generationFailed=false
        scope.launch {
            var stage=label
            try {
                task { message ->
                    stage=message
                    scope.launch { if(busy) { transfer=null; status=message } }
                }
                status="Completed"
                generationResult="Completed: " + label
            } catch(e:CancellationException) {
                generationResult="Cancelled: $stage"; generationFailed=true; status=generationResult
                throw e
            } catch(e:Exception) {
                generationResult="Failed at $stage: ${e.message ?: e::class.simpleName ?: "Unknown error"}"
                generationFailed=true; status=generationResult
            } catch(e:OutOfMemoryError) {
                generationResult="Failed at $stage: insufficient memory. Reduce mesh detail or reference count."
                generationFailed=true; status=generationResult
            } finally { busy=false; transfer=null }
        }
    }
    fun acceptColabResult(imported:Map<RigMode,GeneratedModel>) {
        playing=false;session=null;variants=imported;smoothing=0f;appliedSmoothing=0f;shaped=null
        activeVariant=RigMode.NONE;showMesh=true
        generationResult="Imported Colab reconstruction"
        generationFailed=false
    }
    fun transferColab(label:String,action:suspend ()->String) {
        begin(label);colabStatusError=null
        scope.launch {
            try { status=action() }
            catch(e:CancellationException) { throw e }
            catch(e:ColabSessionUnavailable) {
                colabSnapshot=null
                colabStatusError=e.message ?: "Notebook unavailable."
                status=colabStatusError!!
            }
            catch(e:Exception) {
                colabSnapshot=null
                colabStatusError="Colab transfer failed: "+(e.message ?: "Request failed.")
                status=colabStatusError!!
            }
            catch(e:OutOfMemoryError) { status="Not enough memory for Colab transfer." }
            finally { busy=false;transfer=null }
        }
    }
    fun applyRig(mode:RigMode) {
        if(variants.containsKey(mode)) { activeVariant=mode; showMesh=true; playing=false; return }
        val current=session ?: return
        runModelOperation(if(mode==RigMode.TEMPLATE) "Humanoid rig" else "SkinTokens rig") { report ->
            val generated=current.createVariant(mode,report)
            variants=variants+(mode to generated); activeVariant=mode; showMesh=true
        }
    }
    LaunchedEffect(raw,appliedSmoothing) {
        val source=raw
        if(source==null || appliedSmoothing==0f) { shaped=null; shaping=false; return@LaunchedEffect }
        shaping=true
        try {
            val result=withContext(Dispatchers.Default) { reshape(source,appliedSmoothing) }
            shaped=source to result
        } catch(e:CancellationException) { throw e
        } catch(e:Exception) {
            status="Smoothing failed: "+(e.message ?: e::class.simpleName)
            shaped=null
        } finally { shaping=false }
    }
    LaunchedEffect(images) {
        val current=images
        edgeFragments=withContext(Dispatchers.Default) {
            val context=currentCoroutineContext()
            current.associateWith { findEdgeFragments(it) { context.ensureActive() } }
        }
    }
    LaunchedEffect(playing,images) {
        while(playing && images.size>1) {
            showMesh=false
            val index=selected?.let { images.indexOf(it) } ?: -1
            selected=images[(index+1)%images.size]
            delay(200)
        }
    }
    val moveImage:(ViewImage,Int)->Unit={ image,delta ->
        val reordered=moveReference(images,image,delta)
        if(reordered!==images) { images=reordered; invalidate() }
    }
    val removeImage:(ViewImage)->Unit={ image ->
        val index=images.indexOf(image)
        if(index>=0) {
            removed=RemovedReference(image,index,originalReferences[image])
            images=images.filterNot { it===image }
            originalReferences=originalReferences-image
            if(selected===image) selected=images.firstOrNull()
            invalidate()
            status="Removed ${image.name}."
        }
    }
    val undoRemove:()->Unit={
        removed?.let { r ->
            images=restoreReference(images,r.image,r.index)
            r.original?.let { originalReferences=originalReferences+(r.image to it) }
            selected=r.image; showMesh=false; removed=null
            invalidate()
            status="Restored ${r.image.name}."
        }
    }
    // The model is the point; once there is one, collapse the sheet so the preview is what you see.
    LaunchedEffect(model!=null) { if(model!=null) detent=0 }
    // A blocked act is never greyed out: pressing it shakes and escorts the person to what unblocks it.
    val outputNow by rememberUpdatedState(output)
    val photosGate=remember { ConveyGate("photos") { images.size>=VIEW_COUNT } }
    val modelGate=remember { ConveyGate("model") { outputNow!=null } }
    MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xFF89DFCF))) {
        Surface(Modifier.fillMaxSize()) { ConveySystem {
            // Peek content: the one thing to do next, and how it is going.
            val blocked=if(images.size<VIEW_COUNT) "Add at least $VIEW_COUNT reference images." else null
            val header:@Composable ColumnScope.()->Unit={
                val fraction=transfer?.fraction
                val yield=if(!busy) ConveyYield.Idle else if(fraction==null) ConveyYield.Indeterminate() else ConveyYield.Determinate(fraction)
                Row(Modifier.conveyYield(if(generating) ConveyYield.Idle else yield),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(Touch.spacing)) {
                    Text(status,Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium,maxLines=2,overflow=TextOverflow.Ellipsis,
                        color=if(generationFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
                if(busy) transfer?.let { p ->
                    val received=p.completed/1024
                    val total=p.total?.let { " / "+it/1024+" KiB" } ?: " KiB"
                    Text("$received$total",style=MaterialTheme.typography.labelSmall)
                }
                val scheme=MaterialTheme.colorScheme
                Row(horizontalArrangement=Arrangement.spacedBy(Touch.spacing)) {
                    ConveyOffer(purpose="Generate a 3D model from the reference photos",weight=ConveyWeight.Hero,
                        gate=photosGate,
                        phase=if(generating) ConveyOfferPhase.Progress else if(generationFailed) ConveyOfferPhase.Failure else ConveyOfferPhase.Invite,
                        targetHeight=Touch.primary,targetColor=scheme.primary,targetContentColor=scheme.onPrimary,
                        modifier=Modifier.weight(1f).conveyYield(if(generating) yield else ConveyYield.Idle,scheme.onPrimary.copy(alpha=.25f))
                            .conveyGateLocation(modelGate),
                        onInvoke={
                            if(busy) return@ConveyOffer
                            val refs=images.toList();val voxels=resolution.toInt();val isolate=automaticMask
                            runModelOperation("3D reconstruction") { stage ->
                                if(!installed) download(report)
                                if(isolate && !foregroundInstalled && !refs.all(::hasForegroundMask))
                                    downloadForeground(report)
                                val result=generate(refs,voxels,isolate,stage)
                                session=result;variants=mapOf(RigMode.NONE to result.base)
                                activeVariant=RigMode.NONE;showMesh=true
                            }
                        }) { Text("Generate") }
                    ConveyOffer(purpose="Save the model as a GLB file",weight=ConveyWeight.Primary,gate=modelGate,
                        phase=ConveyOfferPhase.Invite,
                        targetHeight=Touch.primary,targetColor=scheme.surfaceVariant,targetContentColor=scheme.onSurfaceVariant,
                        modifier=Modifier.weight(1f),
                        onInvoke={
                            val bytes=output ?: return@ConveyOffer
                            if(busy) return@ConveyOffer
                            begin("Exporting GLB")
                            save(bytes) { result -> busy=false;status=result.fold({"GLB saved."},{it.message ?: "Export failed."}) }
                        }) { Text("Export GLB") }
                }
            }
            val content:@Composable ColumnScope.()->Unit={
                // Missing models are fetched by Generate itself; say so, since DA3 is a large download.
                val needsMask=automaticMask && !images.all(::hasForegroundMask)
                val pending=listOfNotNull(if(!installed) "DA3 (about 413 MB)" else null,
                    if(needsMask && !foregroundInstalled) "the foreground model" else null)
                if(blocked==null && pending.isNotEmpty())
                    Text("Generate will first download "+pending.joinToString(" and ")+". Use Import under Advanced > Models to supply files instead.",
                        style=MaterialTheme.typography.bodySmall)
                Text("References",style=MaterialTheme.typography.titleLarge)
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(Touch.spacing)) {
                    TouchAct(purpose="Add reference photos",filled=true,busy=busy,label="Add (${images.size}/$MAX_REFERENCES)",
                        modifier=Modifier.onFocusChanged { if(it.isFocused && detent==0) detent=1 }.conveyGateLocation(photosGate),onInvoke={
                        if(images.size>=MAX_REFERENCES) { status="At most $MAX_REFERENCES references.";return@TouchAct }
                        begin("Importing references")
                        selectImages { result ->
                            busy=false
                            result.onSuccess { added ->
                                if(images.size+added.size>MAX_REFERENCES) status="At most $MAX_REFERENCES references."
                                else {
                                    images=images+added; selected=selected ?: images.firstOrNull(); invalidate()
                                    status="References imported."
                                }
                            }.onFailure { status=it.message ?: "Image import failed." }
                        }
                    })
                    if(images.size>1) TouchAct(purpose="Play or pause the reference views",label=if(playing) "Pause" else "Play",
                        onInvoke={playing=!playing;showMesh=false})
                }
                if(images.isNotEmpty()) PhotoStrip(images,selected,busy,bitmap,
                    onSelect={ selected=it;playing=false;showMesh=false },onMove=moveImage,onRemove={ if(!busy) removeImage(it) },
                    removed=removed,onRestore=undoRemove,onSettle={ removed=null })
                val flagged=images.filter { (edgeFragments[it]?.count ?: 0)>0 }
                if(flagged.isNotEmpty()) {
                    Text("Possible adjacent-image fragments: "+flagged.joinToString { it.name },
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.tertiary)
                    TouchAct(purpose="Review the first flagged reference",busy=busy,label="Review first flagged reference",
                        onInvoke={playing=false;showMesh=false;selected=flagged.first()})
                }
                selected?.let { image ->
                    val fragments=edgeFragments[image]
                    if(fragments!=null && fragments.count>0) {
                        Text("${fragments.count} small detached edge fragments in ${image.name}.")
                        TouchAct(purpose="Remove the detached edge fragments",busy=busy,label="Remove edge fragments",onInvoke={
                            val cleaned=removeEdgeFragments(image,fragments)
                            originalReferences=originalReferences+(cleaned to image)
                            images=images.map { if(it===image) cleaned else it }
                            selected=cleaned;playing=false;invalidate()
                        })
                    }
                    originalReferences[image]?.let { original ->
                        TouchAct(purpose="Restore the image before fragment removal",busy=busy,label="Undo fragment removal",onInvoke={
                            images=images.map { if(it===image) original else it }
                            originalReferences=originalReferences-image
                            selected=original;playing=false;invalidate()
                        })
                    }
                }
                Text("Front view first, then adjacent overlapping views.",style=MaterialTheme.typography.bodySmall)
                val cropped=images.count { it.croppedForeground }
                if(cropped>0) Text("$cropped reference images have foreground touching a crop boundary. Padding is excluded from fusion; missing details cannot be recovered from those views alone.",
                    style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.tertiary)
                if(raw!=null) {
                    HorizontalDivider()
                    Text("Surface",style=MaterialTheme.typography.titleLarge)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        Text("Sharper",style=MaterialTheme.typography.labelMedium)
                        Text("Smoother",style=MaterialTheme.typography.labelMedium)
                    }
                    TouchSlider(smoothing,{ if(!busy) smoothing=it },-1f..1f,steps=19,onFinished={ if(!busy) appliedSmoothing=smoothing },
                        modifier=Modifier.conveyYield(if(shaping) ConveyYield.Indeterminate() else ConveyYield.Idle,
                            MaterialTheme.colorScheme.primary.copy(alpha=.25f)))
                }
                Text("Rigging",style=MaterialTheme.typography.titleMedium)
                Text(if(session==null && variants.isNotEmpty()) "Imported variants are ready to view and export. Run Colab again to create missing variants." else "Apply either rig after reconstruction. The unrigged model remains available.",
                    style=MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    for(mode in RigMode.entries) {
                        val available=mode!=RigMode.LEARNED || learnedReady
                        if(mode in variants || (session!=null && available)) TouchChip(selected=model!=null && activeVariant==mode,
                            onClick={ if(!busy) applyRig(mode) },label=when(mode){
                                RigMode.NONE->"Unrigged"
                                RigMode.TEMPLATE->"Humanoid T-pose"
                                RigMode.LEARNED->"SkinTokens"
                            })
                    }
                }
                if(!learnedReady && (session!=null || variants.isEmpty())) Text(if(nativeReady) "Install SkinTokens to apply the learned rig." else "SkinTokens requires a compatible native runtime.",style=MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("Reconstruction",style=MaterialTheme.typography.titleLarge)
                TouchSwitchRow(automaticMask,{ if(!busy) { automaticMask=it;invalidate() } },"Automatic foreground segmentation")
                val cells=resolution.toInt()
                Text("Mesh detail · $cells × $cells × $cells voxel grid",style=MaterialTheme.typography.titleMedium)
                TouchSlider(resolution,{ if(!busy) { resolution=it;invalidate() } },32f..96f,steps=7)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("Coarser / faster",style=MaterialTheme.typography.labelMedium)
                    Text("Finer / slower",style=MaterialTheme.typography.labelMedium)
                }
                if(generationResult!="No model generated" || model!=null || session?.notes?.isNotEmpty()==true) {
                    HorizontalDivider()
                    Text("Result",style=MaterialTheme.typography.titleLarge)
                    Text(generationResult,color=if(generationFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        style=MaterialTheme.typography.bodyMedium)
                    // Adjustments made on the user's behalf stay visible after the status line moves on.
                    session?.notes?.forEach { Text("• "+it,style=MaterialTheme.typography.bodySmall) }
                    model?.let { Text("${it.mesh.vertices.size} vertices · ${it.mesh.indices.size/3} triangles · ${it.rig?.joints?.size ?: 0} joints · GLB ready",
                        style=MaterialTheme.typography.labelMedium) }
                }
                HorizontalDivider()
                TouchAct(purpose="Show or hide models and Colab",modifier=Modifier.fillMaxWidth(),
                    label=if(advanced) "Advanced ▾  models and Colab" else "Advanced ▸  models and Colab",
                    onInvoke={advanced=!advanced})
                if(advanced) {
                        Text("Models",style=MaterialTheme.typography.titleLarge)
                        ModelRow("DA3 Base","Depth and camera estimation · approximately 413 MB",
                            if(installed) "Installed" else "Required",true,busy,
                            {acquire("Downloading DA3",download)},{importGraph("Importing DA3",selectModel)})
                        ModelRow("U²-Net","Foreground segmentation · 4.57 MB",
                            if(foregroundInstalled) "Installed" else "Optional",true,busy,
                            {acquire("Downloading U²-Net",downloadForeground)},{importGraph("Importing U²-Net",selectForeground)})
                        ModelRow("SkinTokens","Learned skeleton and skin weights · 1.25 GB",
                            if(!nativeReady) "Native runtime unavailable" else if(learnedReady) "Installed" else "Optional",
                            nativeReady,busy,
                            {acquire("Downloading SkinTokens",downloadLearned)},{importGraph("Importing SkinTokens",selectLearned)})
                        if(!nativeReady) nativeIssue?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error) }
                    HorizontalDivider()
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                Text("Colab · Experimental",style=MaterialTheme.typography.titleMedium)
                                Text("Use your own Google account in the actual Colab notebook. Export an ordered job and upload it there. Local reconstruction remains available.",
                                    style=MaterialTheme.typography.bodySmall)
                                Text("Remote rig variants (unrigged always included)",style=MaterialTheme.typography.labelMedium)
                                TouchSwitchRow(colabTemplate,{ if(!busy) colabTemplate=it },"Humanoid T-pose")
                                TouchSwitchRow(colabLearned,{ if(!busy) colabLearned=it },"SkinTokens")
                                TouchAct(purpose="Export the reference job for Colab",gate=photosGate,busy=busy,label="Export Colab job",onInvoke={
                                    val job=ColabJob(images.toList(),resolution.toInt(),automaticMask,colabTemplate,colabLearned)
                                    begin("Preparing Colab job")
                                    scope.launch {
                                        try {
                                            val bytes=withContext(Dispatchers.Default){encodeColabJob(job)}
                                            saveColabJob(bytes){result->
                                                busy=false
                                                status=result.fold({"Job saved. Open Colab and upload the .eejob file."},{it.message ?: "Job export failed."})
                                            }
                                        } catch(e:CancellationException) { busy=false;throw e }
                                        catch(e:Exception) {busy=false;status=e.message ?: "Job export failed."}
                                        catch(e:OutOfMemoryError) {busy=false;status="Not enough memory to export job."}
                                    }
                                })
                                HorizontalDivider()
                                Text("Live notebook",style=MaterialTheme.typography.titleSmall)
                                Text(colabBrowserSurface?.description ?: if(desktop)
                                    "Opens the real notebook in your default browser."
                                    else "Opens the real notebook in an expandable browser-owned panel when supported.",
                                    style=MaterialTheme.typography.bodySmall)
                                colabBrowserError?.let {
                                    Text("Cannot open Colab: $it",color=MaterialTheme.colorScheme.error,
                                        style=MaterialTheme.typography.bodySmall)
                                }
                                if(!desktop) {
                                    TouchAct(purpose="Open the Colab notebook in a panel",filled=true,busy=busy,
                                        label=if(colabBrowserSurface==null)"Open Colab panel" else "Open Colab panel again",
                                        onInvoke={launchNotebook(ColabBrowserRequest.PANEL)})
                                }
                                TouchAct(purpose="Open the Colab notebook in the browser",busy=busy,
                                    label=if(desktop && colabBrowserSurface==null)"Open Colab notebook" else "Open in browser",
                                    onInvoke={launchNotebook(ColabBrowserRequest.BROWSER)})
                                if(colabBrowserSurface!=null) {
                                    Text("Browser launch is not a runtime connection. To resume a running notebook, use its existing browser tab.",
                                        style=MaterialTheme.typography.labelSmall)
                                }
                                TouchAct(purpose="Import a Colab result file",busy=busy,label="Import Colab result",onInvoke={
                                    begin("Importing Colab result")
                                    importColabResult { result->
                                        busy=false;transfer=null
                                        result.onSuccess { imported->
                                            acceptColabResult(imported)
                                            status="Colab result imported."
                                        }.onFailure {
                                            status="Result import failed: "+(it.message ?: "Invalid result.")
                                        }
                                    }
                                })
                                HorizontalDivider()
                                Text("Google-authorized transfers · Experimental",style=MaterialTheme.typography.titleSmall)
                                Text("Run the notebook's pairing cell first. Select its existing runtime below. No runtime is created or deleted by the app.",
                                    style=MaterialTheme.typography.bodySmall)
                                TouchAct(purpose="Authorize Google for Colab transfers",busy=busy,
                                    label=if(colabTransfer==null)"Authorize Google" else "Authorize again / refresh runtimes",onInvoke={
                                    begin("Authorizing Google")
                                    try {
                                        authorizeColab { result->
                                            result.onSuccess { client->
                                                val previous=colabRuntime?.name
                                                val previousCode=pairedCode
                                                colabTransfer=client;colabSnapshot=null;pairedCode=null
                                                colabRuntimes=emptyList();colabRuntime=null
                                                transferColab("Listing Colab runtimes") {
                                                    colabRuntimes=client.runtimes()
                                                    val matching=colabRuntimes.firstOrNull { it.name==previous }
                                                    colabRuntime=matching
                                                    if(matching!=null && previousCode!=null && previousCode==colabCode) {
                                                        client.pair(matching,previousCode)
                                                        pairedCode=previousCode
                                                        colabSnapshot=client.snapshot(matching,previousCode)
                                                        "Reconnected to the same notebook."
                                                    } else if(previous!=null && matching==null) {
                                                        throw ColabSessionUnavailable("Previous runtime is not available to this account. Check the notebook or choose another runtime.")
                                                    } else if(colabRuntimes.isEmpty()) "No active Colab runtimes. Connect in the notebook first."
                                                    else "Choose the runtime matching the notebook."
                                                }
                                            }.onFailure {
                                                busy=false;status="Google authorization failed: "+(it.message ?: "Authorization cancelled.")
                                            }
                                        }
                                    } catch(e:Exception) {busy=false;status=e.message ?: "Google authorization unavailable."}
                                })
                                if(colabTransfer!=null) {
                                    TouchAct(purpose="Disconnect the Colab API",busy=busy,label="Disconnect API",onInvoke={
                                        colabTransfer=null;colabRuntime=null;colabRuntimes=emptyList()
                                        colabCode="";pairedCode=null;colabSnapshot=null;colabStatusError=null
                                        status="Disconnected from Colab API."
                                    })
                                    for(runtime in colabRuntimes) {
                                        TouchChip(selected=colabRuntime==runtime,onClick={
                                            if(!busy) { colabRuntime=runtime;pairedCode=null;colabSnapshot=null;colabStatusError=null }
                                        },label=runtime.name+" · "+runtime.description)
                                    }
                                    OutlinedTextField(value=colabCode,onValueChange={
                                        if(!busy) { colabCode=it.trim().take(32);pairedCode=null;colabSnapshot=null;colabStatusError=null }
                                    },singleLine=true,label={Text("Notebook pairing code")})
                                    if(colabRuntime!=null && colabCode.length==32) TouchAct(purpose="Verify the notebook pairing code",busy=busy,
                                        label="Pair notebook",onInvoke={
                                        val client=colabTransfer ?: return@TouchAct
                                        val runtime=colabRuntime ?: return@TouchAct
                                        val code=colabCode
                                        transferColab("Verifying notebook pairing") {
                                            client.pair(runtime,code);pairedCode=code
                                            colabSnapshot=client.snapshot(runtime,code)
                                            "Notebook paired. "+colabSnapshot!!.state.label
                                        }
                                    })
                                    val paired=pairedCode==colabCode && pairedCode!=null && colabRuntime!=null
                                    colabStatusError?.let { Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall) }
                                    colabSnapshot?.let { observed->
                                        Text("Last observed: "+observed.state.label,style=MaterialTheme.typography.titleSmall)
                                        Text(observed.detail,style=MaterialTheme.typography.bodySmall)
                                        Text("Notebook report: "+observed.reportedAt,style=MaterialTheme.typography.labelSmall)
                                        if(observed.cancelRequested && observed.state!=ColabJobState.CANCELLED)
                                            Text("Cancellation requested; not yet confirmed.",style=MaterialTheme.typography.bodySmall)
                                        if(observed.resultAvailable) Text("A completed result is available.",style=MaterialTheme.typography.bodySmall)
                                    }
                                    if(paired) TouchAct(purpose="Refresh the notebook status",busy=busy,label="Refresh notebook status",onInvoke={
                                        val client=colabTransfer ?: return@TouchAct
                                        val runtime=colabRuntime ?: return@TouchAct
                                        val code=pairedCode ?: return@TouchAct
                                        transferColab("Checking notebook status") {
                                            colabSnapshot=client.snapshot(runtime,code)
                                            "Notebook status refreshed."
                                        }
                                    })
                                    if(paired && colabSnapshot?.canSubmit==true) TouchAct(purpose="Send the reference job to the notebook",
                                        filled=true,gate=photosGate,busy=busy,label="Send job to notebook",onInvoke={
                                        val client=colabTransfer ?: return@TouchAct
                                        val runtime=colabRuntime ?: return@TouchAct
                                        val code=pairedCode ?: return@TouchAct
                                        val job=ColabJob(images.toList(),resolution.toInt(),automaticMask,colabTemplate,colabLearned)
                                        transferColab("Sending reference job to Colab") {
                                            client.upload(runtime,code,job)
                                            colabSnapshot=client.snapshot(runtime,code)
                                            "Job uploaded. Run the reconstruction cell in the paired notebook."
                                        }
                                    })
                                    if(paired && colabSnapshot?.canCancel==true) TouchAct(purpose="Request cancellation of the notebook job",
                                        busy=busy,label="Cancel reconstruction job",onInvoke={
                                        val client=colabTransfer ?: return@TouchAct
                                        val runtime=colabRuntime ?: return@TouchAct
                                        val code=pairedCode ?: return@TouchAct
                                        transferColab("Requesting job cancellation") {
                                            client.cancel(runtime,code)
                                            colabSnapshot=client.snapshot(runtime,code)
                                            "Cancellation requested. Refresh status for confirmation."
                                        }
                                    })
                                    if(paired && colabSnapshot?.resultAvailable==true) TouchAct(purpose="Retrieve the completed notebook result",
                                        busy=busy,label="Retrieve completed result",onInvoke={
                                        val client=colabTransfer ?: return@TouchAct
                                        val runtime=colabRuntime ?: return@TouchAct
                                        val code=pairedCode ?: return@TouchAct
                                        transferColab("Retrieving Colab result") {
                                            acceptColabResult(client.download(runtime,code))
                                            "Colab result imported."
                                        }
                                    })
                                }
                            }
                        }
                }
            }
            val preview:@Composable (Modifier)->Unit={ modifier ->
                Box(modifier.background(Color(0xFF202428))) {
                    val current=selected ?: images.firstOrNull()
                    val surface=model
                    if(showMesh && surface!=null) SurfacePreview(surface,texture,wire,skeleton,bitmap,decodeTexture,Modifier.fillMaxSize())
                    else if(current!=null) ReferenceViewer(current,bitmap,Modifier.fillMaxSize())
                    else Text("Add reference photos to begin",Modifier.align(Alignment.Center),
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text("Extrusion Extraction",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,
                                maxLines=1,overflow=TextOverflow.Ellipsis)
                            if(model!=null) {
                                TouchChip(selected=showMesh,onClick={showMesh=true;playing=false},label="Surface")
                                TouchChip(selected=!showMesh,onClick={showMesh=false},label="References")
                            }
                        }
                        if(showMesh && model!=null) {
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                TouchChip(selected=texture,onClick={texture=!texture},label="Texture")
                                TouchChip(selected=wire,onClick={wire=!wire},label="Wireframe")
                                if(model.rig!=null) TouchChip(selected=skeleton,onClick={skeleton=!skeleton},label="Rig")
                            }
                        }
                    }
                    // Gestures are not narrated; the surface answers to them. Only facts about the model are stated.
                    val fact=if(showMesh && model!=null && model.atlas==null) "Vertex colors" else if(!showMesh) current?.name else null
                    fact?.let { Text(it,Modifier.align(Alignment.BottomCenter).padding(8.dp),style=MaterialTheme.typography.labelSmall,
                        color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis) }
                }
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                if(maxWidth>maxHeight && maxWidth>=640.dp) {
                    // Wide windows: the sheet becomes a side panel and everything stays reachable.
                    Row(Modifier.fillMaxSize()) {
                        preview(Modifier.weight(1f).fillMaxHeight())
                        Surface(Modifier.width(420.dp).fillMaxHeight(),tonalElevation=2.dp) {
                            Column(Modifier.fillMaxSize()) {
                                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(Touch.spacing),content=header)
                                HorizontalDivider()
                                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                                    verticalArrangement=Arrangement.spacedBy(Touch.spacing),content=content)
                            }
                        }
                    }
                } else {
                    val half=(maxHeight*.58f).coerceAtLeast(300.dp)
                    val full=(maxHeight*.94f).coerceAtLeast(half+80.dp)
                    preview(Modifier.fillMaxSize().padding(bottom=minOf(sheetHeight,maxHeight*.5f)))
                    DetentSheet(listOf(half,full),detent,{ detent=it },{ sheetHeight=it },Modifier.align(Alignment.BottomCenter),header,content)
                }
            }
        } }
    }
}

@Composable
private fun ModelRow(name:String,description:String,status:String,available:Boolean,busy:Boolean,
                     download:()->Unit,importModel:()->Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(name,style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                Text(status,style=MaterialTheme.typography.labelMedium)
            }
            Text(description,style=MaterialTheme.typography.bodySmall)
            if(available) Row(horizontalArrangement=Arrangement.spacedBy(Touch.spacing)) {
                TouchAct(purpose="Download $name",busy=busy,label="Download",onInvoke=download)
                TouchAct(purpose="Import $name from a file",busy=busy,label="Import",onInvoke=importModel)
            }
        }
    }
}
