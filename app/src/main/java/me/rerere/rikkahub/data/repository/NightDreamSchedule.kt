package me.rerere.rikkahub.data.repository

import android.content.Context
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime

/** One logical evening spans midnight. Local-only scheduling, never a model call. */
internal object NightDreamSchedule {
    private const val PREFS = "night-dream-schedule-v1"
    private const val DEFAULT_START = 22
    private const val END = 6
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun startHour(context: Context, window: String): Int =
        prefs(context).getInt("$window/start", DEFAULT_START).coerceIn(20, 23)
    fun setStartHour(context: Context, window: String, hour: Int) {
        require(hour in 20..23)
        check(prefs(context).edit().putInt("$window/start", hour).commit())
    }
    fun completed(context: Context, window: String): String? = prefs(context).getString("$window/finished", null)
    fun close(context: Context, window: String, evening: LocalDate) {
        check(prefs(context).edit().putString("$window/finished", evening.toString()).commit())
    }
    fun evening(now: ZonedDateTime, start: Int): LocalDate? = when {
        now.hour >= start -> now.toLocalDate()
        now.hour < END -> now.toLocalDate().minusDays(1)
        else -> null
    }
    fun delayMillis(now: ZonedDateTime, start: Int, finished: String?, defer: Boolean): Long {
        val current = evening(now, start)
        if (current != null && current.toString() != finished) return if (defer) 15 * 60_000L else 0L
        val next = if (now.hour < start) now.toLocalDate() else now.toLocalDate().plusDays(1)
        return Duration.between(now, next.atTime(start, 0).atZone(now.zone)).toMillis().coerceAtLeast(0)
    }
    fun delayMillis(context: Context, window: String, defer: Boolean): Long =
        delayMillis(ZonedDateTime.now(), startHour(context, window), completed(context, window), defer)
    fun openEvening(context: Context, window: String): LocalDate? =
        evening(ZonedDateTime.now(), startHour(context, window))?.takeUnless {
            it.toString() == completed(context, window)
        }
}
