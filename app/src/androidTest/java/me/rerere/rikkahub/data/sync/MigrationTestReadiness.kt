package me.rerere.rikkahub.data.sync

import kotlinx.coroutines.delay
import android.os.SystemClock

/**
 * Instrumentation launches the real app and its unrelated startup tasks. A
 * busy admission fence is supposed to refuse capture with no output. Wait
 * boundedly for that real startup activity to finish; retry only the explicit
 * pre-capture busy refusal, never a failed capture or product assertion.
 */
internal suspend fun <T> afterSyntheticStartupIdle(block: suspend () -> T): T = run {
    val deadline = SystemClock.elapsedRealtime() + 90_000L
    var busyRefusals = 0
    while (true) {
        try {
            val result = block()
            if (busyRefusals > 0) println("MIGRATION_SYNTHETIC_STARTUP_BUSY_REFUSALS=$busyRefusals")
            return@run result
        } catch (busy: MigrationFenceException) {
            if (busy.reason != "MIGRATION_WORK_STILL_ACTIVE" || SystemClock.elapsedRealtime() >= deadline) throw busy
            busyRefusals++
            delay(250L)
        }
    }
    @Suppress("UNREACHABLE_CODE")
    error("unreachable")
}
