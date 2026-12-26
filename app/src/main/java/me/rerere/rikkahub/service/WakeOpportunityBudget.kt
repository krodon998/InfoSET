package me.rerere.rikkahub.service

import android.content.Context
import java.time.LocalDate
import kotlin.math.max

/** Persist before dispatch: an interrupted request or a model that chooses rest still used
 * an opportunity. The completed-activity counter remains a separate journal projection.
 * This limits opportunities, not tokens, money, or provider-side billing. */
internal object WakeOpportunityBudget {
    private val lock = Any()
    internal const val PREFERENCES = "autonomous-wake-opportunities-v1"

    fun used(context: Context, actor: String, day: LocalDate = LocalDate.now()): Int = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        if (prefs.getString("$actor/day", null) == day.toString())
            max(0, prefs.getInt("$actor/count", 0)) else 0
    }

    fun reserve(context: Context, actor: String, limit: Int, day: LocalDate = LocalDate.now()): Boolean =
        synchronized(lock) {
            val n = used(context, actor, day)
            if (n >= limit || limit <= 0) return@synchronized false
            context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
                .putString("$actor/day", day.toString())
                .putInt("$actor/count", n + 1)
                .commit()
        }
}
