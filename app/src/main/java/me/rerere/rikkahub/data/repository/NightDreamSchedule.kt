package me.rerere.rikkahub.data.repository

import android.content.Context
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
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
    data class Window(val start: LocalTime, val end: LocalTime) {
        init { require(start != end) }
    }
    fun window(context: Context, window: String): Window {
        val p = prefs(context)
        val start = p.getInt("$window/start-minute", startHour(context, window) * 60).coerceIn(0, 1439)
        val end = p.getInt("$window/end-minute", END * 60).coerceIn(0, 1439)
        return if (start == end) Window(LocalTime.of(DEFAULT_START, 0), LocalTime.of(END, 0))
        else Window(LocalTime.ofSecondOfDay(start * 60L), LocalTime.ofSecondOfDay(end * 60L))
    }
    fun setWindow(context: Context, window: String, value: Window) {
        check(value.start.second == 0 && value.end.second == 0 && value.start.nano == 0 && value.end.nano == 0)
        check(prefs(context).edit().putInt("$window/start-minute", value.start.toSecondOfDay() / 60)
            .putInt("$window/end-minute", value.end.toSecondOfDay() / 60).commit())
    }
    fun completed(context: Context, window: String): String? = prefs(context).getString("$window/finished", null)
    fun close(context: Context, window: String, evening: LocalDate) {
        check(prefs(context).edit().putString("$window/finished", evening.toString()).commit())
    }
    fun evening(now: ZonedDateTime, start: Int): LocalDate? =
        evening(now, Window(LocalTime.of(start, 0), LocalTime.of(END, 0)))

    fun evening(now: ZonedDateTime, range: Window): LocalDate? {
        val local = now.toLocalTime()
        val day = now.toLocalDate()
        return if (range.start < range.end) day.takeIf { local >= range.start && local < range.end }
        else when {
            local >= range.start -> day
            local < range.end -> day.minusDays(1)
            else -> null
        }
    }
    fun delayMillis(now: ZonedDateTime, start: Int, finished: String?, defer: Boolean): Long =
        delayMillis(now, Window(LocalTime.of(start, 0), LocalTime.of(END, 0)), finished, defer)

    fun delayMillis(now: ZonedDateTime, range: Window, finished: String?, defer: Boolean): Long {
        val current = evening(now, range)
        if (current != null && current.toString() != finished) return if (defer) 15 * 60_000L else 0L
        var next = if (now.toLocalTime() < range.start) now.toLocalDate() else now.toLocalDate().plusDays(1)
        if (next.toString() == finished) next = next.plusDays(1)
        return Duration.between(now, next.atTime(range.start).atZone(now.zone)).toMillis().coerceAtLeast(0)
    }
    fun delayMillis(context: Context, window: String, defer: Boolean): Long =
        delayMillis(ZonedDateTime.now(), NightDreamSchedule.window(context, window), completed(context, window), defer)
    fun openEvening(context: Context, window: String): LocalDate? =
        evening(ZonedDateTime.now(), NightDreamSchedule.window(context, window))?.takeUnless {
            it.toString() == completed(context, window)
        }
}
