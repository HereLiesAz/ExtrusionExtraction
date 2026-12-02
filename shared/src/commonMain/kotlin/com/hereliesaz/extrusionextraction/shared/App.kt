package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    var generationFailed by remember { mutableStateOf(false) }
    var wire by remember { mutableStateOf(false) }
    var texture by remember { mutableStateOf(true) }
    var skeleton by remember { mutableStateOf(true) }
    var showMesh by remember { mutableStateOf(false) }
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
    fun begin(label:String) { busy=true; status=label; transfer=null }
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
    MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xFF89DFCF))) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("Extrusion Extraction",style=MaterialTheme.typography.headlineMedium)
                Text(status,style=MaterialTheme.typography.bodyMedium)
                Text(generationResult,color=if(generationFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    style=MaterialTheme.typography.bodyMedium)
                // Adjustments made on the user's behalf stay visible after the status line moves on.
                session?.notes?.forEach { Text("• "+it,style=MaterialTheme.typography.bodySmall) }
                model?.let { Text("${it.mesh.vertices.size} vertices · ${it.mesh.indices.size/3} triangles · ${it.rig?.joints?.size ?: 0} joints · GLB ready",
                    style=MaterialTheme.typography.labelMedium) }
                if(busy) {
                    val fraction=transfer?.fraction
                    if(fraction==null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth())
                    transfer?.let { p ->
                        val received=p.completed/1024
                        val total=p.total?.let { " / "+it/1024+" KiB" } ?: " KiB"
                        Text("$received$total",style=MaterialTheme.typography.labelSmall)
                    }
                }
                HorizontalDivider()
                val preview:@Composable (Modifier)->Unit={ modifier ->
                    Column(modifier,verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text("Preview",style=MaterialTheme.typography.titleMedium)
                            if(model!=null) {
                                TextButton(onClick={showMesh=true;playing=false}) { Text("Surface") }
                                TextButton(onClick={showMesh=false}) { Text("References") }
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth().border(1.dp,MaterialTheme.colorScheme.outline),
                            contentAlignment=Alignment.Center) {
                            val current=selected ?: images.firstOrNull()
                            val surface=model
                            if(showMesh && surface!=null) SurfacePreview(surface,texture,wire,skeleton,bitmap,decodeTexture,Modifier.fillMaxSize())
                            else if(current!=null) Image(remember(current){bitmap(current)},current.name,
                                Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                            else Text("No reference selected")
                        }
                        if(showMesh && model!=null) {
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                                FilterChip(selected=texture,onClick={texture=!texture},label={Text("Texture")})
                                FilterChip(selected=wire,onClick={wire=!wire},label={Text("Wireframe")})
                                FilterChip(selected=skeleton && model.rig!=null,onClick={skeleton=!skeleton},
                                    enabled=model.rig!=null,label={Text("Rig")})
                            }
                            Text(if(model.atlas==null) "Vertex colors · drag to rotate" else "Drag to rotate",
                                style=MaterialTheme.typography.labelSmall)
                        } else selected?.let { Text(it.name,maxLines=1,overflow=TextOverflow.Ellipsis) }
                    }
                }
                val controls:@Composable (Modifier)->Unit={ modifier ->
                    Column(modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                Text("Colab · Experimental",style=MaterialTheme.typography.titleMedium)
                                Text("Use your own Google account in the actual Colab notebook. Export an ordered job and upload it there. Local reconstruction remains available.",
                                    style=MaterialTheme.typography.bodySmall)
                                Text("Remote rig variants (unrigged always included)",style=MaterialTheme.typography.labelMedium)
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Checkbox(checked=colabTemplate,onCheckedChange={colabTemplate=it},enabled=!busy)
                                    Text("Humanoid T-pose")
                                }
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Checkbox(checked=colabLearned,onCheckedChange={colabLearned=it},enabled=!busy)
                                    Text("SkinTokens")
                                }
                                OutlinedButton(enabled=!busy && images.size>=VIEW_COUNT,onClick={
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
                                }) { Text("Export Colab job") }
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
                                    Button(enabled=!busy,onClick={launchNotebook(ColabBrowserRequest.PANEL)}) {
                                        Text(if(colabBrowserSurface==null)"Open Colab panel" else "Open Colab panel again")
                                    }
                                }
                                OutlinedButton(enabled=!busy,onClick={launchNotebook(ColabBrowserRequest.BROWSER)}) {
                                    Text(if(desktop && colabBrowserSurface==null)"Open Colab notebook" else "Open in browser")
                                }
                                if(colabBrowserSurface!=null) {
                                    Text("Browser launch is not a runtime connection. To resume a running notebook, use its existing browser tab.",
                                        style=MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(enabled=!busy,onClick={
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
                                }) { Text("Import Colab result") }
                                HorizontalDivider()
                                Text("Google-authorized transfers · Experimental",style=MaterialTheme.typography.titleSmall)
                                Text("Run the notebook's pairing cell first. Select its existing runtime below. No runtime is created or deleted by the app.",
                                    style=MaterialTheme.typography.bodySmall)
                                OutlinedButton(enabled=!busy,onClick={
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
                                }) { Text(if(colabTransfer==null)"Authorize Google" else "Authorize again / refresh runtimes") }
                                if(colabTransfer!=null) {
                                    TextButton(enabled=!busy,onClick={
                                        colabTransfer=null;colabRuntime=null;colabRuntimes=emptyList()
                                        colabCode="";pairedCode=null;colabSnapshot=null;colabStatusError=null
                                        status="Disconnected from Colab API."
                                    }) { Text("Disconnect API") }
                                    for(runtime in colabRuntimes) {
                                        FilterChip(selected=colabRuntime==runtime,enabled=!busy,onClick={
                                            colabRuntime=runtime;pairedCode=null;colabSnapshot=null;colabStatusError=null
                                        },label={Text(runtime.name+" · "+runtime.description,maxLines=2)})
                                    }
                                    OutlinedTextField(value=colabCode,onValueChange={
                                        colabCode=it.trim().take(32);pairedCode=null;colabSnapshot=null;colabStatusError=null
                                    },enabled=!busy,singleLine=true,label={Text("Notebook pairing code")})
                                    OutlinedButton(enabled=!busy && colabRuntime!=null && colabCode.length==32,onClick={
                                        val client=colabTransfer ?: return@OutlinedButton
                                        val runtime=colabRuntime ?: return@OutlinedButton
                                        val code=colabCode
                                        transferColab("Verifying notebook pairing") {
                                            client.pair(runtime,code);pairedCode=code
                                            colabSnapshot=client.snapshot(runtime,code)
                                            "Notebook paired. "+colabSnapshot!!.state.label
                                        }
                                    }) { Text("Pair notebook") }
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
                                    OutlinedButton(enabled=!busy && paired,onClick={
                                        val client=colabTransfer ?: return@OutlinedButton
                                        val runtime=colabRuntime ?: return@OutlinedButton
                                        val code=pairedCode ?: return@OutlinedButton
                                        transferColab("Checking notebook status") {
                                            colabSnapshot=client.snapshot(runtime,code)
                                            "Notebook status refreshed."
                                        }
                                    }) { Text("Refresh notebook status") }
                                    Button(enabled=!busy && paired && colabSnapshot?.canSubmit==true && images.size>=VIEW_COUNT,onClick={
                                        val client=colabTransfer ?: return@Button
                                        val runtime=colabRuntime ?: return@Button
                                        val code=pairedCode ?: return@Button
                                        val job=ColabJob(images.toList(),resolution.toInt(),automaticMask,colabTemplate,colabLearned)
                                        transferColab("Sending reference job to Colab") {
                                            client.upload(runtime,code,job)
                                            colabSnapshot=client.snapshot(runtime,code)
                                            "Job uploaded. Run the reconstruction cell in the paired notebook."
                                        }
                                    }) { Text("Send job to notebook") }
                                    OutlinedButton(enabled=!busy && paired && colabSnapshot?.canCancel==true,onClick={
                                        val client=colabTransfer ?: return@OutlinedButton
                                        val runtime=colabRuntime ?: return@OutlinedButton
                                        val code=pairedCode ?: return@OutlinedButton
                                        transferColab("Requesting job cancellation") {
                                            client.cancel(runtime,code)
                                            colabSnapshot=client.snapshot(runtime,code)
                                            "Cancellation requested. Refresh status for confirmation."
                                        }
                                    }) { Text("Cancel reconstruction job") }
                                    OutlinedButton(enabled=!busy && paired && colabSnapshot?.resultAvailable==true,onClick={
                                        val client=colabTransfer ?: return@OutlinedButton
                                        val runtime=colabRuntime ?: return@OutlinedButton
                                        val code=pairedCode ?: return@OutlinedButton
                                        transferColab("Retrieving Colab result") {
                                            acceptColabResult(client.download(runtime,code))
                                            "Colab result imported."
                                        }
                                    }) { Text("Retrieve completed result") }
                                }
                            }
                        }
                        Text("Models",style=MaterialTheme.typography.titleLarge)
                        ModelRow("DA3 Base","Depth and camera estimation · approximately 413 MB",
                            if(installed) "Installed" else "Required",!busy,!busy,
                            {acquire("Downloading DA3",download)},{importGraph("Importing DA3",selectModel)})
                        ModelRow("U²-Net","Foreground segmentation · 4.57 MB",
                            if(foregroundInstalled) "Installed" else "Optional",!busy,!busy,
                            {acquire("Downloading U²-Net",downloadForeground)},{importGraph("Importing U²-Net",selectForeground)})
                        ModelRow("SkinTokens","Learned skeleton and skin weights · 1.25 GB",
                            if(!nativeReady) "Native runtime unavailable" else if(learnedReady) "Installed" else "Optional",
                            !busy && nativeReady,!busy && nativeReady,
                            {acquire("Downloading SkinTokens",downloadLearned)},{importGraph("Importing SkinTokens",selectLearned)})
                        if(!nativeReady) nativeIssue?.let { Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error) }
                        HorizontalDivider()
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text("References",style=MaterialTheme.typography.titleLarge,modifier=Modifier.weight(1f))
                            TextButton(enabled=images.size>1,onClick={playing=!playing;showMesh=false}) {
                                Text(if(playing) "Pause" else "Play")
                            }
                            Button(enabled=!busy && images.size<MAX_REFERENCES,onClick={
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
                            }) { Text("Add (${images.size}/$MAX_REFERENCES)") }
                        }
                        if(images.isNotEmpty()) {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                for((index,image) in images.withIndex()) key(image) {
                                    val move by rememberUpdatedState(moveImage)
                                    Column(Modifier.width(104.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                                        Image(remember(image){bitmap(image)},image.name,
                                            Modifier.size(96.dp).border(2.dp,if(selected===image) MaterialTheme.colorScheme.primary else Color.Transparent)
                                                .clickable { selected=image;playing=false;showMesh=false },contentScale=ContentScale.Fit)
                                        Text("${index+1}. ${image.name}",maxLines=1,overflow=TextOverflow.Ellipsis,
                                            style=MaterialTheme.typography.labelSmall)
                                        Box(Modifier.fillMaxWidth().height(32.dp).pointerInput(image,busy) {
                                            if(!busy) {
                                                var distance=0f
                                                val threshold=112.dp.toPx()
                                                detectDragGestures(onDragStart={distance=0f},onDrag={ change,amount ->
                                                    change.consume();distance+=amount.x
                                                    while(distance>=threshold){move(image,1);distance-=threshold}
                                                    while(distance<=-threshold){move(image,-1);distance+=threshold}
                                                })
                                            }
                                        },contentAlignment=Alignment.Center) { Text("↔ Drag") }
                                        TextButton(enabled=!busy,onClick={
                                            images=images.filterNot{it===image}
                                            originalReferences=originalReferences-image
                                            if(selected===image) selected=images.firstOrNull()
                                            invalidate()
                                        }) { Text("Remove") }
                                    }
                                }
                            }
                        }
                        val flagged=images.filter { (edgeFragments[it]?.count ?: 0)>0 }
                        if(flagged.isNotEmpty()) {
                            Text("Possible adjacent-image fragments: "+flagged.joinToString { it.name },
                                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.tertiary)
                            TextButton(enabled=!busy,onClick={playing=false;showMesh=false;selected=flagged.first()}) {
                                Text("Review first flagged reference")
                            }
                        }
                        selected?.let { image ->
                            val fragments=edgeFragments[image]
                            if(fragments!=null && fragments.count>0) {
                                Text("${fragments.count} small detached edge fragments in ${image.name}.")
                                OutlinedButton(enabled=!busy,onClick={
                                    val cleaned=removeEdgeFragments(image,fragments)
                                    originalReferences=originalReferences+(cleaned to image)
                                    images=images.map { if(it===image) cleaned else it }
                                    selected=cleaned;playing=false;invalidate()
                                }) { Text("Remove edge fragments") }
                            }
                            originalReferences[image]?.let { original ->
                                TextButton(enabled=!busy,onClick={
                                    images=images.map { if(it===image) original else it }
                                    originalReferences=originalReferences-image
                                    selected=original;playing=false;invalidate()
                                }) { Text("Undo fragment removal") }
                            }
                        }
                        Text("Front view first, then adjacent overlapping views.",style=MaterialTheme.typography.bodySmall)
                        val cropped=images.count { it.croppedForeground }
                        if(cropped>0) Text("$cropped reference images have foreground touching a crop boundary. Padding is excluded from fusion; missing details cannot be recovered from those views alone.",
                            style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.tertiary)
                        HorizontalDivider()
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Switch(checked=automaticMask,onCheckedChange={automaticMask=it;invalidate()},enabled=!busy)
                            Text("Automatic foreground segmentation")
                        }
                        Text("Mesh detail",style=MaterialTheme.typography.titleMedium)
                        val cells=resolution.toInt()
                        Text("$cells × $cells × $cells voxel grid")
                        Slider(value=resolution,onValueChange={resolution=it;invalidate()},valueRange=32f..96f,steps=7,enabled=!busy)
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                            Text("Coarser / faster",style=MaterialTheme.typography.labelSmall)
                            Text("Finer / slower",style=MaterialTheme.typography.labelSmall)
                        }
                        Text("Divides the reconstruction volume into 3D cells. More cells can capture finer geometry but require more time and memory. This does not change image or texture resolution.",
                            style=MaterialTheme.typography.bodySmall)
                        Text("Surface",style=MaterialTheme.typography.titleMedium)
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                            Text("Sharper",style=MaterialTheme.typography.labelSmall)
                            Text("Smoother",style=MaterialTheme.typography.labelSmall)
                        }
                        Slider(value=smoothing,onValueChange={smoothing=it},onValueChangeFinished={appliedSmoothing=smoothing},
                            valueRange=-1f..1f,steps=19,enabled=raw!=null && !busy)
                        Text(if(raw==null) "Generate a model to adjust its surface." else if(shaping) "Adjusting surface…"
                            else "Smoothing is applied to the original surface, so it can be undone. Sharpening also amplifies noise.",
                            style=MaterialTheme.typography.bodySmall)
                        Text("Rigging",style=MaterialTheme.typography.titleMedium)
                        Text(if(session==null && variants.isNotEmpty()) "Imported variants are ready to view and export. Run Colab again to create missing variants." else "Apply either rig after reconstruction. The unrigged model remains available.")
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            for(mode in RigMode.entries) {
                                val available=mode!=RigMode.LEARNED || learnedReady
                                FilterChip(selected=model!=null && activeVariant==mode,
                                    enabled=!busy && (mode in variants || (session!=null && available)),
                                    onClick={applyRig(mode)},label={Text(when(mode){
                                        RigMode.NONE->"Unrigged"
                                        RigMode.TEMPLATE->"Humanoid T-pose"
                                        RigMode.LEARNED->"SkinTokens"
                                    })})
                            }
                        }
                        if(!learnedReady && (session!=null || variants.isEmpty())) Text(if(nativeReady) "Install SkinTokens to apply the learned rig." else "SkinTokens requires a compatible native runtime.",style=MaterialTheme.typography.bodySmall)
                        val blocked=when {
                            images.size<VIEW_COUNT -> "Add at least $VIEW_COUNT reference images."
                            else -> null
                        }
                        blocked?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                        // Missing models are fetched by Generate itself; say so, since DA3 is a large download.
                        val needsMask=automaticMask && !images.all(::hasForegroundMask)
                        val pending=listOfNotNull(if(!installed) "DA3 (about 413 MB)" else null,
                            if(needsMask && !foregroundInstalled) "the foreground model" else null)
                        if(blocked==null && pending.isNotEmpty())
                            Text("Generate will first download "+pending.joinToString(" and ")+". Use Import under Models to supply files instead.",
                                style=MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Button(enabled=!busy && blocked==null,onClick={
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
                            OutlinedButton(enabled=!busy && output!=null,onClick={
                                val bytes=output ?: return@OutlinedButton
                                begin("Exporting GLB")
                                save(bytes) { result -> busy=false;status=result.fold({"GLB saved."},{it.message ?: "Export failed."}) }
                            }) { Text("Export GLB") }
                        }
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val previewHeight = minOf(220.dp, maxHeight * 0.34f)
                    if(desktop && maxWidth>=680.dp) {
                        Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                            controls(Modifier.weight(1f).fillMaxHeight())
                            preview(Modifier.weight(1f).fillMaxHeight())
                        }
                    } else Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(images.isNotEmpty() || model!=null) preview(Modifier.fillMaxWidth().height(previewHeight))
                        controls(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelRow(name:String,description:String,status:String,canDownload:Boolean,canImport:Boolean,
                     download:()->Unit,importModel:()->Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(name,style=MaterialTheme.typography.titleMedium,modifier=Modifier.weight(1f))
                Text(status,style=MaterialTheme.typography.labelMedium)
            }
            Text(description,style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled=canDownload,onClick=download){Text("Download")}
                OutlinedButton(enabled=canImport,onClick=importModel){Text("Import")}
            }
        }
    }
}

/** Render the selected actual model with independently controlled display layers.
 * Rasterization and PNG decoding happen off the UI thread; the last frame stays visible during rotation.
 */
@Composable
private fun SurfacePreview(model:GeneratedModel,texture:Boolean,wire:Boolean,skeleton:Boolean,
                           bitmap:(ViewImage)->ImageBitmap,decodeTexture:(ByteArray)->IntArray,modifier:Modifier) {
    var yaw by remember { mutableStateOf(0.35f) }
    var pitch by remember { mutableStateOf(0.15f) }
    var frame by remember(model) { mutableStateOf<ImageBitmap?>(null) }
    var pixels by remember(model) { mutableStateOf<IntArray?>(null) }
    var decoded by remember(model) { mutableStateOf(false) }
    var error by remember(model) { mutableStateOf<String?>(null) }
    LaunchedEffect(model) {
        try {
            pixels=withContext(Dispatchers.Default) { model.atlas?.let { decodeTexture(it.png) } }
            decoded=true
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { error="Texture preview failed: ${e.message ?: "Unable to decode atlas"}"; decoded=true }
        catch(e:OutOfMemoryError) { error="Texture preview exceeds available memory."; decoded=true }
    }
    LaunchedEffect(model,decoded,pixels,yaw,pitch,texture,wire,skeleton) {
        if(!decoded) return@LaunchedEffect
        try {
            val image=withContext(Dispatchers.Default) {
                val context=currentCoroutineContext()
                renderModelPreview(model,pixels,yaw,pitch,texture,wire,skeleton) { context.ensureActive() }
            }
            frame=bitmap(image)
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { error="Preview failed: ${e.message ?: "Unknown error"}" }
        catch(e:OutOfMemoryError) { error="Preview exceeds available memory." }
    }
    Box(modifier.pointerInput(model) {
        detectDragGestures { change,amount -> change.consume();yaw+=amount.x*0.01f;pitch=(pitch+amount.y*0.01f).coerceIn(-1.55f,1.55f) }
    },contentAlignment=Alignment.Center) {
        frame?.let { Image(it,"Generated model",Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
        if(frame==null && error==null) CircularProgressIndicator()
        error?.let { Text(it,Modifier.align(Alignment.BottomCenter),color=MaterialTheme.colorScheme.error) }
    }
}
