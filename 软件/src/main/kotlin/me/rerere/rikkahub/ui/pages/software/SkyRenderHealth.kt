package me.rerere.rikkahub.ui.pages.software

import android.content.Context

internal const val SAFE_FALLBACK_MESSAGE = "星图上次没能正常打开，先用档案查看"

internal fun shouldStartMemoryArchive(
    safeViewEnabled: Boolean,
    consecutiveUnfinished: Int,
): Boolean = safeViewEnabled || consecutiveUnfinished >= 2

/**
 * Tiny crash-surviving health record for the legacy sky renderer.
 *
 * A pending bit represents the current entry. If the next entry observes that bit, the previous
 * attempt counts as unfinished. Successful first-frame completion clears both the bit and streak.
 */
internal class SkyRenderHealth(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun markPending() {
        val previousPending = preferences.getBoolean(KEY_PENDING, false)
        val completedFailures = preferences.getInt(KEY_CONSECUTIVE_UNFINISHED, 0)
        val nextFailures = completedFailures + if (previousPending) 1 else 0
        preferences.edit()
            .putInt(KEY_CONSECUTIVE_UNFINISHED, nextFailures)
            .putBoolean(KEY_PENDING, true)
            .commit()
    }

    fun markRendered() {
        preferences.edit()
            .putInt(KEY_CONSECUTIVE_UNFINISHED, 0)
            .putBoolean(KEY_PENDING, false)
            .commit()
    }

    fun consecutiveUnfinishedCount(): Int =
        preferences.getInt(KEY_CONSECUTIVE_UNFINISHED, 0) +
            if (preferences.getBoolean(KEY_PENDING, false)) 1 else 0

    fun clearForRetry() {
        preferences.edit()
            .putInt(KEY_CONSECUTIVE_UNFINISHED, 0)
            .putBoolean(KEY_PENDING, false)
            .commit()
    }

    companion object {
        const val PREFERENCES_NAME = "memory_universe_render_health"
        private const val KEY_PENDING = "sky_pending"
        private const val KEY_CONSECUTIVE_UNFINISHED = "consecutive_unfinished"
    }
}
