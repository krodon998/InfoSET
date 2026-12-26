package me.rerere.rikkahub.service

import android.content.Context
import java.time.LocalDate
import kotlin.math.max

internal enum class NightWakeClaim { NEW, SHARED, ALREADY, LIMIT, UNAVAILABLE }

internal fun nightWakeDecision(alreadyClaimed: Boolean, usedToday: Int, usedEveningDay: Int, limit: Int): NightWakeClaim =
    when {
        alreadyClaimed -> NightWakeClaim.ALREADY
        usedToday > 0 || usedEveningDay > 0 -> NightWakeClaim.SHARED
        limit <= 0 || usedToday >= limit -> NightWakeClaim.LIMIT
        else -> NightWakeClaim.NEW
    }

/** Persist before dispatch: an interrupted or resting model still consumed the opportunity.
 * Day-keyed rows preserve yesterday's claim across the midnight-spanning dream cycle.
 * Actual model/account costs are metered independently. */
internal object WakeOpportunityBudget {
    private val lock = Any()
    internal const val PREFERENCES = "autonomous-wake-opportunities-v1"

    private fun countKey(actor: String, day: LocalDate) = "$actor/count/$day"
    private fun nightKey(actor: String, evening: LocalDate) = "$actor/night/$evening"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun used(context: Context, actor: String, day: LocalDate = LocalDate.now()): Int = synchronized(lock) {
        val p = prefs(context)
        val key = countKey(actor, day)
        if (p.contains(key)) max(0, p.getInt(key, 0))
        else if (p.getString("$actor/day", null) == day.toString()) max(0, p.getInt("$actor/count", 0)) else 0
    }

    fun reserve(context: Context, actor: String, limit: Int, day: LocalDate = LocalDate.now()): Boolean =
        synchronized(lock) {
            val n = used(context, actor, day)
            if (n >= limit || limit <= 0) return@synchronized false
            val p = prefs(context)
            val edit = p.edit()
            // Retain the last legacy-day record before overwriting it at rollover.
            p.getString("$actor/day", null)?.let { legacy ->
                runCatching { LocalDate.parse(legacy) }.getOrNull()?.let { old ->
                    if (!p.contains(countKey(actor, old))) edit.putInt(countKey(actor, old), max(0, p.getInt("$actor/count", 0)))
                }
            }
            edit.putString("$actor/day", day.toString()).putInt("$actor/count", n + 1)
                .putInt(countKey(actor, day), n + 1).commit()
        }

    fun claimedNight(context: Context, actor: String, evening: LocalDate): Boolean = synchronized(lock) {
        prefs(context).contains(nightKey(actor, evening))
    }

    fun claimedNewNight(context: Context, actor: String, evening: LocalDate): Boolean = synchronized(lock) {
        prefs(context).getString(nightKey(actor, evening), null) == NightWakeClaim.NEW.name
    }

    /** Called only after the actual wake gate passed, from the same actor mutex.
     * Existing daily wake is shared (no extra model call), including the previous
     * date of an evening that spans midnight. New claims and budget count commit atomically. */
    fun claimNight(context: Context, actor: String, evening: LocalDate, limit: Int, today: LocalDate = LocalDate.now()): NightWakeClaim =
        synchronized(lock) {
            if (evening != today && evening != today.minusDays(1)) return@synchronized NightWakeClaim.UNAVAILABLE
            val p = prefs(context)
            val key = nightKey(actor, evening)
            val used = used(context, actor, today)
            val decision = nightWakeDecision(p.contains(key), used, used(context, actor, evening), limit)
            if (decision == NightWakeClaim.ALREADY || decision == NightWakeClaim.LIMIT) return@synchronized decision
            val edit = p.edit().putString(key, decision.name)
            if (decision == NightWakeClaim.NEW) {
                edit.putInt(countKey(actor, today), used + 1)
                    .putString("$actor/day", today.toString()).putInt("$actor/count", used + 1)
            }
            if (edit.commit()) decision else NightWakeClaim.UNAVAILABLE
        }
}
