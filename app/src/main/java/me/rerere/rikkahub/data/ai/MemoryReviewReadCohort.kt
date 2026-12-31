package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** A bounded shared *read* lane for two frozen, disjoint full-galaxy reviews.
 * This is not a general reader/writer lock: the caller must restrict this entry
 * to immutable FULL_GALAXY model analysis, and use the same libraryMutex for
 * every write, ledger, and ordinary review. No writes may run in [read]. */
internal class MemoryReviewReadCohort(
    private val libraryMutex: Mutex,
    private val onBusy: (Boolean) -> Unit,
    private val admissionTimeout: Duration = 3.minutes,
) {
    private class Cohort(val token: Any, val owner: String, ids: Set<String>) {
        val frozen = ids.toMutableSet()
        var active = 1
        var joined = 1 // lifetime limit, not just concurrent count; allow a queued writer to proceed
        val done = CompletableDeferred<Unit>()
    }

    private val admission = Mutex()
    private var current: Cohort? = null
    // Exactly one pending opener queues for the external lane. Other readers
    // wait for it to publish a cohort (or cancel), then try to join that group.
    private var opening: CompletableDeferred<Unit>? = null

    suspend fun <T> read(owner: String, ids: Set<String>, action: suspend () -> T): T {
        require(owner.isNotBlank() && ids.isNotEmpty())
        val frozenIds = ids.toSet()
        var lease: Cohort? = null
        var opener: CompletableDeferred<Unit>? = null
        val token = Any()
        var externalAcquired = false
        try {
            // Only admission is timed here. A timeout thrown by action is a real
            // model/processing failure, not ReviewQueueBusy or a retry signal.
            withTimeoutOrNull(admissionTimeout) {
                while (lease == null) {
                    var wait: CompletableDeferred<Unit>? = null
                    admission.withLock {
                        val group = current
                        if (group != null) {
                            if (group.owner == owner && group.joined < 2 && frozenIds.none(group.frozen::contains)) {
                                group.joined++
                                group.active++
                                group.frozen.addAll(frozenIds)
                                // Record ownership inside the non-suspending admission section.
                                lease = group
                            } else wait = group.done
                        } else if (opening != null) {
                            wait = opening
                        } else {
                            opener = CompletableDeferred<Unit>().also { opening = it }
                        }
                    }
                    if (lease != null) break
                    if (wait != null) {
                        wait!!.await() // never await while holding admission
                        continue
                    }
                    // The same FIFO mutex used by ordinary writers, outside admission.
                    // A new cohort must queue behind an already queued writer.
                    libraryMutex.lock(token)
                    externalAcquired = true
                    admission.withLock {
                        check(current == null && opening === opener)
                        val group = Cohort(token, owner, frozenIds)
                        current = group
                        lease = group
                        externalAcquired = false // the cohort now owns the external mutex
                        opening = null
                        opener?.complete(Unit)
                        opener = null
                        onBusy(true)
                    }
                }
                Unit
            } ?: throw MemoryConsolidationScheduler.ReviewQueueBusy()
            return action()
        } finally {
            // A timeout can race after acquiring either lock but before the timed block
            // returns. Both ownership flags are updated before the next suspension.
            withContext(NonCancellable) {
                if (externalAcquired) libraryMutex.unlock(token)
                opener?.let { pending ->
                    admission.withLock {
                        check(opening === pending)
                        opening = null
                        pending.complete(Unit)
                    }
                }
                lease?.let { group ->
                    admission.withLock {
                        check(current === group && group.active > 0)
                        group.active--
                        if (group.active == 0) {
                            current = null
                            try {
                                onBusy(false)
                            } finally {
                                libraryMutex.unlock(group.token)
                                group.done.complete(Unit)
                            }
                        }
                    }
                }
            }
        }
    }
}
