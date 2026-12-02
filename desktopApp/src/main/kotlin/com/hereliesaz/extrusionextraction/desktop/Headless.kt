package com.hereliesaz.extrusionextraction.desktop

import com.hereliesaz.extrusionextraction.shared.*
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.runBlocking

/** Headless notebook entry point using the production reconstruction engine and session. */
fun main(args: Array<String>) = runBlocking {
    val acceleration=parseReconstructionAcceleration(System.getenv("EE_COLAB_ONNX"),System.getenv("EE_COLAB_SKINTOKENS"))
    if(args.contentEquals(arrayOf("--check"))) {
        checkReconstructionRuntime(acceleration.onnx)
        println("ONNX execution probe passed: "+acceleration.onnx.name)
        check(SkinTokensEngine.available()) { "SkinTokens native runtime unavailable." }
        check(SkinTokensEngine.supports(acceleration.learnedRig)) { "Requested SkinTokens backend is not packaged: "+acceleration.learnedRig.name }
        println("SkinTokens build capability: "+acceleration.learnedRig.name+" (model execution not probed)")
        println("EE_WORKER_READY")
        return@runBlocking
    }
    val plan=parseHeadlessArgs(args)
    require(usableOutput(plan.output)) { "Choose a fresh or empty output directory." }
    try { execute(plan,acceleration) }
    catch(e:Throwable) {
        // A run that produced nothing must not block rerunning the same command.
        if(plan.output.isDirectory && plan.output.list().isNullOrEmpty()) plan.output.delete()
        throw e
    }
}

private suspend fun execute(plan:HeadlessPlan,acceleration:ReconstructionAcceleration) {
    val modelDir=plan.modelDir
    val output=plan.output
    require(modelDir.isDirectory || modelDir.mkdirs()) { "Cannot create model directory: $modelDir" }
    // Leftovers of earlier crashed or killed runs (partial model copies, staging folders, reconstruction exchange folders).
    sweepDesktopTemporaryFiles(modelDir)
    val job=if(plan.jobFile!=null) {
        val file=plan.jobFile
        require(file.isFile && file.length() in 16L..MAX_COLAB_JOB_BYTES.toLong()) { "Invalid job file size." }
        // Bound the read even if an external writer changes the file after the size check.
        val bytes=file.inputStream().use{it.readNBytes(MAX_COLAB_JOB_BYTES+1)}
        decodeColabJob(bytes)
    } else {
        println("Output: $output")
        ColabJob(plan.references.map(::decodeReference),plan.cells,plan.mask,plan.template,plan.learned)
    }
    // Fail early if the explicitly selected ONNX provider cannot execute a real graph.
    if(acceleration.onnx==OnnxDevice.CUDA) checkReconstructionRuntime(acceleration.onnx)
    val cells=job.cells
    val mask=job.mask
    val images=job.images
    val modes=buildList {
        if(job.template) add(RigMode.TEMPLATE)
        if(job.learned) add(RigMode.LEARNED)
    }
    val model = File(modelDir, "da3.onnx")
    fun report(message: String) { println(message) }
    fun transfer(progress:TransferProgress) {
        report(progress.label+": "+progress.completed+" bytes"+(progress.total?.let{" / "+it} ?: ""))
    }
    if (model.isFile) {
        report("Verifying DA3")
        installModel(model.inputStream(), model)
    } else downloadModel(model, ::report, ::transfer)
    if (mask && !images.all(::hasForegroundMask)) {
        val foreground = segmentationFile(model)
        if (foreground.isFile) installSegmentation(foreground.inputStream(), foreground)
        else downloadSegmentation(foreground, ::transfer)
    }
    check(output.isDirectory || output.mkdirs()) { "Cannot create output directory." }
    /** Publish only complete GLBs; preserve previous exports if a later variant fails. */
    fun publish(name: String, bytes: ByteArray) {
        val temporary = Files.createTempFile(output.toPath(), "model-", ".part")
        try {
            Files.write(temporary, bytes)
            Files.move(temporary, File(output, name).toPath(), StandardCopyOption.ATOMIC_MOVE)
            report("Exported $name")
        } finally { Files.deleteIfExists(temporary) }
    }
    // Keep completed payloads on disk, not all meshes in memory. Replace the public bundle
    // only after a complete new variant has been staged; older successful results survive.
    val staging=Files.createTempDirectory(output.toPath(),".packets-").toFile()
    val packets=linkedMapOf<RigMode,File>()
    val bundleFailures=mutableListOf<String>()
    fun publishResult(mode:RigMode,model:GeneratedModel) {
        try {
            packets[mode]=publishColabBundle(staging,output,packets,mode,model)
            report("Updated importable reconstruction.eeresult")
        } catch(e:Exception) {
            val message="Result bundle $mode: ${e.message ?: e.javaClass.simpleName}"
            bundleFailures.add(message);System.err.println(message)
        }
    }
    val failures=try {
        // Detail fallback always applies; viewpoint ordering only when references were not already ordered
        // by the user in the app (.eejob files carry an explicit order that is never overridden).
        val session=generateLocal(model,images,cells,mask,acceleration,::report,
            ReconstructionOptions(autoOrder=!plan.orderedByUser,detailFallback=true,skipUnalignable=true))
        try {
            report(if(session.notes.isEmpty()) "No adjustments were needed." else "Adjustments made:\n"+session.notes.joinToString("\n") { "  • "+it })
            publish("unrigged.glb",session.base.glb)
            publishResult(RigMode.NONE,session.base)
            runRigVariants(modes) { mode->
                if(mode==RigMode.LEARNED) {
                    check(SkinTokensEngine.supports(acceleration.learnedRig)) { "Requested SkinTokens backend is not packaged: "+acceleration.learnedRig.name }
                    if(!SkinTokensEngine.installed(model)) {
                        report("Acquiring verified SkinTokens models")
                        SkinTokensEngine.download(model,::transfer)
                    }
                }
                val variant=session.createVariant(mode,::report)
                publish(if(mode==RigMode.TEMPLATE)"humanoid.glb" else "skintokens.glb",variant.glb)
                publishResult(mode,variant)
            }
        } finally { session.close() }
    } finally { staging.deleteRecursively() }
    check(failures.isEmpty() && bundleFailures.isEmpty()) { (failures+bundleFailures).joinToString("; ") }
}

/** Stage [model] as the Colab (EER1) packet for [mode] in [staging] and atomically replace
 * `reconstruction.eeresult` in [output] with the envelope of [packets] plus this one. The packet is
 * written through [writeColabModelPacket], so a baked normal map never reaches an EER1 result (the app
 * and web importers reject it). On failure nothing is published and the staged packet is removed;
 * the caller records the packet only on success. Returns the staged packet file.
 */
internal fun publishColabBundle(staging:File,output:File,packets:Map<RigMode,File>,mode:RigMode,model:GeneratedModel):File {
    val packet=File(staging,mode.name)
    val temporary=File(staging,"bundle.part")
    try {
        java.io.DataOutputStream(packet.outputStream().buffered()).use { writeColabModelPacket(it,model) }
        temporary.outputStream().buffered().use { writeColabResult(it,packets+(mode to packet)) }
        Files.move(temporary.toPath(),File(output,"reconstruction.eeresult").toPath(),
            StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        return packet
    } catch(e:Exception) {
        packet.delete()
        throw e
    } finally { temporary.delete() }
}

/** Independent variants preserve completed exports. Cancellation is never treated as an ordinary failure. */
internal suspend fun runRigVariants(modes: List<RigMode>, operation: suspend (RigMode) -> Unit): List<String> {
    val failures = mutableListOf<String>()
    for (mode in modes) {
        try { operation(mode) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) {
            val message = "$mode: ${e.message ?: e.javaClass.simpleName}"
            failures.add(message)
            System.err.println(message)
        }
    }
    return failures
}
