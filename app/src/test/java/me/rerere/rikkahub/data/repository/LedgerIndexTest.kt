package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test

class LedgerIndexTest {
    @Test fun repeatRefreshCanUseOnlyVerifiedCanonicalRevisionAndBlob() {
        val revision = "1".repeat(40)
        val body = "## 关于隐\n- 合成测试"
        val blob = me.rerere.rikkahub.service.gitBlobId(body)
        val file = me.rerere.rikkahub.data.model.MemoryFile(AIRE_LEDGER_LOCAL,
            "---\nkind: aire_ledger\nrevision: $revision\nblob: $blob\n---\n$body", 0)
        assertTrue(file.isCurrentLedgerAt(revision))
        assertFalse(file.isCurrentLedgerAt("2".repeat(40)))
        assertFalse(file.copy(content = file.content + "changed").isCurrentLedgerAt(revision))
        assertFalse(file.copy(path = "/other.md").isCurrentLedgerAt(revision))
    }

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

    @Test fun changedFactRemainsReviewableEvenWithoutOrdinarySlotsAndNeverOverwritesTheLedger() {
        val index = AtomizationPlan(listOf(entry("隐喜欢星空。")))
        val changed = index.candidates("c#2", "我不喜欢星空", selected = true,
            label = EvidenceLabel("偏好", .99)).single()
        assertEquals("ledger", changed.ledgerId)
        assertTrue(changed.conflict)
        assertEquals("create", changed.action)
        assertNull(changed.target)
        assertEquals(AtomLane.CHECK, changed.reviewLane())
        assertEquals("我不喜欢星空", changed.statement)
        assertEquals(listOf(changed), candidatesForReview(listOf(changed), emptyList(), 0))
        assertEquals(listOf(changed), candidatesForReview(listOf(changed), emptyList(), 1))
    }

    @Test fun retainEveryLedgerCorrectionAndKeepOrdinarySuggestionsWithinTheCumulativeLimit() {
        val ordinary = AtomCandidate("create", "一个普通候选", "c#1", confidence = .65)
        val changed = ordinary.copy(source = "c#2", ledgerId = "ledger", conflict = true, confidence = .35)
        val mixed = listOf(ordinary, changed)
        assertEquals(listOf(changed), candidatesForReview(mixed, emptyList(), 0))
        assertEquals(listOf(changed, ordinary), candidatesForReview(mixed, emptyList(), 1))
        assertEquals(listOf(changed, ordinary), candidatesForReview(mixed, emptyList(), 2))
        assertEquals(listOf(changed), candidatesForReview(mixed, listOf(ordinary), 2))

        // A review list is paginated, not destructive. Even when the ordinary
        // ratio offers no room, every correction keeps its source and can be
        // inspected; equivalent proposals from the same source occur once.
        val corrections = List(60) { changed.copy(source = "c#${it + 2}") }
        val persisted = candidatesForReview(listOf(ordinary) + corrections + corrections, emptyList(), 0)
        assertEquals(corrections, persisted)
        assertEquals(listOf(24, 24, 12, 0), (0..3).map { atomReviewPage(persisted, it).size })
        assertEquals(corrections, (0..3).flatMap { atomReviewPage(persisted, it) })
        assertTrue(persisted.all { it.reviewLane() == AtomLane.CHECK && it.target == null })

        val optional = List(60) { ordinary.copy(source = "ordinary#${it + 1}") }
        val alreadyOffered = mutableListOf<AtomCandidate>()
        for (accepted in 0..1000) {
            val next = candidatesForReview(optional, alreadyOffered, reviewRoom(accepted, alreadyOffered.size))
            alreadyOffered += next
            assertEquals(accepted / 19, alreadyOffered.size)
            assertEquals(alreadyOffered.size, alreadyOffered.distinctBy { it.proposalKey() }.size)
            assertTrue(alreadyOffered.size * 20 <= accepted + alreadyOffered.size)
        }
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
