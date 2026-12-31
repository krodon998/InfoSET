package me.rerere.rikkahub.data.ai.tools

import android.content.Context
import me.rerere.rikkahub.data.repository.ActivityResult

internal data class WakeProgress(
    val steps: Int = 0,
    val calls: Int = 0,
    val completed: Int = 0,
    val failures: Int = 0,
) {
    fun reserveStep() = copy(steps = steps + 1).takeIf { it.steps <= WAKE_STEP_LIMIT }
    fun reserveCall() = copy(calls = calls + 1).takeIf { it.calls <= WAKE_TOOL_LIMIT }
    fun approvalRequired() = copy(calls = (calls - 1).coerceAtLeast(0))
    fun received(failed: Boolean) = if (failed) copy(failures = failures + 1) else copy(completed = completed + 1)
    val unresolvedCalls get() = (calls - completed - failures).coerceAtLeast(0)

    fun result(spoke: Boolean, stepLimit: Boolean): ActivityResult = when {
        stepLimit || failures > 0 || unresolvedCalls > 0 -> ActivityResult.FAILED
        completed > 0 || spoke -> ActivityResult.SUCCEEDED
        else -> ActivityResult.RESTED
    }
}

/** Only counters are retained, no prompt, secret, tool result or private journal body.
 * Rebuilding ChatRequestFactory after an approval or process restart must not reset a wake's limits. */
internal class WakeProgressStore(context: Context, actor: String, activityId: String) {
    private val prefs = context.getSharedPreferences("narration-wake-progress-v1", Context.MODE_PRIVATE)
    private val prefix = "$actor/$activityId/"
    private companion object { val lock = Any() }

    fun read(): WakeProgress = synchronized(lock) {
        WakeProgress(
            steps = prefs.getInt(prefix + "steps", 0),
            calls = prefs.getInt(prefix + "calls", 0),
            completed = prefs.getInt(prefix + "completed", 0),
            failures = prefs.getInt(prefix + "failures", 0),
        )
    }

    fun update(change: (WakeProgress) -> WakeProgress?): Boolean = synchronized(lock) {
        val next = change(read()) ?: return@synchronized false
        prefs.edit().putInt(prefix + "steps", next.steps)
            .putInt(prefix + "calls", next.calls)
            .putInt(prefix + "completed", next.completed)
            .putInt(prefix + "failures", next.failures)
            .commit()
    }

    fun clear() = synchronized(lock) {
        prefs.edit().remove(prefix + "steps").remove(prefix + "calls")
            .remove(prefix + "completed").remove(prefix + "failures").apply()
    }
}
