package com.hereliesaz.extrusionextraction.shared

import kotlin.coroutines.cancellation.CancellationException

/** One input that could not be turned into a reference, with a reason a person can act on. */
class RejectedInput(val name: String, val reason: String)

/** Outcome of decoding a batch: the good ones in their original order, and every rejection. */
class BatchDecode<T>(val accepted: List<T>, val rejected: List<RejectedInput>)

/**
 * Decodes every source independently so one bad file does not discard its neighbours. Order is preserved.
 * Cancellation propagates; any other failure (including an image too large for the heap) becomes a rejection
 * named after the file.
 */
fun <S, T> decodeBatch(sources: List<S>, name: (S) -> String, decode: (S) -> T): BatchDecode<T> {
    val accepted = ArrayList<T>(sources.size)
    val rejected = ArrayList<RejectedInput>()
    for (source in sources) {
        try {
            accepted += decode(source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            rejected += RejectedInput(name(source), "Image is too large to decode")
        } catch (e: Exception) {
            rejected += RejectedInput(name(source), e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
        }
    }
    return BatchDecode(accepted, rejected)
}

/** "Skipped 2 of 5 files: a.heic (HEIC is not supported on desktop; export as JPEG); b.png (…)". */
fun describeRejections(total: Int, rejected: List<RejectedInput>): String {
    require(rejected.isNotEmpty()) { "Nothing was rejected." }
    val list = rejected.joinToString("; ") { "${it.name} (${it.reason.trimEnd('.')})" }
    return if (rejected.size == total) {
        if (total == 1) "Could not read ${rejected[0].name}: ${rejected[0].reason.trimEnd('.')}."
        else "None of the $total files could be read: $list."
    } else "Skipped ${rejected.size} of $total files: $list."
}

/**
 * Maps a decoded batch onto the all-or-nothing `Result` the shared App accepts: any accepted file succeeds the
 * batch (the caller reports [BatchDecode.rejected] itself); only an entirely rejected batch fails, naming files.
 */
fun <T> BatchDecode<T>.toResult(total: Int = accepted.size + rejected.size): Result<List<T>> =
    if (accepted.isEmpty() && rejected.isNotEmpty()) Result.failure(IllegalArgumentException(describeRejections(total, rejected)))
    else Result.success(accepted)
