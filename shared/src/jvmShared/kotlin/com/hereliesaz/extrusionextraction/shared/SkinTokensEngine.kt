package com.hereliesaz.extrusionextraction.shared

import java.io.File

/** Runtime and bundle acquisition are shared by Android/ChromeOS and desktop.
 * Native libraries are packaged with the app, never downloaded as model data.
 * Model identities are fixed in the shared SkinTokensBundle contract.
 */
object SkinTokensEngine {
    private val nativeFailure:String? by lazy {
        try {
            val resources=System.getProperty("compose.application.resources.dir")
            if(resources!=null) {
                // Libraries are shipped by the native build, never by model acquisition.
                System.load(File(resources,System.mapLibraryName("skintokens")).absolutePath)
                System.load(File(resources,System.mapLibraryName("ee_skintokens")).absolutePath)
            } else System.loadLibrary("ee_skintokens")
            if(nativeAbi()==1) null else "Incompatible SkinTokens native ABI."
        } catch(e:LinkageError) { e.message ?: "Native library linkage failed." }
        catch(e:SecurityException) { e.message ?: "Native library access denied." }
    }
    /** Only offer acquisition when a compatible packaged native runtime exists. */
    fun available():Boolean = nativeFailure==null
    /** Build capability only: an actual Vulkan model load must still find a usable device. */
    fun supports(device:LearnedRigDevice):Boolean = available() && when(device) {
        LearnedRigDevice.CPU->true
        LearnedRigDevice.VULKAN->try { nativeVulkanBuilt() } catch(_:LinkageError) { false }
    }
    /** Actual load failure, including missing native dependencies and ABI mismatches. */
    fun unavailableReason():String? = nativeFailure
    private fun directory(depthModel:File)=File(depthModel.parentFile,"skintokens-f16")
    /** Cheap readiness for the UI: packaged runtime, every file at its exact length, and not found damaged earlier
     * in this process. It does NOT hash; [verifyInstalled] does, and [rig] always checks before inference.
     * A same-size corrupt file therefore reads as installed until the first [verifyInstalled] or [rig].
     */
    fun installed(depthModel:File):Boolean = available() && bundleState(depthModel)==SkinTokensBundleState.INSTALLED
    /** Size-only state of the bundle on disk, for deciding between "Download", "Ready" and "Reinstall".
     * [SkinTokensBundleState.DAMAGED] covers an incomplete or wrong-length set and any bundle a checksum
     * check failed on; reinstalling replaces it atomically. Cheap; safe on a UI thread.
     */
    fun bundleState(depthModel:File):SkinTokensBundleState = skinTokensBundleState(directory(depthModel))
    /** Full integrity check: hashes all three files (about 1.25 GB cold; cached by size and modification time
     * afterwards). Returns [SkinTokensBundleState.DAMAGED] and remembers it on any mismatch, so [installed]
     * turns false and the UI can offer reinstall. Run on an IO thread. [checkpoint] may throw to cancel.
     */
    fun verifyInstalled(depthModel:File,checkpoint:()->Unit={}):SkinTokensBundleState {
        val state=bundleState(depthModel)
        if(state!=SkinTokensBundleState.INSTALLED) return state
        return try { verifySkinTokensBundle(directory(depthModel),checkpoint=checkpoint);SkinTokensBundleState.INSTALLED }
        catch(_:ModelChecksumException) { SkinTokensBundleState.DAMAGED }
    }
    /** Where [rig] and [requireMemory] read available memory. Defaults to the platform's own figure
     * (`MemAvailable` on Linux and Android, the JDK bean on other desktops, otherwise unknown, which never blocks).
     * A host with a better figure, for example Android's `ActivityManager.MemoryInfo.availMem`, may replace it.
     */
    @Volatile var memoryProbe:MemoryProbe=systemMemoryProbe()
    /** Pre-flight: throws [SkinTokensMemoryException] with a user-facing message when available memory is below
     * the weights plus a fixed margin. A floor, not a measurement of peak use, which has not been measured.
     */
    fun requireMemory() { skinTokensMemoryShortfall(memoryProbe)?.let { throw SkinTokensMemoryException(it) } }
    /** Explicit one-time HTTPS acquisition, with a complete atomic bundle install.
     * Every component is checked against the independently packaged digest before publication.
     */
    @Synchronized
    fun download(depthModel:File,transfer:(TransferProgress)->Unit={},checkpoint:()->Unit={}) {
        acquire(depthModel,transfer,checkpoint) { component,consume ->
            downloadVerifiedGraph("https://huggingface.co/LocalAI-io/SkinTokens-GGUF/resolve/$SKIN_TOKENS_REVISION/F16/${component.name}",checkpoint=checkpoint,install=consume)
        }
    }

    /** Import exactly the three pinned GGUF files using platform-owned input streams. */
    @Synchronized
    fun importBundle(depthModel:File,files:Map<String,()->java.io.InputStream>,transfer:(TransferProgress)->Unit={}) {
        require(files.keys==skinTokensComponents.map{it.name}.toSet()) { "Select all three pinned SkinTokens GGUF files." }
        acquire(depthModel,transfer,{}) { component,consume -> files.getValue(component.name)().use(consume) }
    }

    /** Verify all components in staging before replacing the installed (or damaged) bundle atomically. */
    private fun acquire(depthModel:File,transfer:(TransferProgress)->Unit,checkpoint:()->Unit,
                        read:(SkinTokensComponent,(java.io.InputStream)->Unit)->Unit) {
        check(available()){unavailableReason() ?: "SkinTokens native runtime unavailable."}
        installSkinTokensBundle(directory(depthModel),skinTokensComponents,transfer,checkpoint,read)
    }
    /** Predict joints and weights for the original indexed mesh, never modifying its textures or vertices. */
    fun rig(depthModel:File,mesh:Mesh,checkpoint:()->Unit):Rig =
        rig(depthModel,mesh,LearnedRigDevice.CPU,checkpoint)

    /** Never substitute CPU for an explicit Vulkan request. CPU JNI stays ABI-compatible. */
    @Synchronized
    fun rig(depthModel:File,mesh:Mesh,device:LearnedRigDevice,checkpoint:()->Unit):Rig {
        check(supports(device)) { "Requested SkinTokens backend is not packaged: "+device.name }
        check(installed(depthModel)){
            if(bundleState(depthModel)==SkinTokensBundleState.DAMAGED) "The installed SkinTokens bundle is damaged. Reinstall it from the model panel."
            else "Install the verified SkinTokens bundle first."
        }
        requireMemory()
        val folder=directory(depthModel)
        // Cached by size and modification time, so repeat inferences do not re-read 1.25 GB; a changed file is
        // hashed again. This runs immediately before the native open. A same-user process that swaps a file in
        // the instant after the check and before the runtime opens it is not defended against (TOCTOU window).
        verifySkinTokensBundle(folder,checkpoint=checkpoint)
        val xyz=FloatArray(mesh.vertices.size*3)
        for((i,v) in mesh.vertices.withIndex()){if(i%2048==0)checkpoint();xyz[i*3]=v.x;xyz[i*3+1]=v.y;xyz[i*3+2]=v.z}
        checkpoint()
        val packet=when(device) {
            LearnedRigDevice.CPU->predict(folder.absolutePath,xyz,mesh.indices)
            LearnedRigDevice.VULKAN->predictVulkan(folder.absolutePath,xyz,mesh.indices)
        }
        checkpoint()
        return decodeLearnedRig(packet,mesh.vertices.size)
    }
    private external fun nativeAbi():Int
    private external fun nativeVulkanBuilt():Boolean
    private external fun predictVulkan(bundle:String,positions:FloatArray,triangles:IntArray):FloatArray
    private external fun predict(bundle:String,positions:FloatArray,triangles:IntArray):FloatArray
}
