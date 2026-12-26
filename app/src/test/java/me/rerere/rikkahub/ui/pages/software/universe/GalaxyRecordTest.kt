package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.ai.ledgerDocument
import me.rerere.rikkahub.data.ai.ledgerFact
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalaxyRecordTest {
    private val a = MemoryAtom("a", "home", "先读一封信", createdAt = 1, updatedAt = 1)
    private val b = a.copy(id = "b", statement = "晚上继续看星图")
    private val c = a.copy(id = "c", statement = "保留原文")
    private val page = ledgerDocument("我们", "basis", listOf(c, b, a).map { requireNotNull(it.ledgerFact()) })

    @Test
    fun lyricsFollowLedgerOrderAndUseOnlyCurrentMembers() {
        val other = a.copy(id = "other")
        assertEquals(listOf(c, a), recordLyrics(page, listOf(a, other, c)))
        assertEquals(listOf(b, a), recordLyrics(page, listOf(a, b, c.copy(memoryId = "different"))))
    }

    @Test
    fun oldTextCannotResurfaceAfterEditingOrWithdrawingEvidence() {
        val current = listOf(a.copy(statement = "新的说法"), b.copy(state = MemoryAtomState.TOMBSTONED),
            c.copy(sourceExcerpt = "更正后的原话"))
        assertTrue(recordLyrics(page, current).isEmpty())
        assertTrue(recordLyrics(page.substringBefore("\n---\n"), listOf(a, b, c)).isEmpty())
        assertTrue(recordLyrics(null, listOf(a)).isEmpty())
    }
}
