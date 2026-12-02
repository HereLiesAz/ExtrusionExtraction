package com.hereliesaz.extrusionextraction.shared

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Immutable identities from the publisher's verified SHA256SUMS commit,
 * cross-checked with MANIFEST.json and each F16 file's SHA256 metadata.
 * Neither the downloader nor the installed model may supply its own trust pins.
 */
internal const val SKIN_TOKENS_REVISION = "2c55d38ffe01871c6956103926cc4a40bd7acc8a"
internal data class SkinTokensComponent(val name:String,val bytes:Long,val sha256:String)
internal val skinTokensComponents = listOf(
    SkinTokensComponent("mesh-encoder.gguf",57813184L,"532710809e3db6c54389dd6489c2aa3c768244868b9c197198d06fa664214527"),
    SkinTokensComponent("tokenrig.gguf",948562656L,"933529dc0e550fd499e2e1ae1c574c6d5852047c04832e7207304e184901ed82"),
    SkinTokensComponent("skin-vae.gguf",244014784L,"dcd5859ac89bae62bcfd6b7823f9d0e2393b22364bcb19f84c1109af8e07455e")
)

/** Verify exact length and digest while optionally copying into a private staging file.
 * The caller owns both streams; no partially verified data may be published.
 */
internal fun verifySkinTokensStream(input:InputStream,component:SkinTokensComponent,
                                    output:OutputStream?=null,transfer:(Long)->Unit={},checkpoint:()->Unit={}) {
    val digest=MessageDigest.getInstance("SHA-256")
    val buffer=ByteArray(1024*1024)
    var total=0L
    while(true) {
        checkpoint()
        val n=input.read(buffer)
        if(n<0) break
        total+=n
        require(total<=component.bytes) { "GGUF length mismatch: ${component.name}" }
        digest.update(buffer,0,n)
        output?.write(buffer,0,n)
        transfer(total)
    }
    require(total==component.bytes) { "GGUF length mismatch: ${component.name}" }
    val actual=digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    require(actual==component.sha256) { "GGUF checksum mismatch: ${component.name}" }
}

/** Cheap readiness check; cryptographic verification still precedes every inference. */
internal fun skinTokensBundlePresent(folder:File):Boolean = skinTokensComponents.all {
    val file=File(folder,it.name)
    file.isFile && file.length()==it.bytes
}

/** What is on disk for the learned-rig bundle, as far as the question was asked.
 * [NOT_INSTALLED]: no bundle files at all. [INSTALLED]: every file has its exact length and no earlier check
 * in this process found it damaged (a size-only answer; [SkinTokensEngine.verifyInstalled] hashes it).
 * [DAMAGED]: some files exist but the set is incomplete or a wrong length, or a checksum failed. The UI should
 * offer reinstall, which replaces the damaged folder atomically; the user does not have to delete it first.
 */
enum class SkinTokensBundleState { NOT_INSTALLED, INSTALLED, DAMAGED }

/** Bundle folders (canonical path) a checksum check has failed on. In-process; cleared by a successful install. */
private val damagedBundles=ConcurrentHashMap.newKeySet<String>()

internal fun markSkinTokensDamaged(folder:File) { damagedBundles.add(folder.canonicalPath) }
internal fun skinTokensMarkedDamaged(folder:File):Boolean = folder.canonicalPath in damagedBundles

/** Size-only classification of [folder] against [components]; honours an earlier in-process damage mark. */
internal fun skinTokensBundleState(folder:File,components:List<SkinTokensComponent> = skinTokensComponents):SkinTokensBundleState {
    val present=components.count { File(folder,it.name).exists() }
    if(present==0 && !skinTokensMarkedDamaged(folder)) return SkinTokensBundleState.NOT_INSTALLED
    val complete=components.all { File(folder,it.name).let { f->f.isFile && f.length()==it.bytes } }
    return if(complete && !skinTokensMarkedDamaged(folder)) SkinTokensBundleState.INSTALLED else SkinTokensBundleState.DAMAGED
}

/** Hash every component of the installed bundle (cached by size and modification time, like the ONNX models).
 * On a mismatch the bundle is marked damaged and [ModelChecksumException] says how to recover.
 * Returns normally only for an intact bundle. Cost on a cold cache: reading about 1.25 GB; do not call on a UI thread.
 */
internal fun verifySkinTokensBundle(folder:File,components:List<SkinTokensComponent> = skinTokensComponents,checkpoint:()->Unit={}) {
    for(component in components) {
        try { verifyInstalledModel(File(folder,component.name),component.sha256,"SkinTokens ${component.name}",checkpoint) }
        catch(e:ModelChecksumException) {
            markSkinTokensDamaged(folder)
            throw ModelChecksumException("The installed SkinTokens bundle is damaged (${component.name}). " +
                "Reinstall it from the model panel; the damaged copy is replaced in one step. (${e.message})")
        }
    }
}

/** Verify every component as it is read into a private staging folder, then replace [destination] atomically.
 * An existing (possibly damaged) bundle is moved aside first and restored if publishing fails, so a failed
 * reinstall never leaves the user with no bundle. Clears the damaged mark and cached verifications on success.
 * [read] must call its consumer with the component's bytes.
 */
internal fun installSkinTokensBundle(destination:File,components:List<SkinTokensComponent>,transfer:(TransferProgress)->Unit,
                                     checkpoint:()->Unit,read:(SkinTokensComponent,(InputStream)->Unit)->Unit) {
    check(destination.parentFile.isDirectory || destination.parentFile.mkdirs())
    val staging=Files.createTempDirectory(destination.parentFile.toPath(),"skintokens-").toFile()
    val total=components.sumOf{it.bytes}
    var completed=0L
    var backup:File?=null
    try {
        for(component in components) {
            checkpoint()
            val file=File(staging,component.name)
            read(component) { input ->
                file.outputStream().buffered().use { out ->
                    verifySkinTokensStream(input,component,out,{ bytes ->
                        transfer(TransferProgress("Acquiring SkinTokens: ${component.name}",completed+bytes,total))
                    },checkpoint)
                }
            }
            completed+=component.bytes
        }
        checkpoint()
        if(destination.exists()) {
            val previous=Files.createTempDirectory(destination.parentFile.toPath(),"skintokens-backup-").toFile()
            previous.delete()
            Files.move(destination.toPath(),previous.toPath(),StandardCopyOption.ATOMIC_MOVE)
            backup=previous
        }
        try {
            Files.move(staging.toPath(),destination.toPath(),StandardCopyOption.ATOMIC_MOVE)
        } catch(e:Exception) {
            backup?.let { Files.move(it.toPath(),destination.toPath(),StandardCopyOption.ATOMIC_MOVE) }
            throw e
        }
        backup?.deleteRecursively()
        damagedBundles.remove(destination.canonicalPath)
        forgetVerifiedModels()
    } finally { staging.deleteRecursively() }
}

/** A source of "how much memory could a new native allocation use right now". `null` means unknown. */
fun interface MemoryProbe { fun availableBytes():Long? }

/** The learned rig loads about 1.25 GB of weights. Peak resident use during inference is UNMEASURED
 * (see docs/SKINTOKENS.md); this is a pre-flight floor, not a measurement: weights plus a fixed working margin. */
internal const val SKIN_TOKENS_WORKING_MARGIN_BYTES = 512L*1024*1024

/** Thrown before the native runtime is invoked when the machine reports less available memory than the floor. */
class SkinTokensMemoryException(message:String):IllegalStateException(message)

/** Default probe: Linux/Android `MemAvailable` from /proc/meminfo, else the JDK's physical-memory bean via
 * reflection (absent on Android), else `null` (unknown, never blocks). Java heap sizes are deliberately not used:
 * the weights live outside the heap, so `Runtime.maxMemory` would wrongly block Android. */
internal fun systemMemoryProbe(meminfo:File=File("/proc/meminfo")):MemoryProbe = MemoryProbe {
    try {
        meminfo.takeIf{it.isFile}?.useLines { lines ->
            lines.firstOrNull{it.startsWith("MemAvailable:")}?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull()?.times(1024)
        } ?: run {
            val bean=Class.forName("java.lang.management.ManagementFactory").getMethod("getOperatingSystemMXBean").invoke(null)
            listOf("getFreeMemorySize","getFreePhysicalMemorySize").firstNotNullOfOrNull { name->
                try { bean.javaClass.getMethod(name).apply{isAccessible=true}.invoke(bean) as? Long } catch(_:Exception) { null }
            }
        }
    } catch(_:Exception) { null } catch(_:LinkageError) { null }
}

/** Null if the learned rig may proceed, else a user-facing message. Unknown availability proceeds. */
internal fun skinTokensMemoryShortfall(probe:MemoryProbe,components:List<SkinTokensComponent> = skinTokensComponents):String? {
    val needed=components.sumOf{it.bytes}+SKIN_TOKENS_WORKING_MARGIN_BYTES
    val available=probe.availableBytes() ?: return null
    if(available>=needed) return null
    fun gb(b:Long)="%.1f GB".format(b/1_000_000_000.0)
    return "Not enough memory for the learned rig: about ${gb(available)} available, at least ${gb(needed)} needed " +
        "(the weights alone are ${gb(components.sumOf{it.bytes})}). Close other applications and try again, " +
        "or choose the humanoid template rig, which needs no model."
}
