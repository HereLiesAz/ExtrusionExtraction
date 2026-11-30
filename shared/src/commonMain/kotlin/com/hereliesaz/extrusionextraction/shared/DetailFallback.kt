package com.hereliesaz.extrusionextraction.shared

/** A surface failure that a different mesh detail can plausibly avoid (hole repair, topology,
 * intersections). Input-level failures such as missing foreground depth are not of this kind.
 */
class DetailDependentFailure(message:String,cause:Throwable?=null):IllegalArgumentException(message,cause)

/** Requested cells, then 16 fewer at a time down to 32 when [fallback] is enabled. */
fun detailLadder(resolution:Int,fallback:Boolean):List<Int> =
    listOf(resolution)+if(fallback) generateSequence(resolution-16) { it-16 }.takeWhile { it>=32 }.toList() else emptyList()

/** Run [attempt] at each detail in [ladder], stepping down only after a [DetailDependentFailure].
 * Any other exception propagates immediately: lowering detail cannot repair it.
 */
fun <T> withDetailFallback(ladder:List<Int>,progress:(String)->Unit,attempt:(Int,Boolean)->T):T {
    require(ladder.isNotEmpty())
    val failures=mutableListOf<String>()
    for((index,cells) in ladder.withIndex()) {
        try { return attempt(cells,index>0) }
        catch(e:DetailDependentFailure) {
            failures.add("$cells cells: ${e.message}")
            if(index==ladder.lastIndex) throw if(failures.size==1) e else
                IllegalArgumentException("Surface failed at every mesh detail tried (${failures.joinToString("; ")}).",e)
            progress("Mesh detail $cells failed (${e.message}); retrying at ${ladder[index+1]} cells")
        }
    }
    error("unreachable")
}
