package com.hereliesaz.extrusionextraction.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.hereliesaz.extrusionextraction.shared.*
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.window.WindowPlacement as ComposePlacement

private val IS_MAC = System.getProperty("os.name", "").startsWith("Mac", ignoreCase = true)

/** Screen rectangles used to discard a saved window position that is no longer on any monitor. */
private fun currentScreens(): List<ScreenBounds> = try {
    GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map {
        val b = it.defaultConfiguration.bounds; ScreenBounds(b.x, b.y, b.width, b.height)
    }
} catch (_: Exception) { emptyList() } // headless or no display: placement falls back to the default

private fun loadWindowIcon(): Painter? = runCatching {
    Thread.currentThread().contextClassLoader.getResourceAsStream("ee-window-icon.png")?.use { stream ->
        BitmapPainter(ImageIO.read(stream).toComposeImageBitmap())
    }
}.getOrNull()

/** Runs [block], keeping cancellation intact and turning every other failure into a failed [Result]. */
private inline fun <T> attempt(block: () -> T): Result<T> = try { Result.success(block()) }
catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }

/**
 * Shows a native file dialog on the calling thread. Call from a background dispatcher: a modal AWT dialog blocks its
 * caller, and blocking the UI thread meant the busy state set just before could never be drawn.
 */
private fun showFileDialog(owner: Frame?, title: String, mode: Int, multiple: Boolean, name: String?, directory: File?): Array<File> {
    val dialog = FileDialog(owner, title, mode)
    try {
        dialog.isMultipleMode = multiple
        if (mode == FileDialog.SAVE && name != null) dialog.file = name
        if (directory != null) dialog.directory = directory.path
        dialog.isVisible = true
        return dialog.files
    } finally { dialog.dispose() }
}

/** Desktop document adapter. The same shared native inference and geometry code runs here. */
@OptIn(FlowPreview::class, ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
fun main(args:Array<String>) {
    if(args.firstOrNull()==DESKTOP_WORKER_FLAG) {
        runDesktopWorker(args.drop(1))
        return
    }
    // One model directory for the app and the headless worker; models installed by older builds are moved over once.
    val models=migratedModelDirectory(onProblem={ System.err.println(it) })
    val model=File(models,"da3.onnx")
    val foreground=segmentationFile(model)
    val placementFile=windowPlacementFile()
    val saved=loadWindowPlacement(placementFile,currentScreens())
    val hooks=DesktopHooks()
    val store=FileWorkspaceStore(File(appConfigDirectory(),"workspace.eew"))
    application {
    val windowState=rememberWindowState(
        placement=if(saved.maximized) ComposePlacement.Maximized else ComposePlacement.Floating,
        position=if(saved.x!=null && saved.y!=null) WindowPosition(saved.x.dp,saved.y.dp) else WindowPosition.PlatformDefault,
        size=DpSize(saved.width.dp,saved.height.dp))
    // The size and position to restore: while maximised the floating geometry is what un-maximising returns to.
    var floating by remember { mutableStateOf(saved.copy(maximized=false)) }
    fun currentPlacement():WindowPlacement {
        if(windowState.placement==ComposePlacement.Floating) {
            val position=windowState.position
            floating=WindowPlacement(windowState.size.width.value.toInt().coerceAtLeast(MIN_WINDOW_WIDTH),
                windowState.size.height.value.toInt().coerceAtLeast(MIN_WINDOW_HEIGHT),
                if(position.isSpecified) position.x.value.toInt() else null,
                if(position.isSpecified) position.y.value.toInt() else null)
        }
        return floating.copy(maximized=windowState.placement==ComposePlacement.Maximized)
    }
    LaunchedEffect(windowState) {
        snapshotFlow { Triple(windowState.size,windowState.position,windowState.placement) }
            .debounce(500).collect { withContext(Dispatchers.IO) { saveWindowPlacement(placementFile,currentPlacement()) } }
    }
    val icon=remember { loadWindowIcon() }
    Window(onCloseRequest={ saveWindowPlacement(placementFile,currentPlacement());exitApplication() },
        state=windowState,title="Extrusion Extraction",icon=icon,
        onPreviewKeyEvent={ event->
            val command=commandFor(event.key,event.type,event.isCtrlPressed,event.isMetaPressed,event.isShiftPressed,event.isAltPressed,IS_MAC)
            val handler=command?.let(hooks::handlerFor)
            if(handler!=null) { handler();true } else false
        }) {
        val scope=rememberCoroutineScope()
        val uriHandler=LocalUriHandler.current
        val owner=window
        LaunchedEffect(Unit) { window.minimumSize=Dimension(MIN_WINDOW_WIDTH,MIN_WINDOW_HEIGHT) }
        var notice by remember { mutableStateOf<String?>(null) }
        fun shortcut(key:Key)=if(IS_MAC) KeyShortcut(key,meta=true) else KeyShortcut(key,ctrl=true)
        MenuBar {
            Menu("File",mnemonic='F') {
                Item("Add references…",enabled=hooks.addReferences!=null,shortcut=shortcut(Key.O),onClick={ hooks.addReferences?.invoke() })
                Item("Export GLB…",enabled=hooks.exportGlb!=null,shortcut=shortcut(Key.E),onClick={ hooks.exportGlb?.invoke() })
                Separator()
                Item("Quit",mnemonic='Q',shortcut=shortcut(Key.Q),onClick={ saveWindowPlacement(placementFile,currentPlacement());exitApplication() })
            }
        }
        /** Native dialogs run on a worker thread; the caller resumes on the UI dispatcher with the chosen files. */
        suspend fun chooseFiles(title:String,multiple:Boolean=false):Array<File> =
            withContext(Dispatchers.IO) { showFileDialog(owner,title,FileDialog.LOAD,multiple,null,null) }
        /** A save target whose extension is resolved first, so the OS dialog confirms the overwrite of the real file. */
        suspend fun chooseSave(title:String,extension:String,defaultName:String):File? = withContext(Dispatchers.IO) {
            resolveSaveTarget(extension,defaultName) { name,directory->
                showFileDialog(owner,title,FileDialog.SAVE,false,name,directory).firstOrNull()
            }
        }
        suspend fun export(title:String,extension:String,defaultName:String,bytes:ByteArray):Result<Unit> = attempt {
            val destination=chooseSave(title,extension,defaultName) ?: throw IllegalStateException("Export cancelled.")
            withContext(Dispatchers.IO) { writeAtomically(destination,bytes) }
        }
        /** Decode every file independently: one bad file (an iPhone HEIC, a corrupt download) must not discard the rest.
         * Skipped files are reported through [notice] while the good ones are kept. */
        suspend fun loadImages(files:List<File>):Result<List<ViewImage>> {
            val outcome=withContext(Dispatchers.IO) { attempt {
                require(files.size<=MAX_REFERENCES) { "Select at most $MAX_REFERENCES views." }
                decodeBatch(files,{ it.name }) { file->
                    try { decodeReference(file) } catch(e:ReferenceDecodeException) { throw IllegalArgumentException(e.reason) }
                }
            } }
            outcome.getOrNull()?.takeIf { it.rejected.isNotEmpty() && it.accepted.isNotEmpty() }?.let {
                notice=describeRejections(files.size,it.rejected)
            }
            return outcome.mapCatching { it.toResult(files.size).getOrThrow() }
        }
        Box(Modifier.fillMaxSize().dragAndDropTarget(
            shouldStartDragAndDrop={ hooks.dropped!=null },
            target=object:DragAndDropTarget {
                override fun onDrop(event:DragAndDropEvent):Boolean {
                    val data=event.dragData() as? DragData.FilesList ?: return false
                    val dropped=classifyDropped(data.readFiles().mapNotNull(::fileFromDropUri))
                    if(dropped.isEmpty) return false
                    hooks.dropped?.invoke(dropped) ?: return false
                    return true
                }
            })) {
        App({ model.isFile },
            { report,done->
                scope.launch {
                    val file=chooseFiles("Select DA3 ONNX graph").firstOrNull()
                    done(withContext(Dispatchers.IO) { runCatching {
                        require(file!=null) { "Import cancelled." }
                        acquireGraphInWorker(model,"import-da3",file,report)
                    } })
                }
            },
            { report -> withContext(Dispatchers.IO) { acquireGraphInWorker(model,"download-da3",null,report) } },
            { foreground.isFile },
            { report -> withContext(Dispatchers.IO) { acquireGraphInWorker(foreground,"download-foreground",null,report) } },
            { report,done->
                scope.launch {
                    val file=chooseFiles("Select U²-Net foreground graph").firstOrNull()
                    done(withContext(Dispatchers.IO) { runCatching {
                        require(file!=null) { "Import cancelled." }
                        acquireGraphInWorker(foreground,"import-foreground",file,report)
                    } })
                }
            },
            { SkinTokensEngine.available() }, { SkinTokensEngine.unavailableReason() }, { SkinTokensEngine.installed(model) },
            { report -> withContext(Dispatchers.IO) { val c=kotlinx.coroutines.currentCoroutineContext();SkinTokensEngine.download(model,report){ c.ensureActive() } } },
            { report,done ->
                scope.launch {
                    val files=chooseFiles("Select all three SkinTokens GGUF files",true)
                    done(withContext(Dispatchers.IO) { runCatching {
                        SkinTokensEngine.importBundle(model,files.associate { file -> file.name to { file.inputStream() } },report)
                    } })
                }
            },
            { done->
                scope.launch { done(loadImages(chooseFiles("Select overlapping views",true).toList())) }
            },
            { bytes,done-> scope.launch { done(export("Export GLB",".glb","model.glb",bytes)) } },
            { bytes,done-> scope.launch { done(export("Export Colab job",".eejob","reconstruction.eejob",bytes)) } },
            { done->
                scope.launch {
                    val file=chooseFiles("Import Colab result").firstOrNull()
                    done(withContext(Dispatchers.IO) {
                        runCatching {
                            require(file!=null) { "Import cancelled." }
                            require(file.length() in 1..MAX_COLAB_RESULT_BYTES) { "Result exceeds import budget." }
                            file.inputStream().buffered().use(::readColabResult)
                        }
                    })
                }
            },
            { request->
                launchColabBrowser(request,openPanel={false},
                    openBrowser={uriHandler.openUri(COLAB_NOTEBOOK_URL)})
            },
            { done->
                scope.launch {
                    val result=try {
                        Result.success(withContext(Dispatchers.IO){authorizeDesktopColab()})
                    } catch(e:kotlinx.coroutines.CancellationException) { throw e }
                    catch(e:Exception) { Result.failure(e) }
                    done(result)
                }
            },
            { image ->
                val buffer=BufferedImage(IMAGE_SIZE,IMAGE_SIZE,BufferedImage.TYPE_INT_ARGB)
                buffer.setRGB(0,0,IMAGE_SIZE,IMAGE_SIZE,image.argb,0,IMAGE_SIZE)
                val encoded=ByteArrayOutputStream().also { ImageIO.write(buffer,"png",it) }.toByteArray()
                org.jetbrains.skia.Image.makeFromEncoded(encoded).toComposeImageBitmap()
            },{ png ->
                val decoded=ImageIO.read(png.inputStream()) ?: error("Invalid texture PNG.")
                decoded.getRGB(0,0,decoded.width,decoded.height,null,0,decoded.width)
            },true,
            { images,resolution,automaticMask,progress->reconstructInWorker(model,images,resolution,automaticMask,progress) },
            { shape,amount->reshapeModel(shape,amount) },
            store=store,
            controls={ controls ->
                hooks.addReferences=controls?.add
                hooks.exportGlb=controls?.export
                hooks.dropped=controls?.let { app -> { dropped -> scope.launch {
                    if(dropped.images.isNotEmpty()) loadImages(dropped.images).onSuccess(app.accept).onFailure { notice=it.message }
                    dropped.results.firstOrNull()?.let { file -> runCatching {
                        require(file.length() in 1..MAX_COLAB_RESULT_BYTES) { "Result exceeds import budget." }
                        withContext(Dispatchers.IO) { file.inputStream().buffered().use(::readColabResult) }
                    }.onSuccess(app.acceptResult).onFailure { notice=it.message } }
                } } }
            })
        notice?.let { SkippedFilesNotice(it) { notice=null } }
        }
    }
}
}

/** Bottom-centre note listing files a batch import skipped; dismissed by click or after ten seconds. */
@Composable
private fun SkippedFilesNotice(text:String,onDismiss:()->Unit) {
    LaunchedEffect(text) { delay(10_000);onDismiss() }
    Box(Modifier.fillMaxSize().padding(16.dp),contentAlignment=Alignment.BottomCenter) {
        BasicText(text,
            Modifier.semantics { liveRegion=LiveRegionMode.Polite }
                .background(Color(0xFF1C1C1C),RoundedCornerShape(8.dp))
                .border(1.dp,Color(0x33FFFFFF),RoundedCornerShape(8.dp))
                .clickable(onClick=onDismiss)
                .padding(horizontal=16.dp,vertical=12.dp),
            style=TextStyle(color=Color.White,fontSize=14.sp))
    }
}
