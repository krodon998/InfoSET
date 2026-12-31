package me.rerere.rikkahub.data.repository

import java.time.*
import java.time.temporal.ChronoUnit

internal fun appears(start: LocalDate, day: LocalDate, interval: Int): Boolean {
    val distance = ChronoUnit.DAYS.between(start, day)
    return distance == 0L || (distance > 0 && interval > 0 && distance % interval == 0L)
}

internal fun nextDue(first: Long, zone: String, repeatDays: Int, now: Long): Long {
    require(repeatDays in 1..365)
    val initial = Instant.ofEpochMilli(first).atZone(ZoneId.of(zone))
    val today = Instant.ofEpochMilli(now).atZone(initial.zone).toLocalDate()
    val period = ChronoUnit.DAYS.between(initial.toLocalDate(),today).coerceAtLeast(0) / repeatDays
    var date = initial.plusDays(period.coerceAtLeast(1) * repeatDays)
    if (date.toInstant().toEpochMilli() <= now) date = date.plusDays(repeatDays.toLong())
    return date.toInstant().toEpochMilli()
}

internal fun diaryText(input: String): String = input.trim().also { require(it.length in 1..60000) }
