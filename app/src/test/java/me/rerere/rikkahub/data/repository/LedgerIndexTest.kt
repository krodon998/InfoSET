package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test

class LedgerIndexTest {
    private fun entry(text: String, section: String = "关于隐") = MemoryAtom(
        id = "ledger", memoryId = "a", statement = text, topic = section,
        sourceKind = "MARKDOWN", sourceRef = AIRE_LEDGER_LOCAL, createdAt = 1, updatedAt = 1,
    )

    @Test fun readsListsOncePreservesSourcesAndUsesOnlyExactDates() {
        val raw = """
            # 合成长账本
            - 说明不是正文
            ## 关于隐
            - **来自蓉城**，住在江城。
            - **来自蓉城**，住在江城。
            ## 当前关注
            - [项目](../docs/path.md)
              第二行
            ## 关键时间线
            - **2026-12-20｜开始**：试住
            - **2026-12｜月份**：合并
        """.trimIndent()
        val entries = parseLedger(raw)
        assertEquals(listOf("about_yin", "current_focus", "us", "us"), entries.map { it.seed })
        assertEquals("来自蓉城，住在江城。", entries.first().text)
        assertTrue(entries.first().excerpt.startsWith("**来自蓉城**"))
        assertEquals("项目 第二行", entries[1].text)
        assertEquals(java.time.Instant.parse("2026-12-19T16:00:00Z").toEpochMilli(), entries[2].occurredAt)
        assertNull(entries.last().occurredAt)
    }

    @Test fun malformedOrSensitiveInputFailsWithoutAReplacement() {
        listOf("", "<html>sign in</html>", "## 关于隐\n- password: synthetic",
            "## 关于隐\n- 合成\n~~~\n- 假条目").forEach { assertTrue(runCatching { parseLedger(it) }.isFailure) }
    }

    @Test fun currentLedgerAvoidsDuplicatesAcrossPersonalPhrasingAndClauses() {
        val index = AtomizationPlan(listOf(entry("来自蓉城，住在江城；专业为大数据。")))
        for (fact in listOf("我来自蓉城", "我目前住在江城", "我的专业是大数据")) {
            assertEquals("skip", index.candidates("c#1", fact).single().action)
        }
    }

    @Test fun changedFactIsReviewableEvenWhenTheNormalQuotaIsZero() {
        val index = AtomizationPlan(listOf(entry("隐喜欢星空。")))
        val changed = index.candidates("c#2", "我不喜欢星空", selected = true,
            label = EvidenceLabel("偏好", .99)).single()
        assertEquals("ledger", changed.ledgerId)
        assertTrue(changed.conflict)
        assertEquals("create", changed.action)
        assertNull(changed.target)
        assertEquals(AtomLane.CHECK, changed.reviewLane())
        assertEquals(listOf(changed), candidatesForReview(listOf(changed), emptyList(), 0))
    }

    @Test fun changedPlaceAndLongerDetailKeepOriginalWords() {
        val index = LedgerIndex(listOf(entry("住在旧城"), entry("我们约定一起看星星", "我和隐")))
        assertFalse(requireNotNull(index.match("我现在住在新城")).duplicate)
        assertFalse(requireNotNull(index.match("我们约定一起看星星和月亮")).duplicate)
        assertNull(index.match("我的专业是艺术"))
    }

    @Test fun fictionalAndAssistantEvidenceStaySeparateFromPersonalFacts() {
        val index = AtomizationPlan(listOf(entry("我喜欢星空")))
        assertEquals("create", index.candidates("c#3", "我喜欢星空", speaker = "Aire").single().action)
        assertEquals("create", index.candidates("c#4", "我喜欢星空", selected = true,
            label = EvidenceLabel("创作设定", .98)).single().action)
        assertNull(LedgerIndex(listOf(entry("我来自江城", "关于 Aire"))).match("我来自蓉城"))
    }

    @Test fun negationAndExtraDetailsAreNeverCollapsedIntoOldPreferences() {
        val index = LedgerIndex(listOf(entry("喜欢海边")))
        assertFalse(requireNotNull(index.match("我不再喜欢海边")).duplicate)
        assertFalse(requireNotNull(index.match("我讨厌海边")).duplicate)
        assertTrue(requireNotNull(index.match("我偏爱海边")).duplicate)
    }

    @Test fun retiredOrUnrelatedSourcesAreNeverUsedForComparison() {
        val entries = listOf(entry("喜欢星空").copy(state = MemoryAtomState.TOMBSTONED),
            entry("喜欢星空").copy(sourceRef = "/other.md"), entry("喜欢星空").copy(sourceKind = "CHAT"))
        assertNull(LedgerIndex(entries).match("我喜欢星空"))
    }
}
