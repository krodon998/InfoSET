package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryOrganizationTest {
    private fun atom(id: String, window: String) = MemoryAtom(
        id = id,
        memoryId = "library",
        statement = "那天的月亮",
        createdAt = 1L,
        updatedAt = 1L,
        sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
        sourceRef = "$window#message",
    )

    @Test
    fun returningFromReviewPrioritizesTheExactWindowAndKeepsOtherSourcesSearchable() {
        val a = atom("a", "window-10").copy(tags = listOf("记忆"))
        val b = atom("b", "window-1")
        val rows = listOf(a, b)
        assertEquals(listOf(b, a), editableAtoms(rows, "月亮", "window-1"))
        assertEquals(listOf(a), editableAtoms(rows, " #记忆 ", "window-1"))
        assertEquals(rows, editableAtoms(rows, "", null))
    }

    @Test
    fun readOnlyMarkdownAndDeletedAtomsNeverAppearAsEditable() {
        val source = atom("a", "same")
        val tombstone = source.copy(id = "b", state = MemoryAtomState.TOMBSTONED)
        val markdown = source.copy(id = "c", sourceKind = AtomicMemoryRepository.MARKDOWN_SOURCE)
        assertEquals(listOf(source), editableAtoms(listOf(tombstone, source, markdown), "", "same"))
        assertEquals(listOf(source, markdown), editableAtoms(listOf(tombstone, source, markdown), "", "same", includeLedger = true))
    }

    @Test
    fun workbenchDefaultsToBodySearchAndAllowsExplicitTagSearch() {
        val a = atom("a", "window").copy(tags = listOf("记忆"))
        assertEquals(emptyList<MemoryAtom>(), editableAtoms(listOf(a), "记忆", null, explicitTagSearchOnly = true))
        assertEquals(listOf(a), editableAtoms(listOf(a), "#记忆", null, explicitTagSearchOnly = true))
        assertEquals(listOf(a), editableAtoms(listOf(a), "月亮", null, explicitTagSearchOnly = true))
    }

    @Test
    fun markingImportanceDoesNotPinOrUnpinLedgerCandidate() {
        val a = atom("a", "window")
        assertFalse(workspaceAtomImportant(a.copy(pinned = true)))
        val important = workspaceAtomImportanceDraft(a, true)
        assertEquals(.7, important.importance!!, .0)
        assertFalse(important.pinned)
        val cleared = workspaceAtomImportanceDraft(a.copy(importance = .9, pinned = true), false)
        assertEquals(null, cleared.importance)
        assertTrue(cleared.pinned)
    }

    @Test
    fun primaryMembershipAppearsFirstAndArchivedIsNotAHome() {
        val a = me.rerere.rikkahub.data.repository.MemoryGalaxy("a", "library", "其他", null, null, "user", 1L, 1L, setOf("star"))
        val b = a.copy(id = "b", name = "主要")
        val archived = a.copy(id = "c", name = "归档", status = "ARCHIVED")
        val primary = me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity("b", "star", "user", 1L, role = "ANCHOR")
        assertEquals(listOf("主要", "其他"), workspaceAtomMembershipNames("star", listOf(a, archived, b), listOf(primary)))
    }

    @Test
    fun inlineReviewAndSavedTagsUseTheSameOrderedNormalization() {
        assertEquals(listOf("星", "月亮"), normalizedAtomTags(" #星，月亮,  # 星  ,  ，# "))
        assertEquals(emptyList<String>(), normalizedAtomTags("  "))
    }
}
