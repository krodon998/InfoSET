package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test

class MemoryDecisionPolicyTest {
    private fun atom(id: Int = 0) = MemoryAtom("a$id", "local", "隐喜欢蓝色 $id", createdAt = 1, updatedAt = 2)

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
