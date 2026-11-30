package com.hereliesaz.extrusionextraction.shared

/** Collects the adjustments the engine makes on the user's behalf (skipped references, reordering, a lower
 * mesh detail) from its progress messages, so a lasting summary can be shown after the status line moves on.
 */
class AdjustmentLog {
    private val collected=mutableListOf<String>()
    val notes:List<String> get()=collected.toList()

    /** Returns a progress callback that records adjustments and forwards every message unchanged. */
    fun wrap(next:(String)->Unit):(String)->Unit = { message->
        adjustmentNote(message)?.let(collected::add)
        next(message)
    }
}

/** The lasting note for a progress message, or null when it is ordinary progress. */
internal fun adjustmentNote(message:String):String? = when {
    message.startsWith("Skipping reference") -> message
    message.startsWith("Mesh detail ") && "retrying at" in message -> message
    message.startsWith("Viewpoint order: ") -> {
        val order=message.removePrefix("Viewpoint order: ").split(", ").mapNotNull { it.toIntOrNull() }
        // Dropping references leaves an increasing list; only a genuine reordering is worth a note.
        if(order.isEmpty() || order==order.sorted()) null else "References reordered by viewpoint: ${order.joinToString(", ")}"
    }
    else -> null
}
