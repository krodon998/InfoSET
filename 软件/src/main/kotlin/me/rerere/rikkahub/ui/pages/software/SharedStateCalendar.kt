package me.rerere.rikkahub.ui.pages.software

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

internal fun stateDate(timestamp: Long, zone: ZoneId): LocalDate =
    Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()

internal fun stateInRange(started: Long, now: Long, day: LocalDate?, zone: ZoneId): Boolean =
    started <= now && if (day == null) started >= now - 86_400_000L else stateDate(started, zone) == day

/** Monday first, full weeks only. Empty cells never point to the previous or next month. */
internal fun stateWeeks(month: YearMonth): List<List<LocalDate?>> {
    val blanks = month.atDay(1).dayOfWeek.value - 1
    val days = month.lengthOfMonth()
    return List((blanks + days + 6) / 7) { week ->
        List(7) { weekday ->
            val day = week * 7 + weekday + 1 - blanks
            if (day in 1..days) month.atDay(day) else null
        }
    }
}
