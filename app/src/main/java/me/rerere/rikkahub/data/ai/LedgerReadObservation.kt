package me.rerere.rikkahub.data.ai

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Optional synthetic/performance observation of actual loaded material sizes,
 * never source IDs, content or a substitute for authorization. */
internal class LedgerReadObservation : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<LedgerReadObservation>
    private val counts = mutableListOf<Pair<Int, Int>>()
    @Synchronized fun materialRead(rows: Int, sourceEdges: Int) { counts += rows to sourceEdges }
    @Synchronized fun reads(): List<Pair<Int, Int>> = counts.toList()
}
