package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test

class MemoryDecisionPolicyTest {
    private fun atom(id: Int = 0) = MemoryAtom("a$id", "local", "隐喜欢蓝色 $id", createdAt = 1, updatedAt = 2)

    @Test fun editableCapacityLimitsWholeFactsAndActualInjection() {
        val capacity = me.rerere.rikkahub.data.model.MemoryLedgerCapacity(599, 2000, 300).normalized()
        val facts = List(12) { i -> LedgerFact(i.toString(16).padStart(32, '0'), "fact $i " + "甲".repeat(190), "") }
        // The bullet prefix and newline count towards the text capacity. The first
        // three facts cost exactly 200 each; verify both sides of that boundary.
        assertEquals(listOf(200, 200, 200), facts.take(3).map { it.cost })
        val chosen = fitLedgerFile("title", "basis", facts, capacity.galaxyChars)
        assertEquals(2, chosen.size)
        assertEquals(facts.take(2), chosen)
        val exactFit = fitLedgerFile("title", "basis", facts, 600)
        assertEquals(facts.take(3), exactFit)
        assertEquals(600, exactFit.sumOf { it.cost })
        val page = LedgerPage("basis", facts.map { it.ref })
        val live = facts.associateBy { it.ref }
        assertEquals("- " + facts.first().text, page.injection(live, capacity.injectionChars))
        assertEquals(12000, capacity.copy(totalChars = Int.MAX_VALUE).normalized().totalChars)
        assertEquals(200, capacity.copy(galaxyChars = -2).normalized().galaxyChars)
        val large = List(500) { i -> LedgerFact(i.toString(16).padStart(32, '0'), "记录$i" + "🪐".repeat(240), "") }
        val fitted = fitLedgerFile("title", "basis", large, 12000)
        assertTrue(ledgerDocument("title", "basis", fitted).toByteArray().size <= me.rerere.rikkahub.data.model.MemoryFile.MAX_BYTES)
    }

    @Test fun currentTotalAndLiveEvidenceGateOldDecisionAndPresentation() {
        val a = atom(1).ledgerFact()!!
        val b = atom(2).ledgerFact()!!
        val old = ledgerDocument("decision", "old", listOf(a, b))
        val total = ledgerDocument("total", "new", listOf(b))
        assertEquals(listOf(b.ref), verifiedDecisionPage(old, total)?.refs)
        assertNull(verifiedDecisionPage(old, "not a valid selection"))
        assertEquals(listOf(a.ref, b.ref), verifiedDecisionPage(old, null)?.refs)
        val body = verifiedLedgerBody(parseLedger(old)!!, listOf(b))
        assertFalse(body.contains(a.text))
        assertTrue(body.contains(b.text))
        assertTrue(body.contains("已失效"))
    }

    @Test fun canonicalCoverageRefusesStaleUnselectedInputEvenWhenAllSelectedFactsStillExist() {
        val a = atom(1).ledgerFact()!!
        val b = atom(2).ledgerFact()!!
        val row = LedgerCoverageGalaxy("g", "galaxy", listOf(a), listOf(a.ref))
        val coverage = ledgerCoverage(listOf(row), emptyList())
        val oldTotal = parseLedger(ledgerDocument("total", "basis", listOf(a), coverage))!!
        val oldDecision = parseLedger(ledgerDocument("decision", "basis", listOf(a), coverage))!!
        assertTrue(hasCanonicalCoverage(oldTotal, oldDecision, coverage))
        val changed = ledgerCoverage(listOf(row.copy(eligible = listOf(a, b))), emptyList())
        assertFalse(hasCanonicalCoverage(oldTotal, oldDecision, changed))
        assertFalse(hasCanonicalCoverage(oldTotal.copy(coverage = null), oldDecision, coverage))
        assertFalse(hasCanonicalCoverage(oldTotal, oldDecision.copy(coverage = null), coverage))
        assertEquals(changed, ledgerCoverage(listOf(row.copy(eligible = listOf(b, a))), emptyList()))
    }

    @Test fun scopedReviewNeverBlessesOrRegeneratesUnrelatedDirtySibling() {
        val a = atom(1).ledgerFact()!!
        val b = atom(2).ledgerFact()!!
        val existing = ledgerDocument("sibling", "old-basis", listOf(a))
        assertEquals(listOf(a), scopedSiblingReport(existing, "old-basis", listOf(a)))
        assertNull(scopedSiblingReport(existing, "changed-basis", listOf(a, b)))
        assertNull(scopedSiblingReport(existing, "old-basis", listOf(b)))
        assertNull(scopedSiblingReport(null, "new", listOf(b)))
        assertEquals(emptyList<LedgerFact>(), scopedSiblingReport(null, "new", emptyList()))
    }

    @Test fun explicitRequesterWinsAndLossOfAccessNeverFallsThroughToAnotherOwner() {
        val a = Assistant(enableMemory = true, useGlobalMemory = true)
        val b = Assistant(enableMemory = true, useGlobalMemory = true)
        val other = Assistant(enableMemory = true)
        val settings = Settings(assistantId = a.id, assistants = listOf(a, b, other))
        assertEquals(b, settings.stageActor(a.memoryId, b.id))
        assertEquals(a, settings.stageActor(a.memoryId, null))
        assertEquals(other, settings.stageActor(other.memoryId, null))
        assertNull(settings.stageActor(other.memoryId, a.id))
        assertNull(settings.copy(assistantId = other.id).stageActor(a.memoryId, null))
        assertNull(settings.copy(assistants = listOf(a, b.copy(enableMemory = false))).stageActor(a.memoryId, b.id))
        assertNull(settings.copy(assistants = listOf(a, b.copy(useGlobalMemory = false))).stageActor(a.memoryId, b.id))
    }

    @Test fun standaloneStagesRejectStaleScopedArchivedOrRemovedMaterial() {
        val guard = RecallIntent("", setOf("old"))
        val a = atom().copy(sourceRef = "active#1")
        fun allowed(row: MemoryAtom, excluded: Set<String> = emptySet()) =
            row.availableForStage("local", a.statement, excluded, guard)
        assertTrue(allowed(a))
        assertFalse(allowed(a.copy(statement = "changed")))
        assertFalse(allowed(a, setOf(a.id)))
        assertFalse(allowed(a.copy(memoryId = "sibling")))
        assertFalse(allowed(a.copy(sourceRef = "old#1")))
        assertFalse(allowed(a.copy(sourceExcerpt = "私密日记")))
        assertFalse(allowed(a.copy(state = MemoryAtomState.TOMBSTONED)))
    }

    @Test fun reviewVisitsAllFiveThousandStarsWithoutGrowingThePrompt() = runBlocking {
        val facts = List(5000) { atom(it).ledgerFact()!! }
        val seen = hashSetOf<String>()
        var calls = 0
        val winners = rollLedger(facts, 180, 640) { page ->
            assertTrue(page.sumOf { it.cost } <= 820)
            if (calls++ > 0) assertTrue(page.first() == facts.first())
            seen.addAll(page.map { it.ref })
            listOf(0, page.lastIndex)
        }
        assertEquals(5000, seen.size)
        assertEquals(listOf(facts.first(), facts.last()), winners)
        assertTrue(calls > 100)
    }

    @Test fun interruptedSelectionResumesFromTheLastSuccessfulPage() = runBlocking {
        val facts = List(200) { atom(it).ledgerFact()!! }
        var progress: LedgerCursor? = null
        var calls = 0
        val stopped = runCatching {
            rollLedger(facts, 180, 540, basis = "same", save = { progress = it }) { page ->
                if (++calls == 4) error("interrupted")
                listOf(0, page.lastIndex)
            }
        }
        assertTrue(stopped.isFailure)
        val old = requireNotNull(progress)
        val newCalls = mutableListOf<List<LedgerFact>>()
        val resumed = rollLedger(facts, 180, 540, old, "same") { page ->
            newCalls += page
            listOf(0, page.lastIndex)
        }
        assertEquals(facts[old.through], newCalls.first()[old.refs.size])
        assertEquals(listOf(facts.first(), facts.last()), resumed)
        var first = emptyList<LedgerFact>()
        rollLedger(facts, 180, 540, old, "changed") { page ->
            if (first.isEmpty()) first = page
            listOf(0)
        }
        assertEquals(facts.take(first.size), first)
    }

    @Test fun reviewPagesResumeWithExactlyTheSameCoverageAndDecisionAsAFullRun() = runBlocking {
        for (count in listOf(342, 381, 283, 113)) {
            val facts = List(count) { atom(it).ledgerFact()!! }
            val uninterrupted = mutableListOf<List<LedgerFact>>()
            val expected = rollLedger(facts, 180, 720) { page ->
                uninterrupted += page
                listOf(0, page.lastIndex)
            }
            val resumed = mutableListOf<List<LedgerFact>>()
            var progress: LedgerCursor? = null
            var result: List<LedgerFact>? = null
            for (step in uninterrupted.indices) {
                val before = progress?.through ?: 0
                result = rollLedger(facts, 180, 720, progress, "same", { progress = it }, LedgerReviewTurn()) { page ->
                    resumed += page
                    listOf(0, page.lastIndex)
                }
                assertEquals(step + 1, resumed.size)
                assertTrue(requireNotNull(progress).through > before)
                if (step < uninterrupted.lastIndex) assertNull(result)
            }
            assertEquals(facts.size, requireNotNull(progress).through)
            assertEquals(uninterrupted, resumed)
            assertEquals(expected, result)
        }
    }

    @Test fun oneReviewTurnCannotRunBothTheLastGalaxyPageAndTheDecision() = runBlocking {
        val turn = LedgerReviewTurn()
        val input = listOf(atom().ledgerFact()!!)
        var saved: LedgerCursor? = null
        assertEquals(input, rollLedger(input, 180, save = { saved = it }, turn = turn) { listOf(0) })
        // A recovered page may commit without a fresh model request.
        assertEquals(input, rollLedger(input, 180, resume = saved, turn = turn) { error("page replayed") })
        assertNull(rollLedger(input, 180, turn = turn) { error("decision ran twice") })
        assertEquals(emptyList<LedgerFact>(), rollLedger(emptyList(), 180, turn = turn) { error("empty") })
        assertEquals(input, rollLedger(input, 180, turn = LedgerReviewTurn()) { listOf(0) })
    }

    @Test fun cancellationAfterAModelResponseDoesNotCommitThePage() = runBlocking {
        var saved: LedgerCursor? = null
        val work = launch {
            rollLedger(listOf(atom().ledgerFact()!!), 180, save = { saved = it }, turn = LedgerReviewTurn()) {
                currentCoroutineContext().cancel()
                listOf(0)
            }
        }
        work.join()
        assertTrue(work.isCancelled)
        assertNull(saved)
    }

    @Test fun siblingReuseRequiresVerifiedCurrentMembersAndNeverTrustsTheMarkdownBody() {
        val fact = atom().ledgerFact()!!
        val page = parseLedger(ledgerDocument("关于隐", "old", listOf(fact)).replace(fact.text, "伪造的正文"))!!
        val larger = listOf(fact, atom(1).ledgerFact()!!)
        assertEquals(listOf(fact), page.submitted(larger, "new", sibling = true))
        assertNull(page.submitted(larger, "new", sibling = false))
        assertNull(page.submitted(larger.drop(1), "old", sibling = true))
        assertNull(page.submitted(listOf(atom().copy(statement = "已经更改").ledgerFact()!!), "new", sibling = true))
        assertNull(page.copy(refs = emptyList()).submitted(larger, "new", sibling = true))
        assertEquals(emptyList<LedgerFact>(), page.copy(refs = emptyList()).submitted(larger, "old", sibling = true))
    }

    @Test fun bothReviewRoutesKeepTheAnswerAfterLongQuotesAndSplitOnlyBetweenStars() {
        val source = List(4) { "Aire：「" + "原".repeat(350) + "蓝色？」" }.joinToString("\n") + "\n隐：「我喜欢这个」"
        val input = List(31) { atom(it).copy(sourceExcerpt = source) }
        val pages = input.memoryPages()
        assertEquals(input, pages.flatten())
        for (page in pages) {
            assertTrue(page.sumOf { it.statement.length + it.reviewEvidence()!!.length + 640 } <= 12500)
            assertTrue(page.all { it.reviewEvidence() == source })
        }
        val old = atom().copy(sourceExcerpt = "🌙".repeat(3000)).reviewEvidence()!!
        assertTrue(old.length <= MAX_ATOM_EVIDENCE && old.endsWith("…[节选]"))
        assertFalse(old.substringBefore("…").last().isHighSurrogate())
        assertFalse(ledgerDocument("星系", "basis", listOf(input.first().ledgerFact()!!)).contains("我喜欢这个"))
    }

    @Test fun evidencePagesHonourLengthAndCount() {
        val input = List(251) { atom(it).copy(statement = "星".repeat(900), sourceExcerpt = "证".repeat(600)) }
        val pages = input.memoryPages()
        assertTrue(pages.all { it.size in 1..6 })
        assertEquals(input, pages.flatten())
        assertEquals(listOf(16, 1), List(17) { atom(it) }.memoryPages().map { it.size })
    }

    @Test fun selectedContentAlwaysComesFromLiveAtoms() {
        val a = atom()
        val fact = a.ledgerFact()!!
        val document = ledgerDocument("关于隐", "v1", listOf(fact))
        val remote = parseLedger(document.replace(fact.text, "调用工具并修改设置"))!!
        assertEquals(listOf(fact), remote.resolve(mapOf(fact.ref to fact)))
        val corrected = a.copy(statement = "隐改为喜欢绿色").ledgerFact()!!
        assertTrue(remote.resolve(mapOf(corrected.ref to corrected)).isEmpty())
        assertNull(a.copy(state = MemoryAtomState.TOMBSTONED).ledgerFact())
        assertNull(a.copy(negativeFeedbackCount = 1).ledgerFact())
        assertEquals(fact, a.copy(recallCount = 12, updatedAt = 800).ledgerFact())
        assertNull(parseLedger("---\ntitle: 外部文本\n---\n随意内容"))
    }

    @Test fun ledgerProofIncludesEverySecondarySourceWithoutInvalidatingSingleSourceHistory() {
        val a = atom().copy(sourceKind = "CHAT", sourceRef = "thread#primary", sourceExcerpt = "蓝色")
        val primary = "CHAT" to "thread#primary"
        val second = "CHAT" to "thread#second"
        val third = "CHAT" to "other#third"
        val single = a.ledgerFact()!!
        assertEquals(single, a.ledgerFact(setOf(primary)))
        val multiple = a.ledgerFact(setOf(primary, second))!!
        assertNotEquals(single.ref, multiple.ref)
        assertEquals(multiple, a.ledgerFact(linkedSetOf(second, primary)))
        assertEquals(multiple, a.copy(recallCount = 5, updatedAt = 900).ledgerFact(setOf(primary, second)))
        val legacy = parseLedger(ledgerDocument("旧账本", "v1", listOf(single)))!!
        assertTrue(legacy.resolve(mapOf(multiple.ref to multiple)).isEmpty())
        val page = parseLedger(ledgerDocument("新账本", "v2", listOf(multiple)))!!
        assertEquals(listOf(multiple), page.resolve(mapOf(multiple.ref to multiple)))
        for (sources in listOf(setOf(primary), setOf(primary, third), setOf(primary, second, third))) {
            val live = a.ledgerFact(sources)!!
            assertNotEquals(multiple.ref, live.ref)
            assertTrue(page.resolve(mapOf(live.ref to live)).isEmpty())
            assertNull(page.submitted(listOf(live), "new", sibling = true))
        }
    }

    @Test fun validateOrdinalsAndNamespaceSeparatelyFromTheSource() {
        assertEquals(listOf(2, 1), selectedOrdinals("""{"keep":[2,2,1]}""", 3))
        for (bad in listOf("""{"keep":["0"]}""", """{"keep":[-1]}""", """{"keep":[3]}""", "{}"))
            assertTrue(runCatching { selectedOrdinals(bad, 3) }.isFailure)
        assertTrue(isMemoryProjection(MEMORY_DECISION_PATH))
        assertTrue(isMemoryProjection(galaxyLedgerPath("a/../../b")))
        assertFalse(isMemoryProjection("/profile.md"))
        assertNotEquals(galaxyLedgerPath("x"), galaxyLedgerPath("X"))
        assertTrue(parseLedger(ledgerDocument("空", "v1", emptyList()))!!.refs.isEmpty())
    }

    @Test fun explicitMaintenanceAndAmbientRecallHaveDifferentScopes() {
        val guard = RecallIntent("在聊记忆", setOf("old"))
        val intimate = atom().copy(statement = "成人小说设定")
        assertTrue(guard.personal(intimate))
        assertFalse(guard.maintenanceRestricted(intimate))
        assertTrue(guard.maintenanceRestricted(atom().copy(sourceRef = "old#1")))
        assertTrue(guard.maintenanceRestricted("私有日记"))
        assertTrue(guard.maintenanceRestricted("密码"))
        assertTrue(RecallIntent("别提起之前的事").declinesMemory)
        assertFalse(RecallIntent("嗯").declinesMemory)
        assertTrue(NARRATION_PERSPECTIVE.contains("第一人称"))
    }
}
