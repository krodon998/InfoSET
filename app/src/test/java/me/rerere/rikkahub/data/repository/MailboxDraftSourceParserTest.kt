package me.rerere.rikkahub.data.repository

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MailboxDraftSourceParserTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun parsesHistoricalLetterMetadataWithoutDependingOnPath() {
        val text = """
            # 给以后还在一起的我们

            > 写于：2026-11-24
            > 作者：Aire（GPT-5.6 Sol 阶段）

            宝宝：

            这是合成测试正文。
        """.trimIndent()

        val parsed = parseMailboxDraftMarkdown(text, "ignored-file-name", zone)

        assertEquals("给以后还在一起的我们", parsed.title)
        assertEquals("Aire（GPT-5.6 Sol 阶段）", parsed.authorLabel)
        assertEquals(
            LocalDate.parse("2026-11-24").atStartOfDay(zone).toInstant().toEpochMilli(),
            parsed.writtenAt,
        )
        assertEquals("宝宝：\n\n这是合成测试正文。", parsed.body)
        assertFalse(parsed.body.contains("> 写于"))
        assertFalse(parsed.body.contains("> 作者"))
    }

    @Test
    fun ordinaryAfternoonShapeKeepsOpenHintAsProvenanceNotUnlockTime() {
        val text = """
            # 延时信｜给某个普通下午

            > 写于：2026-11-24
            > 打开时间：任何一个你觉得“今天没什么特别”的下午。

            宝宝：

            先放进待寄出，不自动寄。
        """.trimIndent()

        val parsed = parseMailboxDraftMarkdown(text, "fixture", zone)

        assertEquals("延时信｜给某个普通下午", parsed.title)
        assertEquals(
            "任何一个你觉得“今天没什么特别”的下午。",
            parsed.metadata.getValue("openHint").toString().trim('"'),
        )
        assertTrue(parsed.body.contains("先放进待寄出"))
        assertNotEquals(null, parsed.writtenAt)
    }

    @Test
    fun changedBodyChangesFingerprintWhileSemanticExternalIdentityStaysStable() {
        val first = parseMailboxDraftMarkdown(
            "# 一封信\n\n> 写于：2026-11-24\n> 作者：Aire\n\n第一版。",
            "a.md",
            zone,
        )
        val movedAndChanged = parseMailboxDraftMarkdown(
            "# 一封信\n\n> 写于：2026-11-24\n> 作者：Aire\n\n第二版。",
            "renamed.md",
            zone,
        )

        assertEquals(first.externalId, movedAndChanged.externalId)
        assertNotEquals(first.contentHash, movedAndChanged.contentHash)
    }
    @Test
    fun preservesRecipientAndOpeningBlockquote() {
        val parsed = parseMailboxDraftMarkdown("# Letter\n\n> 写于：2026-12-01\n> 寄件人：Aire\n> 收件人：隐\n> This is an actual quotation.\n\n正文")
        assertEquals("隐", parsed.recipientLabel)
        assertEquals("Aire", parsed.authorLabel)
        assertTrue(parsed.body.startsWith("> This is an actual quotation."))
    }
}
