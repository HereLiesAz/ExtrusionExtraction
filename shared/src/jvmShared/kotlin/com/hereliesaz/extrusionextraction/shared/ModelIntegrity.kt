package com.hereliesaz.extrusionextraction.shared

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** An installed model file no longer matches the digest it was verified against at install time.
 * The user-writable models folder is not a trust boundary, so a file is re-checked when it is loaded.
 * The message says how to recover: remove the file and install it again.
 */
class ModelChecksumException(message:String):IllegalStateException(message)

private class VerifiedStamp(val size:Long,val modified:Long,val sha256:String)
/** Files whose digest was confirmed, keyed by canonical path. In-process only: a new process hashes again. */
private val verifiedModels=ConcurrentHashMap<String,VerifiedStamp>()

/** Hash [file] and require it to equal [sha256], unless it was already verified in this process and its
 * size and modification time are unchanged (so repeat generations do not re-read hundreds of megabytes).
 * [label] names the model in the error. [checkpoint] runs between read blocks so a long hash can be cancelled.
 *
 * The cache is keyed by (size, modification time): a same-user process that rewrites the file and restores
 * both would go unnoticed within the process lifetime. The residual window is also open between this check
 * and the native runtime reopening the path; neither widens what a same-user attacker could already do,
 * but the check is not a defence against one. It stops silent corruption and accidental substitution.
 */
fun verifyInstalledModel(file:File,sha256:String,label:String,checkpoint:()->Unit={}) {
    if(!file.isFile) throw ModelChecksumException("$label is not installed. Download or import it first.")
    val key=file.canonicalPath
    val size=file.length();val modified=file.lastModified()
    val known=verifiedModels[key]
    if(known!=null && known.size==size && known.modified==modified && known.sha256==sha256) return
    verifiedModels.remove(key)
    val actual=sha256Of(file,checkpoint)
    if(actual!=sha256) throw ModelChecksumException(
        "$label checksum mismatch (${file.name}): the installed file was changed or is corrupt. " +
        "Delete it and download or import it again.")
    // Cache only if the file did not change while it was being read.
    if(file.length()==size && file.lastModified()==modified) verifiedModels[key]=VerifiedStamp(size,modified,sha256)
}

/** Lowercase hex SHA-256 of [file], read in blocks with [checkpoint] between them. */
internal fun sha256Of(file:File,checkpoint:()->Unit={}):String {
    val digest=MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer=ByteArray(1024*1024)
        while(true) {
            checkpoint()
            val n=input.read(buffer)
            if(n<0) break
            digest.update(buffer,0,n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}

/** Forget cached verifications; used after reinstalling and by tests. */
internal fun forgetVerifiedModels() = verifiedModels.clear()

/** Verify the installed DA3 four-view graph against [MODEL_SHA256] before loading it. */
fun verifyInstalledDepthModel(model:File,checkpoint:()->Unit={}) =
    verifyInstalledModel(model,MODEL_SHA256,"DA3 model",checkpoint)

/** Verify the installed U²-Net graph against [SEGMENT_SHA256] before loading it. */
fun verifyInstalledSegmentation(model:File,checkpoint:()->Unit={}) =
    verifyInstalledModel(model,SEGMENT_SHA256,"Foreground model",checkpoint)
