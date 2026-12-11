package com.hereliesaz.extrusionextraction

import com.hereliesaz.aznavrail.updates.AzUpdateChecker

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.widget.Toast
import androidx.compose.ui.graphics.asImageBitmap
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.hereliesaz.extrusionextraction.shared.*
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Android and ChromeOS document-provider adapter. All inference remains in-process. */
class MainActivity:ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        // Check the installed channel asynchronously; no GitHub fallback for Play installs.
        if (BuildConfig.PUBLISHED_GITHUB_BUILD) {
            AzUpdateChecker.checkPublishedGitHubBuild(this, "HereLiesAz/ExtrusionExtraction")
        } else {
            AzUpdateChecker.check(this, "HereLiesAz/ExtrusionExtraction")
        }
        // Always dark: transparent bars with light icons over the black window background (theme ee_window_background).
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(Color.TRANSPARENT),navigationBarStyle=SystemBarStyle.dark(Color.TRANSPARENT))
        val model=File(filesDir,"models/da3.onnx")
        val foreground=segmentationFile(model)
        val store=FileWorkspaceStore(File(filesDir,"workspace.eew"))
        setContent {
            val scope=rememberCoroutineScope()
            val authorizeColab=rememberColabAuthorization(this@MainActivity)
            var modelDone by remember { mutableStateOf<((Result<Unit>)->Unit)?>(null) }
            var foregroundDone by remember { mutableStateOf<((Result<Unit>)->Unit)?>(null) }
            var modelReport by remember { mutableStateOf<((TransferProgress)->Unit)?>(null) }
            var foregroundReport by remember { mutableStateOf<((TransferProgress)->Unit)?>(null) }
            var learnedReport by remember { mutableStateOf<((TransferProgress)->Unit)?>(null) }
            var learnedDone by remember { mutableStateOf<((Result<Unit>)->Unit)?>(null) }
            var imagesDone by remember { mutableStateOf<((Result<List<ViewImage>>)->Unit)?>(null) }
            var resultDone by remember { mutableStateOf<((Result<Map<RigMode,GeneratedModel>>)->Unit)?>(null) }
            var saveDone by remember { mutableStateOf<((Result<Unit>)->Unit)?>(null) }
            var pending by remember { mutableStateOf<ByteArray?>(null) }
            val modelPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                val done=modelDone;modelDone=null
                val report=modelReport;modelReport=null
                scope.launch {
                    done?.invoke(withContext(Dispatchers.IO) { runCatching {
                        require(uri!=null) { "Import cancelled." }
                        installModel(contentResolver.openInputStream(uri) ?: error("Cannot open model."),model) { report?.invoke(TransferProgress("Importing DA3",it,null)) }
                    } })
                }
            }
            val foregroundPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                val done=foregroundDone;foregroundDone=null
                val report=foregroundReport;foregroundReport=null
                scope.launch {
                    done?.invoke(withContext(Dispatchers.IO) { runCatching {
                        require(uri!=null) { "Import cancelled." }
                        installSegmentation(contentResolver.openInputStream(uri) ?: error("Cannot open model."),foreground) { report?.invoke(TransferProgress("Importing U²-Net",it,4_574_861L)) }
                    } })
                }
            }
            val learnedPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                val done=learnedDone;learnedDone=null
                val report=learnedReport;learnedReport=null
                scope.launch { done?.invoke(withContext(Dispatchers.IO) { runCatching {
                    val files=uris.associate { uri ->
                        val name=contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)
                            ?.use { if(it.moveToFirst()) it.getString(0) else null } ?: error("Missing filename.")
                        name to { contentResolver.openInputStream(uri) ?: error("Cannot open $name") }
                    }
                    SkinTokensEngine.importBundle(model,files) { report?.invoke(it) }
                } }) }
            }
            val imagesPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                val done=imagesDone;imagesDone=null
                scope.launch {
                    // Each picked file decodes on its own: one bad file (corrupt, oversized, unsupported) is named
                    // and skipped instead of failing the whole batch with a generic message.
                    val outcome=withContext(Dispatchers.IO) { runCatching {
                        require(uris.size<=MAX_REFERENCES) { "Select at most $MAX_REFERENCES views." }
                        decodeBatch(uris.map { uri ->
                            uri to (contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)
                                ?.use { if(it.moveToFirst()) it.getString(0) else null } ?: "Image")
                        },{ it.second }) { (uri,name) -> decodeReference(uri,name) }
                    } }
                    outcome.getOrNull()?.takeIf { it.rejected.isNotEmpty() && it.accepted.isNotEmpty() }?.let {
                        Toast.makeText(this@MainActivity,describeRejections(uris.size,it.rejected),Toast.LENGTH_LONG).show()
                    }
                    done?.invoke(outcome.mapCatching { it.toResult(uris.size).getOrThrow() })
                }
            }
            fun completeExport(uri:android.net.Uri?) {
                val done=saveDone; val bytes=pending;saveDone=null;pending=null
                scope.launch {
                    done?.invoke(withContext(Dispatchers.IO) { runCatching {
                        require(uri!=null && bytes!=null) { "Export cancelled." }
                        (contentResolver.openOutputStream(uri,"wt") ?: error("Cannot open destination.")).use { it.write(bytes) }
                    } })
                }
            }
            val resultPicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                val done=resultDone;resultDone=null
                scope.launch {
                    done?.invoke(withContext(Dispatchers.IO) {
                        runCatching {
                            require(uri!=null) { "Import cancelled." }
                            (contentResolver.openInputStream(uri) ?: error("Cannot open result.")).buffered().use(::readColabResult)
                        }
                    })
                }
            }
            val saver=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/gltf-binary")) { completeExport(it) }
            val jobSaver=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { completeExport(it) }
            // The app draws edge to edge and applies the system-bar insets to its own chrome, not to the stage beneath it.
            run {
                App({ model.isFile },
                    { report,done->modelReport=report;modelDone=done;modelPicker.launch(arrayOf("*/*")) },
                    { report->withContext(Dispatchers.IO) { downloadModel(model,transfer=report) } },
                    { foreground.isFile },
                    { report->withContext(Dispatchers.IO) { downloadSegmentation(foreground,report) } },
                    { report,done->foregroundReport=report;foregroundDone=done;foregroundPicker.launch(arrayOf("*/*")) },
                    { SkinTokensEngine.available() }, { SkinTokensEngine.unavailableReason() }, { SkinTokensEngine.installed(model) },
                    { report->withContext(Dispatchers.IO) { val c=kotlinx.coroutines.currentCoroutineContext();SkinTokensEngine.download(model,report){ c.ensureActive() } } },
                    { report,done->learnedReport=report;learnedDone=done;learnedPicker.launch(arrayOf("*/*")) },
                    { done->imagesDone=done;imagesPicker.launch(arrayOf("image/*")) },
                    { bytes,done->pending=bytes;saveDone=done;saver.launch("model.glb") },
                    { bytes,done->pending=bytes;saveDone=done;jobSaver.launch("reconstruction.eejob") },
                    { done->resultDone=done;resultPicker.launch(arrayOf("*/*")) },
                    { request->openColabNotebook(this@MainActivity,request) },
                    authorizeColab,
                    { image->Bitmap.createBitmap(image.argb,IMAGE_SIZE,IMAGE_SIZE,Bitmap.Config.ARGB_8888).asImageBitmap() },
                    { png ->
                        val decoded=BitmapFactory.decodeByteArray(png,0,png.size) ?: error("Invalid texture PNG.")
                        try { IntArray(decoded.width*decoded.height).also {
                            decoded.getPixels(it,0,decoded.width,0,0,decoded.width,decoded.height)
                        } } finally { decoded.recycle() }
                    },false,
                    { images,resolution,automaticMask,progress->generateLocal(model,images,resolution,automaticMask,progress) },
                    { shape,amount->reshapeModel(shape,amount) },
                    store=store,
                    deviceFrame={ argb,w,h->Bitmap.createBitmap(argb,w,h,Bitmap.Config.ARGB_8888).asImageBitmap() },
                    reducedMotion=android.provider.Settings.Global.getFloat(contentResolver,android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f,
                    onWorking={ working->GenerationService.keepAlive(this@MainActivity,working) },
                    metered={ getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered })
            }
        }
    }

    /** One picked image, scaled to the reference grid with its EXIF orientation applied (BitmapFactory ignores it). */
    private fun decodeReference(uri:android.net.Uri,name:String):ViewImage {
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,bounds) }
        require(bounds.outWidth>0 && bounds.outHeight>0) { "Not a readable image" }
        require(bounds.outWidth.toLong()*bounds.outHeight<=40_000_000) { "Image exceeds pixel limit." }
        val options=BitmapFactory.Options().apply {
            inSampleSize=1
            while(maxOf(bounds.outWidth,bounds.outHeight)/inSampleSize>IMAGE_SIZE*2) inSampleSize*=2
        }
        val bitmap=contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,options) }
            ?: error("Cannot decode $name")
        try {
            val pixels=IntArray(bitmap.width*bitmap.height)
            bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
            val orientation=contentResolver.openInputStream(uri)?.use { readExifOrientation(it) } ?: EXIF_ORIENTATION_NORMAL
            val upright=applyExifOrientation(pixels,bitmap.width,bitmap.height,orientation)
            return fitReferenceImage(name,upright.width,upright.height,upright.pixels)
        } finally { bitmap.recycle() }
    }
}
