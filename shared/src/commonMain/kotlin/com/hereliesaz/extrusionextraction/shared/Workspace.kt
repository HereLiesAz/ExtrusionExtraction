package com.hereliesaz.extrusionextraction.shared

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Where the model on screen came from. A Colab result is its own source: editing the local photos does not make it stale. */
internal enum class ModelSource { LOCAL, COLAB }

/** What the workspace is doing right now. One value, never a display string: nothing keys on wording. */
internal enum class Activity { IDLE, GENERATING, RIGGING, ACQUIRING, IMPORTING, EXPORTING, COLAB }

/** The three mesh detail steps. The engine takes a voxel count; the person picks a word. */
internal enum class MeshDetail(val cells:Int,val caps:String) {
    COARSE(48,"Coarse"),STANDARD(72,"Standard"),FINE(96,"Fine");
    companion object { fun of(cells:Int)=entries.minBy { kotlin.math.abs(it.cells-cells) } }
}

/** The manual Colab path, one step at a time: the Hero offers the next one. */
internal enum class ColabStep(val caps:String) { EXPORT("Export job"),OPEN("Open notebook"),IMPORT("Import result") }

/** A reference taken out of the list, kept so the removal can be undone in place. */
internal class RemovedReference(val image:ViewImage,val index:Int,val original:ViewImage?)

/** Move a reference by identity, retaining the list object when no move is possible. */
internal fun moveReference(images:List<ViewImage>,image:ViewImage,delta:Int):List<ViewImage> {
    val from=images.indexOf(image)
    if(from<0) return images
    val to=(from.toLong()+delta).coerceIn(0L,images.lastIndex.toLong()).toInt()
    if(from==to) return images
    return images.toMutableList().apply { add(to,removeAt(from)) }
}

/** What a platform keeps so a killed process comes back to the same workspace: the photos, the settings and the
 * model on screen. Kept apart from [App] so each platform decides where bytes live (cache directory, app files).
 */
class WorkspaceSnapshot(val images:List<ViewImage>,val selected:Int,val detailCells:Int,val outlineSubject:Boolean,
                        val smoothing:Float,val variants:Map<RigMode,GeneratedModel>,val activeVariant:RigMode,
                        val colabSource:Boolean,val stale:Boolean)

/** Persistence for [WorkspaceSnapshot]. [save] is called after a quiet moment following any change; [load] once at start. */
interface WorkspaceStore {
    suspend fun load():WorkspaceSnapshot?
    suspend fun save(snapshot:WorkspaceSnapshot)
}

/** The platform's side of [App], bundled so the workspace does not take twenty parameters. */
internal class Platform(
    val modelInstalled:()->Boolean,val selectModel:((TransferProgress)->Unit,(Result<Unit>)->Unit)->Unit,
    val download:suspend ((TransferProgress)->Unit)->Unit,
    val segmentationInstalled:()->Boolean,val downloadForeground:suspend ((TransferProgress)->Unit)->Unit,
    val selectForeground:((TransferProgress)->Unit,(Result<Unit>)->Unit)->Unit,
    val learnedAvailable:()->Boolean,val learnedRuntimeIssue:()->String?,val learnedInstalled:()->Boolean,
    val downloadLearned:suspend ((TransferProgress)->Unit)->Unit,
    val selectLearned:((TransferProgress)->Unit,(Result<Unit>)->Unit)->Unit,
    val selectImages:((Result<List<ViewImage>>)->Unit)->Unit,
    val save:(ByteArray,(Result<Unit>)->Unit)->Unit,
    val saveColabJob:(ByteArray,(Result<Unit>)->Unit)->Unit,
    val importColabResult:((Result<Map<RigMode,GeneratedModel>>)->Unit)->Unit,
    val openColab:(ColabBrowserRequest)->ColabBrowserSurface,
    val authorizeColab:((Result<ColabTransfer>)->Unit)->Unit,
    val generate:suspend (List<ViewImage>,Int,Boolean,(String)->Unit)->ReconstructionSession,
    val reshape:suspend (GeneratedModel,Float)->GeneratedModel,
    val onWorking:(Boolean)->Unit,
    val metered:()->Boolean,
)

/** Everything the screen shows and every act it offers, held apart from the composables so the rules are testable.
 *
 * Inputs never delete a finished model: changing photos or settings marks it [stale] and the Hero offers to
 * regenerate, while Export still saves what is on screen. A Colab result is its own [source] and is never stale.
 */
@Stable
internal class Workspace(private val scope:CoroutineScope,private val p:Platform) {
    var images by mutableStateOf(emptyList<ViewImage>()); private set
    var selected by mutableStateOf<ViewImage?>(null)
    var edgeFragments by mutableStateOf(emptyMap<ViewImage,EdgeFragments>())
    var originalReferences by mutableStateOf(emptyMap<ViewImage,ViewImage>()); private set
    var removed by mutableStateOf<RemovedReference?>(null)
    var flagged by mutableStateOf<String?>(null)
    var detail by mutableStateOf(MeshDetail.STANDARD)
    var outlineSubject by mutableStateOf(true)
    var session by mutableStateOf<ReconstructionSession?>(null); private set
    /** Estimated azimuth (degrees from the first photo) of each photo the model was made from, by file name. */
    var viewAzimuths by mutableStateOf<Map<String,Float>>(emptyMap()); private set
    /** The engine's foreground for each photo that has one, by file name: what the last generation actually used. */
    var viewMasks by mutableStateOf<Map<String,ByteArray>>(emptyMap()); private set
    var variants by mutableStateOf(emptyMap<RigMode,GeneratedModel>()); private set
    var activeVariant by mutableStateOf(RigMode.NONE)
    var source by mutableStateOf(ModelSource.LOCAL); private set
    var stale by mutableStateOf(false); private set
    var smoothing by mutableStateOf(0f)
    var appliedSmoothing by mutableStateOf(0f)
    var shaped by mutableStateOf<Pair<GeneratedModel,GeneratedModel>?>(null)
    var shaping by mutableStateOf(false)
    var activity by mutableStateOf(Activity.IDLE); private set
    var stage by mutableStateOf<Stage?>(null); private set
    var startMark by mutableStateOf<TimeMark?>(null); private set
    var transfer by mutableStateOf<TransferProgress?>(null); private set
    var notice by mutableStateOf<String?>(null)
    var failure by mutableStateOf<Failure?>(null); private set
    var showMesh by mutableStateOf(false)
    var texture by mutableStateOf(true)
    var wire by mutableStateOf(false)
    var skeleton by mutableStateOf(true)
    var playing by mutableStateOf(false)
    var menuOpen by mutableStateOf(false)
    var installed by mutableStateOf(p.modelInstalled()); private set
    var outlineInstalled by mutableStateOf(p.segmentationInstalled()); private set
    var learnedReady by mutableStateOf(p.learnedInstalled()); private set
    val nativeReady=p.learnedAvailable()
    val nativeIssue=p.learnedRuntimeIssue()
    /** Fraction of the background pre-download in flight, or null. */
    var prefetching by mutableStateOf<Float?>(null); private set
    var colabEngine by mutableStateOf(false)
    var colabStep by mutableStateOf(ColabStep.EXPORT)
    var colabTemplate by mutableStateOf(false)
    var colabLearned by mutableStateOf(false)
    var colabSurface by mutableStateOf<ColabBrowserSurface?>(null); private set
    var colabTransfer by mutableStateOf<ColabTransfer?>(null); private set
    var colabRuntimes by mutableStateOf(emptyList<ColabRuntime>()); private set
    var colabRuntime by mutableStateOf<ColabRuntime?>(null)
    var colabCode by mutableStateOf("")
    var pairedCode by mutableStateOf<String?>(null); private set
    var colabSnapshot by mutableStateOf<ColabSnapshot?>(null); private set

    private var job:Job?=null
    private var prefetch:Job?=null

    val busy get()=activity!=Activity.IDLE
    val generating get()=activity==Activity.GENERATING
    val raw get()=variants[activeVariant]
    val model by derivedStateOf {
        val r=raw
        if(appliedSmoothing==0f) r else shaped?.takeIf { it.first===r }?.second ?: r
    }
    /** The GLB to save, or null while the smoothing for it is still being computed. */
    val output get()=if(shaping) null else model?.glb
    /** The last failure came from Generate itself, so the Hero offers Again rather than Generate. */
    private var failureFromGenerate by mutableStateOf(false)
    val failedGeneration get()=failure!=null && failureFromGenerate && activity==Activity.IDLE
    val hero get()=heroFor(HeroInputs(images.size,model!=null,stale,generating,failedGeneration,colabEngine))

    // -- inputs ---------------------------------------------------------------------------------------------------

    /** Inputs changed. A finished local model is kept and marked out of date; it is never thrown away. */
    private fun touched() {
        if(source==ModelSource.LOCAL && variants.isNotEmpty()) stale=true
        failure=null; failureFromGenerate=false; flagged=null
    }

    fun refresh() {
        installed=p.modelInstalled(); outlineInstalled=p.segmentationInstalled(); learnedReady=p.learnedInstalled()
    }

    fun select(image:ViewImage) { selected=image; playing=false; showMesh=false }

    fun selectByName(name:String) { images.firstOrNull { it.name==name }?.let(::select) }

    fun add() {
        if(busy) return
        if(images.size>=MAX_REFERENCES) { notice="$MAX_REFERENCES is the limit."; return }
        activity=Activity.IMPORTING
        p.selectImages { result ->
            activity=Activity.IDLE
            result.onSuccess { added -> accept(added) }.onFailure { failure=failureOf(it);failureFromGenerate=false }
        }
    }

    /** Keep as many of [added] as fit under [MAX_REFERENCES]; say so when some were left out. */
    fun accept(added:List<ViewImage>) {
        val room=MAX_REFERENCES-images.size
        if(room<=0) { notice="$MAX_REFERENCES is the limit."; return }
        val taken=added.take(room)
        val first=images.isEmpty()
        images=images+taken; selected=selected ?: images.firstOrNull()
        touched()
        notice=if(taken.size<added.size) "Took ${taken.size} of ${added.size}. $MAX_REFERENCES is the limit." else null
        if(first) maybePrefetch()
    }

    fun move(image:ViewImage,delta:Int) {
        if(busy) return
        val reordered=moveReference(images,image,delta)
        if(reordered!==images) { images=reordered; touched() }
    }

    fun remove(image:ViewImage) {
        if(busy) return
        val index=images.indexOf(image)
        if(index<0) return
        removed=RemovedReference(image,index,originalReferences[image])
        images=images.filterNot { it===image }
        originalReferences=originalReferences-image
        if(selected===image) selected=images.firstOrNull()
        touched()
    }

    fun undoRemove() {
        val r=removed ?: return
        images=restoreReference(images,r.image,r.index)
        r.original?.let { originalReferences=originalReferences+(r.image to it) }
        selected=r.image; showMesh=false; removed=null
        touched()
    }

    fun settleRemoval() { removed=null }

    fun removeFragments(image:ViewImage,fragments:EdgeFragments) {
        if(busy) return
        val cleaned=removeEdgeFragments(image,fragments)
        originalReferences=originalReferences+(cleaned to image)
        images=images.map { if(it===image) cleaned else it }
        selected=cleaned; playing=false; touched()
    }

    fun restoreFragments(image:ViewImage) {
        val original=originalReferences[image] ?: return
        if(busy) return
        images=images.map { if(it===image) original else it }
        originalReferences=originalReferences-image
        selected=original; playing=false; touched()
    }

    fun chooseDetail(value:MeshDetail) { if(!busy && value!=detail) { detail=value; touched() } }
    fun chooseOutline(value:Boolean) { if(!busy && value!=outlineSubject) { outlineSubject=value; touched() } }

    // -- the Hero's acts --------------------------------------------------------------------------------------------

    /** Megabytes Generate would download first, so the Hero can say so. DA3 is about 413 MB, U2-Net 4.57. */
    val pendingMegabytes:Int get() {
        val mask=outlineSubject && !images.all(::hasForegroundMask)
        return (if(!installed) 413 else 0)+(if(mask && !outlineInstalled) 5 else 0)
    }

    private val report:(TransferProgress)->Unit={ value -> scope.launch { if(activity!=Activity.IDLE) transfer=value } }

    fun generate() {
        if(busy || images.size<VIEW_COUNT) return
        val refs=images.toList(); val cells=detail.cells; val isolate=outlineSubject
        playing=false; failure=null; failureFromGenerate=false; flagged=null; notice=null
        activity=Activity.GENERATING; stage=null; transfer=null; startMark=TimeSource.Monotonic.markNow()
        p.onWorking(true)
        job=scope.launch {
            try {
                prefetch?.join()
                refresh()
                if(!installed) p.download(report)
                if(isolate && !p.segmentationInstalled() && !refs.all(::hasForegroundMask)) p.downloadForeground(report)
                transfer=null
                val result=p.generate(refs,cells,isolate) { message ->
                    scope.launch { if(generating) { Stage.of(message)?.let { stage=it } } }
                }
                session?.close?.invoke()
                session=result; variants=mapOf(RigMode.NONE to result.base); activeVariant=RigMode.NONE
                viewAzimuths=if(result.azimuthsDegrees.size==refs.size) refs.map { it.name }.zip(result.azimuthsDegrees).toMap() else emptyMap()
                viewMasks=if(result.foregroundPreviews.size==refs.size)
                    refs.map { it.name }.zip(result.foregroundPreviews).mapNotNull { (n,m) -> m?.let { n to it } }.toMap() else emptyMap()
                source=ModelSource.LOCAL; stale=false; showMesh=true; notice=null
            } catch(e:CancellationException) {
                notice=Copy.CANCELLED; throw e
            } catch(e:Exception) { fail(e)
            } catch(e:OutOfMemoryError) { fail(e)
            } finally { activity=Activity.IDLE; stage=null; transfer=null; startMark=null; refresh(); p.onWorking(false) }
        }
    }

    private fun fail(t:Throwable) {
        val f=failureOf(t)
        failure=f; failureFromGenerate=true
        f.photo?.let { flagged=it; selectByName(it) }
    }

    /** Stop whatever the Hero's job is doing. Safe at any time. */
    fun cancel() { job?.cancel(); job=null }

    fun export() {
        val current=model ?: return
        if(busy) return
        activity=Activity.EXPORTING; failure=null; notice=null
        job=scope.launch {
            try {
                // Smoothing is applied off-thread; saving waits for it rather than saving the unsmoothed mesh.
                snapshotFlow { shaping }.first { !it }
                val bytes=output ?: current.glb
                p.save(bytes) { result ->
                    activity=Activity.IDLE
                    result.onSuccess { notice=Copy.SAVED }.onFailure { failure=failureOf(it);failureFromGenerate=false }
                }
            } catch(e:CancellationException) { activity=Activity.IDLE; throw e }
        }
    }

    fun toggleMenu() { menuOpen=!menuOpen }

    /** The Hero's act for the state it is in. Keys, the menu bar and the Hero itself all come through here, so they cannot disagree. */
    fun primary(desktop:Boolean) {
        when(hero) {
            HeroKind.BEGIN,HeroKind.ADD_MORE -> add()
            HeroKind.GENERATE,HeroKind.AGAIN -> generate()
            HeroKind.WORKING -> Unit
            HeroKind.EXPORT -> export()
            HeroKind.COLAB -> when(colabStep) {
                ColabStep.EXPORT -> exportJob()
                ColabStep.OPEN -> openNotebook(if(desktop) ColabBrowserRequest.BROWSER else ColabBrowserRequest.PANEL)
                ColabStep.IMPORT -> importResult()
            }
        }
    }

    /** Redo and Again run the same act as Generate; the Hero only changes its word. */
    fun again() = generate()

    // -- rigs -------------------------------------------------------------------------------------------------------

    fun applyRig(mode:RigMode) {
        if(activity==Activity.RIGGING) { cancel(); return }
        if(busy) return
        if(variants.containsKey(mode)) { activeVariant=mode; showMesh=true; playing=false; return }
        val current=session ?: return
        activity=Activity.RIGGING; failure=null; playing=false
        job=scope.launch {
            try {
                if(mode==RigMode.LEARNED && !p.learnedInstalled()) { transfer=null; p.downloadLearned(report); refresh() }
                val generated=current.createVariant(mode) { message -> scope.launch { if(activity==Activity.RIGGING) Stage.of(message)?.let { stage=it } } }
                variants=variants+(mode to generated); activeVariant=mode; showMesh=true
            } catch(e:CancellationException) { notice=Copy.CANCELLED; throw e }
            catch(e:Exception) { failure=failureOf(e);failureFromGenerate=false }
            catch(e:OutOfMemoryError) { failure=failureOf(e);failureFromGenerate=false }
            finally { activity=Activity.IDLE; stage=null; transfer=null }
        }
    }

    // -- models -----------------------------------------------------------------------------------------------------

    /** Quietly start the largest download while the person is still choosing photos, unless the network is metered. */
    private fun maybePrefetch() {
        if(installed || prefetch?.isActive==true || p.metered()) return
        prefetching=0f
        prefetch=scope.launch {
            try { p.download { value -> scope.launch { prefetching=value.fraction ?: 0f } } }
            catch(e:CancellationException) { throw e }
            catch(e:Exception) { /* Generate will try again and say why if it fails */ }
            catch(e:OutOfMemoryError) { }
            finally { prefetching=null; refresh() }
        }
    }

    fun importFile(label:Activity=Activity.IMPORTING,action:((TransferProgress)->Unit,(Result<Unit>)->Unit)->Unit) {
        if(busy) return
        activity=label; failure=null
        action(report) { result ->
            refresh(); transfer=null; activity=Activity.IDLE
            result.onSuccess { notice="Imported." }.onFailure { failure=failureOf(it);failureFromGenerate=false }
        }
    }

    fun importModel() = importFile(action=p.selectModel)
    fun importOutline() = importFile(action=p.selectForeground)
    fun importLearned() = importFile(action=p.selectLearned)

    // -- Colab ------------------------------------------------------------------------------------------------------

    fun openNotebook(request:ColabBrowserRequest) {
        try { colabSurface=p.openColab(request); failure=null; colabStep=ColabStep.IMPORT }
        catch(e:Exception) { failure=Failure("No browser available.",e.message ?: "No browser available.");failureFromGenerate=false }
    }

    fun exportJob() {
        if(busy || images.size<VIEW_COUNT) return
        val job=ColabJob(images.toList(),detail.cells,outlineSubject,colabTemplate,colabLearned)
        activity=Activity.COLAB; failure=null
        scope.launch {
            try {
                val bytes=withContext(Dispatchers.Default) { encodeColabJob(job) }
                p.saveColabJob(bytes) { result ->
                    activity=Activity.IDLE
                    result.onSuccess { notice=Copy.SAVED;colabStep=ColabStep.OPEN }.onFailure { failure=failureOf(it);failureFromGenerate=false }
                }
            } catch(e:CancellationException) { activity=Activity.IDLE; throw e }
            catch(e:Exception) { activity=Activity.IDLE; failure=failureOf(e);failureFromGenerate=false }
            catch(e:OutOfMemoryError) { activity=Activity.IDLE; failure=failureOf(e);failureFromGenerate=false }
        }
    }

    fun importResult() {
        if(busy) return
        activity=Activity.IMPORTING; failure=null
        p.importColabResult { result ->
            activity=Activity.IDLE; transfer=null
            result.onSuccess { acceptColab(it) }.onFailure { failure=failureOf(it);failureFromGenerate=false }
        }
    }

    fun acceptColab(imported:Map<RigMode,GeneratedModel>) {
        playing=false; session?.close?.invoke(); session=null; viewAzimuths=emptyMap(); viewMasks=emptyMap(); variants=imported
        smoothing=0f; appliedSmoothing=0f; shaped=null
        activeVariant=imported.keys.firstOrNull() ?: RigMode.NONE
        source=ModelSource.COLAB; stale=false; showMesh=true; failure=null; notice="Imported."
        menuOpen=false
    }

    private fun transferColab(action:suspend ()->String) {
        activity=Activity.COLAB; failure=null
        scope.launch {
            try { notice=action() }
            catch(e:CancellationException) { throw e }
            catch(e:ColabSessionUnavailable) { colabSnapshot=null; failure=Failure(e.message ?: "Notebook unavailable.",e.message ?: "Notebook unavailable.");failureFromGenerate=false }
            catch(e:Exception) { colabSnapshot=null; failure=failureOf(e);failureFromGenerate=false }
            catch(e:OutOfMemoryError) { failure=failureOf(e);failureFromGenerate=false }
            finally { activity=Activity.IDLE; transfer=null }
        }
    }

    fun authorize() {
        if(busy) return
        activity=Activity.COLAB; failure=null
        try {
            p.authorizeColab { result ->
                result.onSuccess { client ->
                    val previous=colabRuntime?.name; val previousCode=pairedCode
                    colabTransfer=client; colabSnapshot=null; pairedCode=null; colabRuntimes=emptyList(); colabRuntime=null
                    activity=Activity.IDLE
                    transferColab {
                        colabRuntimes=client.runtimes()
                        val matching=colabRuntimes.firstOrNull { it.name==previous }
                        colabRuntime=matching
                        if(matching!=null && previousCode!=null && previousCode==colabCode) {
                            client.pair(matching,previousCode); pairedCode=previousCode
                            colabSnapshot=client.snapshot(matching,previousCode)
                            "Reconnected."
                        } else if(previous!=null && matching==null) throw ColabSessionUnavailable("Previous runtime is gone.")
                        else if(colabRuntimes.isEmpty()) "No runtime. Connect in the notebook."
                        else "Choose the runtime."
                    }
                }.onFailure { activity=Activity.IDLE; failure=failureOf(it);failureFromGenerate=false }
            }
        } catch(e:Exception) { activity=Activity.IDLE; failure=failureOf(e);failureFromGenerate=false }
    }

    fun disconnect() {
        colabTransfer=null; colabRuntime=null; colabRuntimes=emptyList(); colabCode=""; pairedCode=null; colabSnapshot=null
    }

    fun chooseRuntime(r:ColabRuntime) { if(!busy) { colabRuntime=r; pairedCode=null; colabSnapshot=null; failure=null } }
    fun typeCode(code:String) { if(!busy) { colabCode=code.trim(); pairedCode=null; colabSnapshot=null; failure=null } }
    val codeLooksWrong get()=colabCode.isNotEmpty() && colabCode.length!=PAIRING_CODE_LENGTH
    val paired get()=pairedCode==colabCode && pairedCode!=null && colabRuntime!=null

    fun pair() {
        val client=colabTransfer ?: return; val runtime=colabRuntime ?: return; val code=colabCode
        if(busy || code.length!=PAIRING_CODE_LENGTH) return
        transferColab { client.pair(runtime,code); pairedCode=code; colabSnapshot=client.snapshot(runtime,code); "Paired." }
    }

    fun refreshNotebook() {
        val client=colabTransfer ?: return; val runtime=colabRuntime ?: return; val code=pairedCode ?: return
        if(busy) return
        transferColab { colabSnapshot=client.snapshot(runtime,code); "Refreshed." }
    }

    fun sendJob() {
        val client=colabTransfer ?: return; val runtime=colabRuntime ?: return; val code=pairedCode ?: return
        if(busy || images.size<VIEW_COUNT) return
        val job=ColabJob(images.toList(),detail.cells,outlineSubject,colabTemplate,colabLearned)
        transferColab { client.upload(runtime,code,job); colabSnapshot=client.snapshot(runtime,code); "Sent." }
    }

    fun cancelNotebookJob() {
        val client=colabTransfer ?: return; val runtime=colabRuntime ?: return; val code=pairedCode ?: return
        if(busy) return
        transferColab { client.cancel(runtime,code); colabSnapshot=client.snapshot(runtime,code); "Stop requested." }
    }

    fun retrieve() {
        val client=colabTransfer ?: return; val runtime=colabRuntime ?: return; val code=pairedCode ?: return
        if(busy) return
        transferColab { acceptColab(client.download(runtime,code)); "Imported." }
    }

    // -- persistence ------------------------------------------------------------------------------------------------

    fun snapshot()=WorkspaceSnapshot(images,images.indexOf(selected).coerceAtLeast(0),detail.cells,outlineSubject,smoothing,
        variants,activeVariant,source==ModelSource.COLAB,stale)

    fun restore(s:WorkspaceSnapshot) {
        images=s.images; selected=s.images.getOrNull(s.selected) ?: s.images.firstOrNull()
        detail=MeshDetail.of(s.detailCells); outlineSubject=s.outlineSubject
        smoothing=s.smoothing; appliedSmoothing=s.smoothing
        variants=s.variants; activeVariant=if(s.activeVariant in s.variants) s.activeVariant else s.variants.keys.firstOrNull() ?: RigMode.NONE
        source=if(s.colabSource) ModelSource.COLAB else ModelSource.LOCAL
        stale=s.stale && source==ModelSource.LOCAL
        showMesh=variants.isNotEmpty()
    }

    /** Releases the platform session; call when the workspace leaves composition. */
    fun close() { job?.cancel(); prefetch?.cancel(); session?.close?.invoke() }

    companion object { const val PAIRING_CODE_LENGTH=32 }
}
