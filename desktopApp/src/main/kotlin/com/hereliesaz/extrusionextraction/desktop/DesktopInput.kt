package com.hereliesaz.extrusionextraction.desktop

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import java.io.File
import java.net.URI

/** Commands the desktop shell can issue to the shared App. Each needs a hook the App must provide. */
internal enum class DesktopCommand { AddReferences, ExportGlb, PrimaryAct }

/**
 * Maps a key press to a command. Ctrl on Windows/Linux, Cmd on macOS, with no other modifier:
 * O = add references, E = export GLB. Space and Enter are the Hero act, but only with no modifier at all.
 * Returns null for everything else, including key releases (a command fires once per press).
 */
internal fun commandFor(key: Key, type: KeyEventType, ctrl: Boolean, meta: Boolean, shift: Boolean, alt: Boolean, mac: Boolean): DesktopCommand? {
    if (type != KeyEventType.KeyDown) return null
    val command = if (mac) meta else ctrl
    val strayControl = if (mac) ctrl else meta
    if (command && !strayControl && !shift && !alt) return when (key) {
        Key.O -> DesktopCommand.AddReferences
        Key.E -> DesktopCommand.ExportGlb
        else -> null
    }
    if (!ctrl && !meta && !shift && !alt) return when (key) {
        Key.Spacebar, Key.Enter, Key.NumPadEnter -> DesktopCommand.PrimaryAct
        else -> null
    }
    return null
}

/**
 * Hooks through which the window chrome (menu bar, shortcuts, drop target) reaches the shared App.
 * The App registers none today, so the chrome items stay disabled and no key is consumed; once the App exposes
 * its actions it assigns them here and the chrome lights up without further desktop changes.
 */
internal class DesktopHooks {
    @Volatile var addReferences: (() -> Unit)? = null
    @Volatile var exportGlb: (() -> Unit)? = null
    @Volatile var primaryAct: (() -> Unit)? = null
    @Volatile var dropped: ((DroppedFiles) -> Unit)? = null

    fun handlerFor(command: DesktopCommand): (() -> Unit)? = when (command) {
        DesktopCommand.AddReferences -> addReferences
        DesktopCommand.ExportGlb -> exportGlb
        DesktopCommand.PrimaryAct -> primaryAct
    }
}

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "bmp", "gif", "webp", "tif", "tiff", "heic", "heif", "avif")

/** Files dropped on the window, sorted by what the app can do with them. Order within each group is kept. */
internal data class DroppedFiles(
    val images: List<File>,
    val results: List<File>,
    val models: List<File>,
    val jobs: List<File>,
    val ignored: List<File>,
) {
    val isEmpty get() = images.isEmpty() && results.isEmpty() && models.isEmpty() && jobs.isEmpty()
}

/** Sorts by extension: images, `.eeresult` Colab results, `.onnx`/`.gguf` models, `.eejob` jobs; anything else is ignored. Directories are ignored. */
internal fun classifyDropped(files: List<File>): DroppedFiles {
    val images = mutableListOf<File>(); val results = mutableListOf<File>(); val models = mutableListOf<File>()
    val jobs = mutableListOf<File>(); val ignored = mutableListOf<File>()
    for (file in files) {
        if (file.isDirectory) { ignored += file; continue }
        when (file.extension.lowercase()) {
            in IMAGE_EXTENSIONS -> images += file
            "eeresult" -> results += file
            "onnx", "gguf" -> models += file
            "eejob" -> jobs += file
            else -> ignored += file
        }
    }
    return DroppedFiles(images, results, models, jobs, ignored)
}

/** A `file:` URI from a drag payload to a File; null for any other scheme or an invalid URI. */
internal fun fileFromDropUri(uri: String): File? = try {
    URI(uri.trim()).takeIf { it.scheme.equals("file", ignoreCase = true) }?.let { File(it) }
} catch (_: Exception) { null }
