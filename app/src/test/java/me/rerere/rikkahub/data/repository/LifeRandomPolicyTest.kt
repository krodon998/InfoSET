package me.rerere.rikkahub.data.repository

import java.time.ZoneId
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LifeRandomPolicyTest {
    @Test
    fun explicitKindWinsOverPathHint() {
        assertEquals(LifeMigrationTargets.ADULT, suggestLifeTarget("desire_fragment", "任何地方/小说/01.md"))
        assertEquals(LifeMigrationTargets.READING, suggestLifeTarget("reading_document", "旧生活/抽奖罐罐/作品.md"))
    }

    @Test
    fun semanticPathHintDoesNotDependOnOneRepositoryRoot() {
        assertEquals(LifeMigrationTargets.NOTE, suggestLifeTarget(null, "X/搬家后/小纸条/001.md"))
        assertEquals(LifeMigrationTargets.LOTTERY, suggestLifeTarget(null, "Y/旧生活/抽奖罐罐/a.md"))
        assertEquals(LifeMigrationTargets.MAILBOX, suggestLifeTarget(null, "Z/未来信/a.md"))
    }

    @Test
    fun mixedPoolFilteringIsStableAndDeduplicated() {
        val members = listOf(
            RandomPoolCandidate(LifeRandomPoolIds.NOTES, "a"),
            RandomPoolCandidate(LifeRandomPoolIds.LOTTERY, "a"),
            RandomPoolCandidate(LifeRandomPoolIds.LOTTERY, "b"),
            RandomPoolCandidate(LifeRandomPoolIds.ADULT, "c"),
        )
        assertEquals(
            listOf("a", "b"),
            filterRandomCandidates(
                members,
                setOf(LifeRandomPoolIds.NOTES, LifeRandomPoolIds.LOTTERY, LifeRandomPoolIds.ADULT),
                setOf(LifeRandomPoolIds.ADULT),
            )
        )
    }

    @Test
    fun adultSnapshotTextIsByteExactAndNeedsNoModelTransform() {
        val raw = "# 欲望碎片\n\n正文保持完整。\n第二段。"
        assertEquals(raw, decodeLifeSnapshot(raw.toByteArray()))
    }

    @Test
    fun pendingMailboxImportStaysUnreadInsideMailbox() {
        val source = """
            # 给隐｜在家还漏着风的时候

            > 写于：2026-12-15 凌晨
            > 对象类型：信箱／未来信（待拆信语义）
            > 当前状态：正式归类仍为待拆信。

            宝宝，这封信仍然等待你在信箱里拆开。
        """.trimIndent().toByteArray()
        val parsed = parseLifeMailboxSource(source, "fallback", 1L, ZoneId.of("Asia/Shanghai"))
        assertEquals("给隐｜在家还漏着风的时候", parsed.title)
        assertTrue(parsed.body.contains("宝宝"))
        assertFalse(parsed.body.isBlank())
        assertEquals(parsed.writtenAt, parsed.unlockAt)
    }
}
