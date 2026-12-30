package me.rerere.rikkahub.data.ai.transformers

import kotlinx.datetime.LocalDateTime
import java.time.ZoneId
import kotlin.time.Instant
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeReminderTransformerTest {

    private fun userMessage(text: String, createdAt: LocalDateTime) = UIMessage(
        role = MessageRole.USER,
        parts = listOf(UIMessagePart.Text(text)),
        createdAt = createdAt,
    )

    private fun getMessageText(msg: UIMessage): String =
        msg.parts.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }

    @Test
    fun `runtime clock advances across midnight despite old reminders and short message gaps`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val messages = listOf(
            userMessage("First", LocalDateTime(2026, 12, 23, 23, 54, 0)),
            userMessage("Second", LocalDateTime(2026, 12, 24, 0, 20, 0)),
            userMessage("Third", LocalDateTime(2026, 12, 24, 1, 31, 0)),
            userMessage("Fourth", LocalDateTime(2026, 12, 24, 1, 42, 0)),
        )
        val now = Instant.parse("2026-12-23T17:51:39Z")
        val injected = runtimeTimeReminder(messages, 60, now, zone)
        assertTrue(injected.contains("2026-12-24 01:51 +08:00 [Asia/Shanghai]"))
        assertFalse(injected.contains("23:54"))
        assertFalse(injected.contains("elapsed since"))
        assertTrue(runtimeTimeReminder(messages, 5, now, zone).contains("9 min"))
        assertEquals(injected, runtimeTimeReminder(messages, 60, Instant.parse("2026-12-23T17:51:59Z"), zone))
        assertTrue(runtimeTimeReminder(messages, 60, Instant.parse("2026-12-23T17:52:00Z"), zone).contains("01:52"))
    }

    @Test
    fun `runtime time works without history and tracks timezone changes`() {
        val now = Instant.parse("2026-12-23T17:51:00Z")
        assertTrue(runtimeTimeReminder(emptyList(), 60, now, ZoneId.of("UTC")).contains("2026-12-23 17:51 Z [UTC]"))
        assertTrue(runtimeTimeReminder(emptyList(), 60, now, ZoneId.of("Asia/Shanghai")).contains("2026-12-24 01:51 +08:00"))
    }

    @Test
    fun `legacy wall time cannot override fresh clock after timezone change`() {
        val old = userMessage("Previous", LocalDateTime(2026, 12, 24, 1, 42, 0))
        val now = Instant.parse("2026-12-23T17:51:00Z")
        val utc = runtimeTimeReminder(listOf(old), 5, now, ZoneId.of("UTC"))
        assertTrue(utc.contains("2026-12-23 17:51 Z [UTC]"))
        assertFalse(utc.contains("elapsed since"))
        val local = runtimeTimeReminder(listOf(old), 5, now, ZoneId.of("Asia/Shanghai"))
        assertTrue(local.contains("local-clock estimate"))
        assertTrue(local.contains("9 min"))
    }

    @Test
    fun `single message should inject current time before first user message`() {
        val messages = listOf(userMessage("Hello", LocalDateTime(2026, 2, 22, 10, 0, 0)))
        val result = applyTimeReminder(messages)
        assertEquals(2, result.size)
        assertTrue(result[0].isSynthetic)
        assertTrue(getMessageText(result[0]).contains("<time_reminder>"))
        assertFalse(getMessageText(result[0]).contains("since last message"))
        assertEquals("Hello", getMessageText(result[1]))
    }

    @Test
    fun `gap less than 1 hour should not inject`() {
        val messages = listOf(
            userMessage("Hello", LocalDateTime(2026, 2, 22, 10, 0, 0)),
            userMessage("World", LocalDateTime(2026, 2, 22, 10, 30, 0)), // 30 分钟
        )
        val result = applyTimeReminder(messages)
        assertEquals(3, result.size)
        assertEquals("World", getMessageText(result[2]))
    }

    @Test
    fun `gap exactly 1 hour should not inject`() {
        val messages = listOf(
            userMessage("Hello", LocalDateTime(2026, 2, 22, 10, 0, 0)),
            userMessage("World", LocalDateTime(2026, 2, 22, 11, 0, 0)), // 恰好 1 小时
        )
        val result = applyTimeReminder(messages)
        assertEquals(3, result.size)
        assertEquals("World", getMessageText(result[2]))
    }

    @Test
    fun `gap more than 1 hour should inject time reminder before second message`() {
        val messages = listOf(
            userMessage("Hello", LocalDateTime(2026, 2, 22, 10, 0, 0)),
            userMessage("World", LocalDateTime(2026, 2, 22, 12, 0, 0)), // 2 小时
        )
        val result = applyTimeReminder(messages)
        assertEquals(4, result.size)
        // 注入消息在原第二条之前
        val injected = getMessageText(result[2])
        assertTrue(injected.contains("<time_reminder>"))
        assertTrue(injected.contains("since last message"))
        assertEquals("World", getMessageText(result[3]))
    }

    @Test
    fun `injected message should contain day of week and gap in hours`() {
        val messages = listOf(
            userMessage("Hello", LocalDateTime(2026, 2, 22, 10, 0, 0)),
            userMessage("World", LocalDateTime(2026, 2, 22, 12, 0, 0)), // 2 小时
        )
        val result = applyTimeReminder(messages)
        val injected = getMessageText(result[2])
        // 星期几和时间之间有逗号分隔
        assertTrue(injected.contains(","))
        assertTrue(injected.contains("2 h since last message"))
    }

    @Test
    fun `gap in days should format correctly`() {
        val messages = listOf(
            userMessage("Hello", LocalDateTime(2026, 2, 20, 10, 0, 0)),
            userMessage("World", LocalDateTime(2026, 2, 22, 10, 0, 0)), // 2 天
        )
        val result = applyTimeReminder(messages)
        val injected = getMessageText(result[2])
        assertTrue(injected.contains("2 d since last message"))
    }

    @Test
    fun `multiple large gaps should inject multiple reminders`() {
        val messages = listOf(
            userMessage("Msg 1", LocalDateTime(2026, 2, 20, 10, 0, 0)),
            userMessage("Msg 2", LocalDateTime(2026, 2, 21, 10, 0, 0)), // 1 天
            userMessage("Msg 3", LocalDateTime(2026, 2, 22, 10, 0, 0)), // 1 天
        )
        val result = applyTimeReminder(messages)
        assertEquals(6, result.size) // 3 条原始 + 首条时间提醒 + 2 条间隔提醒
        assertTrue(getMessageText(result[0]).contains("<time_reminder>"))
        assertEquals("Msg 1", getMessageText(result[1]))
        assertTrue(getMessageText(result[2]).contains("<time_reminder>"))
        assertEquals("Msg 2", getMessageText(result[3]))
        assertTrue(getMessageText(result[4]).contains("<time_reminder>"))
        assertEquals("Msg 3", getMessageText(result[5]))
    }

    @Test
    fun `custom interval should use strict threshold and format minutes`() {
        val messages = listOf(
            userMessage("Hello", LocalDateTime(2026, 2, 22, 10, 0, 0)),
            userMessage("World", LocalDateTime(2026, 2, 22, 10, 30, 0)),
        )
        assertEquals(3, applyTimeReminder(messages, intervalMinutes = 30).size)
        val result = applyTimeReminder(messages, intervalMinutes = 15)
        assertEquals(4, result.size)
        assertTrue(getMessageText(result[2]).contains("30 min since last message"))
    }

    @Test
    fun `large interval should not overflow or inject prematurely`() {
        val messages = listOf(
            userMessage("Hello", LocalDateTime(2026, 2, 22, 10, 0, 0)),
            userMessage("World", LocalDateTime(2026, 2, 22, 12, 0, 0)),
        )
        assertEquals(3, applyTimeReminder(messages, intervalMinutes = 180).size)
        assertEquals(3, applyTimeReminder(messages, intervalMinutes = Int.MAX_VALUE).size)
    }

    @Test
    fun `empty messages should return empty`() {
        val result = applyTimeReminder(emptyList())
        assertEquals(0, result.size)
    }

    @Test fun stableRecordedTimeNeverChangesWhenUserMessageBecomesHistory() {
        val first = userMessage("First", LocalDateTime(2026, 12, 23, 23, 54, 0))
        val second = userMessage("Second", LocalDateTime(2026, 12, 24, 1, 42, 0))
        val projected = listOf(first).withStableSentTimes().single()
        val next = listOf(first, UIMessage.assistant("reply"), second).withStableSentTimes()
        assertEquals(projected, next.first())
        assertEquals(first.parts, projected.parts.drop(1))
        assertTrue(projected.toText().contains("2026-12-23T23:54"))
        assertTrue(projected.toText().contains("original timezone not recorded"))
        assertTrue(next.last().toText().contains("not current device time"))
        assertEquals(listOf(first.copy(isSynthetic = true)), listOf(first.copy(isSynthetic = true)).withStableSentTimes())
    }

    @Test fun actualOnDemandClockReadsEachInvocationAcrossMidnightAndLongApproval() = kotlinx.coroutines.runBlocking {
        var now = java.time.ZonedDateTime.parse("2026-12-23T23:54:00+08:00[Asia/Shanghai]")
        val tool = me.rerere.rikkahub.data.ai.tools.local.buildTimeInfoTool { now }
        suspend fun read() = tool.execute(kotlinx.serialization.json.JsonObject(emptyMap()))
            .filterIsInstance<UIMessagePart.Text>().single().text
        assertTrue(read().contains("2026-12-23T23:54"))
        now = now.plusHours(2)
        val after = read()
        assertTrue(after.contains("2026-12-24T01:54"))
        assertTrue(after.contains("Asia/Shanghai"))
        assertFalse(after.contains("2026-12-23T23:54"))
    }
}
