package com.hereliesaz.extrusionextraction.shared

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Directory name under the home directory that holds installed models for the desktop app and the headless worker. */
const val MODEL_HOME_DIRECTORY = ".extrusionextraction"

/** The directory older desktop builds used; read once and migrated, never written. */
const val LEGACY_MODEL_HOME_DIRECTORY = ".extrusion-extraction"

/** Environment variable that overrides the model directory (headless / notebooks). */
const val MODELS_DIR_ENV = "EE_MODELS_DIR"

/**
 * THE model directory for the desktop app and the headless worker. Pure: it resolves a path and touches nothing.
 * [env] `EE_MODELS_DIR` wins when set and non blank; otherwise `<home>/.extrusionextraction/models`.
 */
fun defaultModelDirectory(
    home: File = File(System.getProperty("user.home")),
    env: Map<String, String> = System.getenv(),
): File = env[MODELS_DIR_ENV]?.takeIf { it.isNotBlank() }?.let(::File) ?: File(home, "$MODEL_HOME_DIRECTORY/models")

/** The pre-audit desktop location: `<home>/.extrusion-extraction/models`. */
fun legacyModelDirectory(home: File = File(System.getProperty("user.home"))): File =
    File(home, "$LEGACY_MODEL_HOME_DIRECTORY/models")

/**
 * Moves models installed at the legacy location into [target] so nobody downloads ~1.7 GB twice. Files already
 * present in [target] win and are never overwritten. A same-filesystem move is atomic per file; across
 * filesystems the file is copied then the original removed. Empty legacy directories are pruned.
 * Returns the number of files moved. Failures on one file are left in place (still readable by older builds) and do
 * not abort the rest; they are returned as messages through [onProblem].
 */
fun migrateLegacyModels(legacy: File, target: File, onProblem: (String) -> Unit = {}): Int {
    if (!legacy.isDirectory || legacy.canonicalFile == target.canonicalFile) return 0
    var moved = 0
    val files = legacy.walkTopDown().filter { it.isFile }.toList()
    for (source in files) {
        val destination = File(target, source.relativeTo(legacy).path)
        if (destination.exists()) continue
        try {
            Files.createDirectories(destination.parentFile.toPath())
            try {
                Files.move(source.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                val staging = File(destination.parentFile, ".${destination.name}.migrating")
                try {
                    Files.copy(source.toPath(), staging.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
                } finally { staging.delete() }
                Files.delete(source.toPath())
            }
            moved++
        } catch (e: IOException) {
            onProblem("Could not migrate ${source.path}: ${e.message}")
        }
    }
    // Prune now-empty directories, deepest first, then the legacy parent when nothing else lives there.
    legacy.walkBottomUp().filter { it.isDirectory }.forEach { it.delete() }
    legacy.parentFile?.takeIf { it.name == LEGACY_MODEL_HOME_DIRECTORY }?.delete()
    return moved
}

/** [defaultModelDirectory] after migrating any legacy install under [home]. Skipped when `EE_MODELS_DIR` is set. */
fun migratedModelDirectory(
    home: File = File(System.getProperty("user.home")),
    env: Map<String, String> = System.getenv(),
    onProblem: (String) -> Unit = {},
): File {
    val target = defaultModelDirectory(home, env)
    if (env[MODELS_DIR_ENV].isNullOrBlank()) migrateLegacyModels(legacyModelDirectory(home), target, onProblem)
    return target
}
