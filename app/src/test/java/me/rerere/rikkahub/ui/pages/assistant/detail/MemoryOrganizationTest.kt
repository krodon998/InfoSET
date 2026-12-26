package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import org.junit.Assert.assertEquals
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
    fun inlineReviewAndSavedTagsUseTheSameOrderedNormalization() {
        assertEquals(listOf("星", "月亮"), normalizedAtomTags(" #星，月亮,  # 星  ,  ，# "))
        assertEquals(emptyList<String>(), normalizedAtomTags("  "))
    }
}
