package me.rerere.rikkahub.data.repository

import androidx.compose.ui.geometry.Offset
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.ai.tools.*
import me.rerere.rikkahub.data.model.*
import me.rerere.rikkahub.ui.components.message.orbitSelection
import org.junit.Assert.*
import org.junit.Test

class Software63PolicyTest {
    private fun fact(
        value: String
    ) = MemoryAtom("id", "library", value, sourceKind = "CHAT", sourceRef = "w#m", createdAt = 1L, updatedAt = 2L)

    @Test fun resumeAfterReorderingAndMissingAnchors() {
        val ids = listOf("a", "b", "c")
        assertEquals(2, resumePosition(ids, 2, "b"))
        assertEquals(3, resumePosition(ids, 2, "c"))
        assertEquals(0, resumePosition(ids, 7, "removed"))
        assertEquals(0, resumePosition(emptyList(), 1, null))
    }

    @Test fun evidenceChangesDecideMergeOrSkip() {
        fun plan() = AtomizationPlan(listOf(fact("我喜欢蓝色")))
        assertEquals("skip", plan().candidates("w#m", "我偏爱蓝色").single().action)
        val row = plan().candidates("b#c", "我更喜欢蓝色").single()
        assertEquals("merge", row.action)
        assertEquals("b#c", row.source)
        assertEquals(2L, row.version)
        assertEquals("id", row.target)
        assertEquals("create", plan().candidates("b#d", "请记住下次带书").single().action)
    }

    @Test fun conflictingCorrectionsAreNeverAutoCommitted() {
        val plan = AtomizationPlan(listOf(fact("我喜欢蓝色")))
        val change = plan.candidates("w#n", "我讨厌蓝色").single()
        assertEquals("update", change.action)
        assertTrue(change.conflict)
        val pair = identifyConflicts(plan.candidates("w#p", "我住在上海。我现在住在天津。"))
        assertEquals(2, pair.size)
        assertTrue(pair.all { it.conflict })
    }

    @Test fun noSecretsNegatedRetentionOrQuestions() {
        val plan = AtomizationPlan(emptyList())
        for (text in listOf("请记住密码是1234", "我不喜欢下雨吗？", "我叫星河，别记", "我喜欢 https://example.org")) {
            assertTrue(plan.candidates("a#b", text).isEmpty())
        }
    }

    @Test fun exactGrantsIsolateActorsActionsProjectsAndArchiveWindows() {
        val body = buildJsonObject { put("conversation_id", "a") }
        val direct = requireNotNull(grantTarget("conversation_read", body))
        val request = buildJsonObject {
            put("action", "execute")
            put("tool_name", "conversation_read")
            put("arguments", body)
        }
        assertEquals(direct, grantTarget("infoset_tool_directory", request))
        assertNotEquals(direct, grantTarget("conversation_read", buildJsonObject { put("conversation_id", "b") }))
        val key = GrantKey("a", "p", "l", direct)
        assertNotEquals(key, key.copy(project = null))
        assertNotEquals(key, key.copy(actor = "b"))
        assertNotEquals(key, key.copy(session = "s"))
        assertNotEquals(key, key.copy(library = "elsewhere"))
        val add = grantTarget("memory_atom_write", buildJsonObject { put("action", "create") })
        assertNotEquals(add, grantTarget("memory_atom_write", buildJsonObject { put("action", "update") }))
        assertNotNull(grantTarget("memory_atom_commit", buildJsonObject { put("action", "commit") }))
        val ledger = grantTarget("memory_ledger", buildJsonObject { put("action", "refresh") })
        assertNotNull(ledger)
        assertNotEquals(ledger, grantTarget("memory_ledger", buildJsonObject { put("action", "status") }))
        assertNull(grantTarget("memory_ledger", buildJsonObject { put("action", "write") }))
        assertNull(grantTarget("memory_ledger", buildJsonObject { put("action", "refresh"); put("path", "other") }))
    }

    @Test fun irreversibleActionsCannotReuseGrants() {
        for (op in listOf("delete", "purge", "send", "pay", "bulk_delete", "payment")) {
            val raw = buildJsonObject { put("action", op) }
            assertNull(grantTarget("memory_atom_write", raw))
            assertTrue(danger("test", raw))
        }
        val empty = buildJsonObject {}
        assertNull(grantTarget("infoset_vault_append", empty))
        assertTrue(danger("infoset_vault_delete", empty))
        val restore = Json.parseToJsonElement("""{"restore":true}""")
        assertTrue(danger("memory_atom_revision", restore))
        assertNull(grantTarget("memory_atom_revision", restore))
        assertNull(grantTarget("memory_atom_commit", buildJsonObject { put("action", "undo") }))
    }

    @Test fun workBranchesProtectMainAndRequireImmutableRevision() {
        listOf("master", "main", "staging", "aire/../test", "aire/hidden.lock", "release/x", "aire/").forEach {
            assertTrue(runCatching { requireTemporaryBranch(it, "staging") }.isFailure)
        }
        requireTemporaryBranch("aire/feature-27", "staging")
        assertTrue(runCatching { pinnedRevision("main") }.isFailure)
        assertEquals("a".repeat(40), pinnedRevision("a".repeat(40)))
    }

    @Test fun manualTokenBudgetsAreExact() {
        assertEquals(80_000, parseContextBudget("80"))
        listOf("1 million", "1M", "100万", "1,000,000", "1000K").forEach {
            assertEquals(1_000_000, parseContextBudget(it))
        }
        listOf("", "-1", "20M", "1.23456K", "1e10").forEach { assertNull(parseContextBudget(it)) }
        assertEquals(90_012, parseContextBudget(90_012.budgetText()))
    }

    @Test fun orbitSelectsOnlyWithinHitArea() {
        val nodes = listOf(Offset(0f, 100f), Offset(100f, 100f))
        assertEquals(0, orbitSelection(Offset(12f, 105f), nodes, 37f))
        assertEquals(1, orbitSelection(Offset(102f, 103f), nodes, 37f))
        assertNull(orbitSelection(Offset(50f, 100f), nodes, 37f))
    }
}
