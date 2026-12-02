package com.hereliesaz.extrusionextraction.shared

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.atomic.AtomicBoolean

/** A leftover is stale once nothing in it has been modified for this long. Live work rewrites its files constantly. */
const val STALE_TEMP_MILLIS=60L*60*1000
/** Resumable partial model downloads are kept far longer: resuming them is their whole purpose. */
const val STALE_RESUME_MILLIS=7L*24*60*60*1000

/** What a sweep removed and what it could not remove (a path per entry), for logging. */
class SweepReport(val removed:List<String>,val failed:List<String>)

private class SweepRule(val name:Regex,val directory:Boolean,val maxAgeMillis:Long)

/** Entries in the models folder. `skintokens-f16` (the installed bundle) and installed `*.onnx` models never match. */
private val modelFolderRules=listOf(
    SweepRule(Regex("model-\\d+\\.part"),false,STALE_TEMP_MILLIS),                   // installVerifiedGraph copy (up to 600 MB)
    SweepRule(Regex("skintokens-\\d+"),true,STALE_TEMP_MILLIS),                      // SkinTokens staging (up to 1.25 GB)
    SweepRule(Regex("skintokens-backup-\\d+"),true,STALE_TEMP_MILLIS),               // previous bundle held during a replace
    SweepRule(Regex("\\.ee-acquire-\\d+"),true,STALE_TEMP_MILLIS),                   // desktop import/verify staging
    SweepRule(Regex("\\.ee-acquire-download-.+"),true,STALE_RESUME_MILLIS),          // desktop resumable download staging
    SweepRule(Regex(".+\\.onnx\\.part(\\.meta)?"),false,STALE_RESUME_MILLIS)         // resumable download partial and its record
)
/** Entries in the system temporary folder: the desktop reconstruction worker's exchange folder (the user's reference pixels). */
private val tempFolderRules=listOf(SweepRule(Regex("ee-reconstruction-\\d+"),true,STALE_TEMP_MILLIS))

private fun isLink(file:File)=Files.isSymbolicLink(file.toPath())

/** Newest modification time of [file] and, for a directory, everything inside it. Symbolic links are not followed. */
private fun newestModified(file:File):Long {
    var newest=file.lastModified()
    if(!isLink(file) && file.isDirectory) file.listFiles()?.forEach { newest=maxOf(newest,newestModified(it)) }
    return newest
}

/** Delete [file]; a directory's contents first. A symbolic link is removed itself, never followed. */
private fun deleteTree(file:File):Boolean {
    if(!isLink(file) && file.isDirectory) file.listFiles()?.forEach { deleteTree(it) }
    return file.delete()
}

/** Remove abandoned temporary data that a crash, a kill or a closed window left behind: partial model copies
 * (`model-*.part`), SkinTokens staging and backup folders (`skintokens-*`), desktop staging (`.ee-acquire-*`) in
 * [modelsDir]; resumable download partials after [STALE_RESUME_MILLIS]; and the reconstruction exchange folders
 * (`ee-reconstruction-*`, which hold the user's reference pixels and result packets) in [tempDir].
 *
 * Only entries whose names match those patterns exactly and whose newest modification (anywhere inside) is
 * older than the rule's age are touched; installed models and the installed SkinTokens bundle are never matched.
 * [keep] vetoes an entry (the desktop uses it to spare a folder owned by a live process). Symbolic links are
 * removed, not followed. Failures are reported, not thrown.
 *
 * Call it once at startup on every platform. Desktop does so from the worker launcher; the Android adapter
 * should call [sweepStaleTemporaryFilesOnce] from application start with the app's models folder and cache dir.
 */
fun sweepStaleTemporaryFiles(modelsDir:File?,tempDir:File?=File(System.getProperty("java.io.tmpdir")),
                             now:Long=System.currentTimeMillis(),keep:(File)->Boolean={ false }):SweepReport {
    val removed=mutableListOf<String>();val failed=mutableListOf<String>()
    fun sweep(folder:File?,rules:List<SweepRule>) {
        val entries=folder?.takeIf { it.isDirectory }?.listFiles() ?: return
        for(entry in entries) {
            val rule=rules.firstOrNull { it.name.matches(entry.name) } ?: continue
            if(!isLink(entry) && entry.isDirectory!=rule.directory) continue
            if(now-newestModified(entry)<rule.maxAgeMillis || keep(entry)) continue
            if(deleteTree(entry)) removed.add(entry.path) else failed.add(entry.path)
        }
    }
    try { sweep(modelsDir,modelFolderRules);sweep(tempDir,tempFolderRules) }
    catch(e:SecurityException) { failed.add(e.message ?: "access denied") }
    return SweepReport(removed,failed)
}

private val swept=AtomicBoolean(false)

/** [sweepStaleTemporaryFiles] at most once per process; later calls return null. */
fun sweepStaleTemporaryFilesOnce(modelsDir:File?,tempDir:File?=File(System.getProperty("java.io.tmpdir")),
                                 keep:(File)->Boolean={ false }):SweepReport? =
    if(swept.compareAndSet(false,true)) sweepStaleTemporaryFiles(modelsDir,tempDir,keep=keep) else null

/** Test hook: allow [sweepStaleTemporaryFilesOnce] to run again. */
internal fun resetSweepOnce() { swept.set(false) }

/** Make [file] (normally a private working folder) readable, writable and searchable by its owner only.
 * Sets rwx------ on POSIX file systems, even if the umask or an inherited default allowed more; elsewhere (Windows)
 * falls back to the owner-only `java.io.File` permission bits, which are best effort. Returns whether it applied.
 */
fun restrictToOwner(file:File):Boolean {
    try {
        Files.setPosixFilePermissions(file.toPath(),PosixFilePermissions.fromString("rwx------"))
        return true
    } catch(_:UnsupportedOperationException) {
    } catch(_:IOException) { }
    return restrictToOwnerBestEffort(file)
}

/** The portable fallback for [restrictToOwner]: clear everyone's bits, then grant the owner's. */
internal fun restrictToOwnerBestEffort(file:File):Boolean {
    val cleared=file.setReadable(false,false) and file.setWritable(false,false) and file.setExecutable(false,false)
    val granted=file.setReadable(true,true) and file.setWritable(true,true) and file.setExecutable(true,true)
    return cleared && granted
}
