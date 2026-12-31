package me.rerere.rikkahub.ui.pages.chat

import java.time.Duration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toJavaLocalDateTime
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.archive.archiveOrigin

internal const val CHAT_TIME_SEPARATOR_GAP_MINUTES = 5L

// A native checkpoint is a marker of an existing source boundary, not a
// speaker turn at its later creation time. Imported source chronology is intact.
internal val UIMessage.isNativeTimelineCheckpoint: Boolean
    get() = isContextCheckpoint && archiveOrigin == null

internal fun shouldShowChatTimeSeparator(
    previous: LocalDateTime?,
    current: LocalDateTime,
    gapMinutes: Long = CHAT_TIME_SEPARATOR_GAP_MINUTES,
): Boolean {
    if (previous == null) return true
    val gap = Duration.between(previous.toJavaLocalDateTime(), current.toJavaLocalDateTime())
    return gap.isNegative || gap.toMinutes() >= gapMinutes
}

internal fun formatChatTimelineTime(
    value: LocalDateTime,
    today: LocalDate = LocalDate.now(),
): String {
    val time = value.toJavaLocalDateTime()
    val date = time.toLocalDate()
    val clock = time.format(DateTimeFormatter.ofPattern("HH:mm"))
    return when {
        date == today -> clock
        date == today.minusDays(1) -> "昨天 $clock"
        date.year == today.year -> time.format(DateTimeFormatter.ofPattern("M月d日 HH:mm"))
        else -> time.format(DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm"))
    }
}

internal fun formatChatTimelineTime(
    message: UIMessage,
    today: LocalDate = LocalDate.now(),
): String {
    val origin = message.archiveOrigin
    return when (origin?.sourceTimePrecision) {
        ArchiveTimePrecision.DATE -> origin.sourceTime ?: message.createdAt.date.toString()
        ArchiveTimePrecision.RANGE -> origin.sourceTime ?: "日期范围"
        ArchiveTimePrecision.WINDOW_ANCHOR -> "窗口起点 · " + origin.sourceTime.orEmpty()
        ArchiveTimePrecision.UNKNOWN -> "原文未标时间"
        ArchiveTimePrecision.EXACT, null -> formatChatTimelineTime(message.createdAt, today)
    }
}
