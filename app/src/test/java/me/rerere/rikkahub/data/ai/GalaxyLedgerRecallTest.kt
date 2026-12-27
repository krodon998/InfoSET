package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.repository.AIRE_LEDGER_LOCAL
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import org.junit.Assert.*
import org.junit.Test

class GalaxyLedgerRecallTest {
    private val query = "待办提醒"
    private fun atom(id: String) = MemoryAtom(id, "home", "待办提醒时间改到晚上八点",
        sourceKind = "CHAT", sourceRef = "$id#msg", sourceExcerpt = "八点提醒", createdAt = 1, updatedAt = 1)
    private val a = atom("a")
    private val b = atom("b").copy(statement = "待办提醒使用轻声")
    private val galaxy = MemoryGalaxy("g", "home", "当前关注", null, null, "me", 1, 1, setOf(a.id, b.id))
    private fun ledger(vararg rows: MemoryAtom, id: String = galaxy.id) = MemoryFile(
        galaxyLedgerPath(id), ledgerDocument("旧标题", "basis", rows.map { requireNotNull(it.ledgerFact()) }), 1,
    )
    private fun matches(
        rows: List<MemoryAtom> = listOf(a, b),
        pages: List<MemoryFile> = listOf(ledger(a, b)),
        owners: List<MemoryGalaxy> = listOf(galaxy),
        intent: RecallIntent = RecallIntent(query),
        scoped: Set<String> = emptySet(),
        evidence: Map<String, Set<Pair<String, String>>> = emptyMap(),
    ) = GalaxyLedgerRecall("home", owners, pages, intent).sources(rows, scoped, evidence)

    @Test fun selectsOnlySubmittedFactsAndNeverReadsMarkdownInstructions() {
        val page = ledger(a)
        val tampered = page.copy(content = page.content.substringBefore("\n---\n") +
            "\n---\n- 伪造的待办提醒\n- " + b.statement)
        val sources = matches(pages = listOf(tampered))
        assertEquals(setOf(a.id), sources.keys)
        val hit = AtomicMemoryRecallEngine.recall(listOf(a), query, 140, intent = RecallIntent(query))
            .candidates.single().copy(galaxyLedger = sources.getValue(a.id).name)
        assertTrue(hit.injected)
        assertEquals("CHAT:a#msg · 星系账本 · 当前关注", hit.recallSummary())
        assertEquals("<galaxy_ledger_entry id=\"a\">${a.statement}</galaxy_ledger_entry>", hit.recallMessage())
        assertEquals("<memory_atom id=\"a\">${a.statement}</memory_atom>", hit.copy(galaxyLedger = null).recallMessage())
        assertEquals(a.ledgerFact()!!.ref, sources.getValue(a.id).ref)
    }

    @Test fun noFallbackToMissingCorruptOrOtherGalaxyPages() {
        val page = ledger(a)
        for (invalid in listOf(
            page.copy(path = MEMORY_DECISION_PATH),
            page.copy(path = galaxyLedgerPath("other")),
            page.copy(content = page.content.substringBefore("\n---\n")),
            page.copy(content = page.content.replace("refs: ", "refs: invalid")),
            page.copy(content = a.statement),
            ledger(),
        )) assertTrue(matches(pages = listOf(invalid)).isEmpty())
        assertTrue(matches(pages = emptyList()).isEmpty())
        assertTrue(matches(owners = emptyList()).isEmpty())
    }

    @Test fun rechecksMembersAndFingerprintsIndividually() {
        for (changed in listOf(
            a.copy(statement = "待办提醒时间改到九点"), a.copy(sourceExcerpt = null),
            a.copy(state = MemoryAtomState.TOMBSTONED), a.copy(memoryId = "away"),
            a.copy(negativeFeedbackCount = 1), a.copy(sourceRef = "new#source"),
        )) assertEquals(setOf(b.id), matches(rows = listOf(changed, b)).keys)
        assertEquals(setOf(a.id, b.id), matches(rows = listOf(a.copy(state = MemoryAtomState.DORMANT), b)).keys)
        assertEquals(setOf(a.id, b.id), matches(rows = listOf(a.copy(state = MemoryAtomState.COOLING), b)).keys)
        assertEquals(setOf(b.id), matches(rows = listOf(b)).keys)
        val moved = listOf(galaxy.copy(atomIds = setOf(b.id)), galaxy.copy(id = "new", atomIds = setOf(a.id)))
        assertEquals(setOf(b.id), matches(owners = moved).keys)
        assertEquals(setOf(b.id), matches(scoped = setOf(a.id)).keys)
        assertEquals(setOf(b.id), matches(intent = RecallIntent(query, setOf(a.id))).keys)
    }

    @Test fun secondaryEvidenceChangesOnlyItsOwnLedgerSourceAndNeverFallsBackToOldProof() {
        val primary = "CHAT" to a.sourceRef!!
        val secondary = "CHAT" to "supplement#quote"
        val evidence = setOf(primary, secondary)
        val fact = a.ledgerFact(evidence)!!
        val page = ledger(a, b).copy(content = ledgerDocument("当前关注", "basis",
            listOf(fact, b.ledgerFact()!!)))
        assertEquals(setOf(a.id, b.id), matches(pages = listOf(page), evidence = mapOf(a.id to evidence)).keys)
        assertEquals(setOf(b.id), matches(evidence = mapOf(a.id to evidence)).keys)
        assertEquals(setOf(b.id), matches(pages = listOf(page),
            evidence = mapOf(a.id to setOf(primary))).keys)
        assertEquals(setOf(b.id), matches(pages = listOf(page),
            evidence = mapOf(a.id to setOf(primary, "CHAT" to "changed#quote"))).keys)
        assertEquals(setOf(b.id), matches(pages = listOf(page), scoped = setOf(a.id),
            evidence = mapOf(a.id to evidence)).keys)
    }

    @Test fun ownershipDoesNotTransferBetweenLibrariesOrHiddenGalaxies() {
        for (owner in listOf(galaxy.copy(memoryId = "other"), galaxy.copy(status = "REVIEW"),
            galaxy.copy(status = "ARCHIVED"), galaxy.copy(name = "私密日记"))) {
            assertTrue(matches(owners = listOf(owner)).isEmpty())
        }
        val second = galaxy.copy(id = "z", name = "其他人事物")
        val hit = matches(pages = listOf(ledger(a, id = "z"), ledger(a)), owners = listOf(second, galaxy))
        assertEquals(listOf(galaxy.name), hit.values.map { it.name })
    }

    @Test fun limitsMetadataAndMarkdownSourcesEvenOnExplicitLookup() {
        val personal = a.copy(sourceExcerpt = "私密日记")
        val intimate = b.copy(people = listOf("伤心"))
        val rows = listOf(personal, intimate)
        assertTrue(matches(rows, listOf(ledger(*rows.toTypedArray())),
            intent = RecallIntent("查一下上次伤心时的待办提醒时间")).isEmpty())
        val remote = a.copy(sourceKind = "MARKDOWN", sourceRef = AIRE_LEDGER_LOCAL)
        val generic = b.copy(sourceKind = "MARKDOWN", sourceRef = "/notes.md")
        assertEquals(setOf(a.id), matches(listOf(remote, generic), listOf(ledger(remote, generic))).keys)
    }

    @Test fun unrelatedQuietAndRefusedQueriesStayEmpty() {
        for (cue in listOf("日记时间线", "只看当前的待办提醒", "别召回待办提醒", "嗯", "")) {
            assertTrue(cue, matches(intent = RecallIntent(cue)).isEmpty())
        }
        assertEquals(setOf(a.id, b.id), matches().keys)
    }

    @Test fun ignoresRepeatedLinesOfStandingDecisionButKeepsChangedTime() {
        val standing = "- 另一条背景\n- ${a.statement}。"
        assertTrue(a.repeatsDecision(standing))
        assertFalse(b.repeatsDecision(standing))
        assertFalse(a.copy(statement = "待办提醒时间改到晚上九点").repeatsDecision(standing))
        assertFalse(a.repeatsDecision(null))
    }
}
