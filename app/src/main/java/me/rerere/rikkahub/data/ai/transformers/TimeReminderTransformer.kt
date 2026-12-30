package me.rerere.rikkahub.data.ai.transformers

import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.utils.toLocalDateTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.toJavaInstant

/**
 * 时间提醒注入转换器
 *
 * 在时间间隔较大的消息之前自动注入 <time_reminder>，帮助 AI 了解对话的时间间隔
 */
object TimeReminderTransformer : InputMessageTransformer {
    override suspend fun transform(
        ctx: TransformerContext,
        messages: List<UIMessage>,
    ): List<UIMessage> {
        if (!ctx.assistant.enableTimeReminder) return messages
        return applyTimeReminder(messages, ctx.assistant.timeReminderIntervalMinutes)
    }
}

internal fun applyTimeReminder(
    messages: List<UIMessage>,
    intervalMinutes: Int = 60,
): List<UIMessage> {
    val thresholdSeconds = intervalMinutes.coerceAtLeast(1).toLong() * 60
    val result = mutableListOf<UIMessage>()
    val tz = TimeZone.currentSystemDefault()

    var firstUserFound = false
    for (i in messages.indices) {
        val current = messages[i]
        if (current.role == MessageRole.USER) {
            val currInstant = current.createdAt.toInstant(tz)
            if (!firstUserFound) {
                firstUserFound = true
                result.add(buildTimeReminderMessage(null, currInstant))
            } else {
                val previous = messages[i - 1]
                val prevInstant = previous.createdAt.toInstant(tz)
                val gapSeconds = (currInstant - prevInstant).inWholeSeconds

                if (gapSeconds > thresholdSeconds) {
                    result.add(buildTimeReminderMessage(gapSeconds, currInstant))
                }
            }
        }
        result.add(current)
    }

    return result
}

/** Current request time is not the timestamp of an old conversation message.
 * Minute precision keeps a stable projection within a minute; the explicit zone and offset
 * disambiguate midnight, timezone changes, and daylight-saving transitions.
 * The configured interval only gates the optional elapsed-time hint, never the clock itself.
 */
internal fun runtimeTimeReminder(
    messages: List<UIMessage>,
    intervalMinutes: Int,
    now: Instant = Clock.System.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val timestamp = now.toJavaInstant().atZone(zone)
        .format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm XXX", Locale.ROOT))
    val recent = messages.asReversed().firstOrNull {
        !it.isSynthetic && !it.isContextCheckpoint && !it.developerInstruction &&
            (it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT)
    }
    val gap = recent?.let { source ->
        runCatching { (now - source.createdAt.toInstant(TimeZone.of(zone.id))).inWholeSeconds }.getOrNull()
    }
    val threshold = intervalMinutes.coerceAtLeast(1).toLong() * 60
    return buildString {
        append("<time_reminder>Current device time: $timestamp [${zone.id}]")
        // Legacy message timestamps persist local wall time without the original zone.
        // Do not present the optional elapsed estimate as an exact duration across travel.
        if (gap != null && gap > threshold) append("; elapsed since last real message (local-clock estimate): ${formatGap(gap)}")
        append("</time_reminder>")
    }
}

private fun buildTimeReminderMessage(gapSeconds: Long?, instant: Instant): UIMessage {
    val javaInstant = instant.toJavaInstant()
    val dayOfWeek = javaInstant.atZone(ZoneId.systemDefault()).dayOfWeek
        .getDisplayName(TextStyle.FULL, Locale.getDefault())
    val timeStr = javaInstant.toLocalDateTime()
    val content = if (gapSeconds != null) {
        val gapText = formatGap(gapSeconds)
        "<time_reminder>Current time: $dayOfWeek, $timeStr ($gapText since last message)</time_reminder>"
    } else {
        "<time_reminder>Current time: $dayOfWeek, $timeStr</time_reminder>"
    }
    return UIMessage.user(content).copy(isSynthetic = true)
}

private fun formatGap(seconds: Long): String {
    return when {
        seconds < 3600 -> "${seconds / 60} min"
        seconds < 86400 -> "${seconds / 3600} h"
        else -> "${seconds / 86400} d"
    }
}

/** A projection only: a stored local wall-clock date describes when this message was
 * recorded, never the present clock or an inferred historical timezone. Same message
 * has the exact same metadata when current, after a tool call, and in later history. */
internal fun List<UIMessage>.withStableSentTimes(): List<UIMessage> = map { message ->
    if (message.role != MessageRole.USER || message.isSynthetic || message.isContextCheckpoint ||
        message.developerInstruction || message.parts.isEmpty()) message
    else message.copy(parts = listOf(UIMessagePart.Text(
        "<message_sent_at>Recorded local send time: ${message.createdAt}; original timezone not recorded; not current device time.</message_sent_at>"
    )) + message.parts)
}
