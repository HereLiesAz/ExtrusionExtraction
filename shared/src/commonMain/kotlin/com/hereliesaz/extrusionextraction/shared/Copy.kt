package com.hereliesaz.extrusionextraction.shared

/** Everything the app says, and the pure rules that decide which of it is said. Kept out of the composables so the
 * wording and its thresholds are tested rather than read.
 *
 * Voice: dry, one line, no "please", no instructions for gestures. A fact is stated once.
 */
internal object Copy {
    const val TITLE = "EXTRUSION"
    const val BEGIN = "Begin"
    const val GENERATE = "Generate"
    const val EXPORT = "Export"
    const val AGAIN = "Again"
    const val REDO = "Redo"
    const val EMPTY = "Four photographs. The same subject. Different sides."
    const val STALE = "Out of date"
    const val FRONT = "Front"
    const val CANCELLED = "Stopped."
    const val SAVED = "Saved."
    const val UNDO = "Undo"
    const val MENU = "Menu"
    const val MESH_DETAIL = "Mesh detail"
    const val OUTLINE = "Outline subject"
    const val ENGINE = "Engine"
    const val LOCAL = "Local"
    const val COLAB = "Colab"
    const val FILES = "Files"
    const val SURFACE = "Surface"
    const val RIG = "Rig"
    const val UNRIGGED = "None"
    const val HUMANOID = "Humanoid"
    const val SKINTOKENS = "SkinTokens"

    /** "Add 3 more" while the count is short of [VIEW_COUNT]; null when enough. */
    fun photosShort(count:Int):String? = (VIEW_COUNT-count).takeIf { it>0 }?.let { "Add $it more" }

    /** What the first Generate costs, said on the Hero rather than in a paragraph. */
    fun download(pendingMegabytes:Int):String? = pendingMegabytes.takeIf { it>0 }?.let { "$it MB first time" }

    fun frameLabel(index:Int,count:Int,name:String,front:Boolean) =
        "Reference ${index+1} of $count, $name"+if(front) ", front" else ""
}

/** The act the single Hero is offering. The Hero follows the state of the work: it is never two things at once. */
internal enum class HeroKind { BEGIN, ADD_MORE, GENERATE, WORKING, EXPORT, AGAIN, COLAB }

/** What decides the Hero. [stale] means inputs changed since the model on screen was made. */
internal data class HeroInputs(val photos:Int,val hasModel:Boolean,val stale:Boolean,val generating:Boolean,val failed:Boolean,
                               val colab:Boolean=false)

internal fun heroFor(i:HeroInputs):HeroKind = when {
    i.generating -> HeroKind.WORKING
    i.failed -> HeroKind.AGAIN
    i.photos==0 && !i.hasModel -> HeroKind.BEGIN
    i.photos<VIEW_COUNT && !i.hasModel -> HeroKind.ADD_MORE
    i.hasModel && !i.stale -> HeroKind.EXPORT
    i.colab -> HeroKind.COLAB
    else -> HeroKind.GENERATE
}

/** The reconstruction's coarse stages, in the order the engine reports them. The engine speaks in sentences; the person
 * sees a tracked-caps word and a position. Skipped stages (no rig, no atlas) still count, so the position is the
 * stage reached out of the stages that exist, not a promise that every one runs.
 */
internal enum class Stage(val caps:String,val prefixes:List<String>) {
    PREPARE("Preparing",listOf("ONNX execution provider","Downloading","Loading")),
    FUSE("Fusing",listOf("Fusing")),
    REPAIR("Repairing",listOf("Repairing","Checking geometric")),
    SIMPLIFY("Simplifying",listOf("Simplif","Predicting learned","Binding","Refining","Learned joint")),
    TEXTURE("Texturing",listOf("Matching reference","Reprojecting","Atlas budget")),
    WRITE("Writing",listOf("Writing"));

    companion object {
        /** The stage an engine message belongs to, or null for a message that is not a stage change. */
        fun of(message:String):Stage? = entries.firstOrNull { s -> s.prefixes.any { message.startsWith(it) } }
    }
}

internal fun stageLabel(stage:Stage?):String =
    if(stage==null) "Working" else "${stage.caps} ${stage.ordinal+1}/${Stage.entries.size}"

/** m:ss, hours folded into minutes: a reconstruction that runs for an hour is a different problem. */
internal fun formatElapsed(seconds:Long):String {
    val s=seconds.coerceAtLeast(0)
    return "${s/60}:${(s%60).toString().padStart(2,'0')}"
}

/** A failure as the person sees it: [short] on the stage, [detail] behind a long press (and copyable). [photo] names the
 * reference at fault when the engine says which one, so the strip can escort to it.
 */
internal data class Failure(val short:String,val detail:String,val photo:String?=null)

private val foregroundRule=Regex("""No reliable foreground in (.+?)\.?$""")

internal fun failureOf(t:Throwable):Failure {
    if(t::class.simpleName=="OutOfMemoryError") return Failure("Not enough memory.","Out of memory. Fewer photos or a coarser mesh needs less.")
    val raw=(t.message ?: t::class.simpleName ?: "Unknown error").trim()
    foregroundRule.find(raw)?.let { return Failure("No outline found in ${it.groupValues[1]}.",raw,it.groupValues[1]) }
    val lower=raw.lowercase()
    val short=when {
        "checksum" in lower || "sha-256" in lower || "digest" in lower -> "Download was damaged. Again."
        "unable to resolve" in lower || "timed out" in lower || "connection" in lower || "network" in lower || "unreachable" in lower -> "No connection."
        "memory" in lower -> "Not enough memory."
        "cancel" in lower -> Copy.CANCELLED
        else -> raw.substringBefore('\n').substringBefore(". ").take(72).trimEnd('.',' ')+"."
    }
    return Failure(short,raw)
}
