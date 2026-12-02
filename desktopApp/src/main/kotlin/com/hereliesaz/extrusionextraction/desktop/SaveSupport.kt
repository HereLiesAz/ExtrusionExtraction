package com.hereliesaz.extrusionextraction.desktop

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** [file] with [extension] (".glb") guaranteed; an existing matching extension is kept in whatever case. */
internal fun withExtension(file: File, extension: String): File =
    if (file.name.endsWith(extension, ignoreCase = true)) file else File(file.path + extension)

/** What to do with a path the save dialog returned. */
internal sealed interface SaveDecision {
    /** The OS dialog already confirmed overwriting exactly this path (or it does not exist yet). */
    data class Write(val file: File) : SaveDecision
    /** Appending the extension produced a different, existing file the OS never asked about. */
    data class Reprompt(val resolved: File) : SaveDecision
}

/**
 * The save dialog confirms overwrite only for the name the person typed. When that name lacks [extension],
 * writing `name+extension` could silently replace an existing file, so ask the dialog again, preselected with the
 * resolved name, and let the OS do the confirmation.
 */
internal fun decideSave(chosen: File, extension: String, exists: (File) -> Boolean = File::exists): SaveDecision {
    val resolved = withExtension(chosen, extension)
    return if (resolved == chosen || !exists(resolved)) SaveDecision.Write(resolved) else SaveDecision.Reprompt(resolved)
}

/** Dialog rounds allowed before giving up; each round after the first is preselected with a name that already carries the extension. */
internal const val MAX_SAVE_ROUNDS = 5

/**
 * Drives [prompt] (a save dialog: initial file name and directory in, chosen file or null for cancel out)
 * until the chosen path can be written without an unconfirmed overwrite. Returns null on cancel.
 */
internal fun resolveSaveTarget(
    extension: String,
    defaultName: String,
    exists: (File) -> Boolean = File::exists,
    prompt: (name: String, directory: File?) -> File?,
): File? {
    var name = defaultName
    var directory: File? = null
    repeat(MAX_SAVE_ROUNDS) {
        val chosen = prompt(name, directory) ?: return null
        when (val decision = decideSave(chosen, extension, exists)) {
            is SaveDecision.Write -> return decision.file
            is SaveDecision.Reprompt -> { name = decision.resolved.name; directory = decision.resolved.absoluteFile.parentFile }
        }
    }
    throw IOException("Choose a file name ending in $extension.")
}

/**
 * Writes through a temporary file in the destination directory and renames it into place, so a failure part way
 * (disk full, crash, cancelled stream) leaves any previous file intact. The temp file is removed on failure.
 */
internal fun writeAtomically(destination: File, write: (OutputStream) -> Unit) {
    val target = destination.absoluteFile
    val directory = target.parentFile ?: throw IOException("No directory for ${target.path}")
    Files.createDirectories(directory.toPath())
    val temp = Files.createTempFile(directory.toPath(), ".${target.name}.", ".tmp")
    try {
        Files.newOutputStream(temp).use { stream ->
            write(stream)
            stream.flush()
        }
        // Flush file contents to disk before the rename makes them visible under the final name.
        java.nio.channels.FileChannel.open(temp, java.nio.file.StandardOpenOption.WRITE).use { it.force(true) }
        try {
            Files.move(temp, target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        Files.deleteIfExists(temp)
    }
}

internal fun writeAtomically(destination: File, bytes: ByteArray) = writeAtomically(destination) { it.write(bytes) }
