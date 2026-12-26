package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.ai.ledgerDocument
import me.rerere.rikkahub.data.ai.ledgerFact
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun lyricsResolveMultiSourceProofAndRejectReplacedOrScopedEvidence() {
        val multi = a.copy(sourceKind = "CHAT", sourceRef = "thread#one")
        val primary = "CHAT" to "thread#one"
        val sources = setOf(primary, "CHAT" to "thread#two")
        val selected = requireNotNull(multi.ledgerFact(sources))
        val ledger = ledgerDocument("我们", "basis", listOf(selected, requireNotNull(b.ledgerFact())))
        val members = listOf(multi, b)
        assertEquals(members, recordLyrics(ledger, members, mapOf(multi.id to sources)))
        assertEquals(listOf(b), recordLyrics(ledger, members))
        assertEquals(listOf(b), recordLyrics(ledger, members, mapOf(multi.id to
            setOf(primary, "CHAT" to "thread#three"))))
        assertEquals(listOf(b), recordLyrics(ledger, members, mapOf(multi.id to sources),
            scoped = setOf(multi.id)))
    }

    @Test
    fun recordFaceClaimsOnlyHorizontalTravelTowardTheOtherFace() {
        assertTrue(RecordTurnPolicy.claim(false, -80f, 15f))
        assertFalse(RecordTurnPolicy.claim(false, 80f, 15f))
        assertTrue(RecordTurnPolicy.claim(true, 80f, 15f))
        assertFalse(RecordTurnPolicy.claim(true, -80f, 15f))
        assertFalse(RecordTurnPolicy.claim(true, 30f, 100f))
        assertFalse(RecordTurnPolicy.claim(false, -30f, 100f))
    }

    @Test
    fun pageTurnCanBeReversedUntilReleaseAndCannotOvershoot() {
        val width = 400f
        assertTrue(RecordTurnPolicy.finish(RecordTurnPolicy.progress(false, -170f, width)))
        assertFalse(RecordTurnPolicy.finish(RecordTurnPolicy.progress(false, -20f, width)))
        assertFalse(RecordTurnPolicy.finish(RecordTurnPolicy.progress(true, 170f, width)))
        assertTrue(RecordTurnPolicy.finish(RecordTurnPolicy.progress(true, 20f, width)))
        assertEquals(1f, RecordTurnPolicy.progress(false, -1000f, width), .001f)
        assertEquals(0f, RecordTurnPolicy.progress(true, 1000f, width), .001f)
    }

    @Test
    fun lyricReaderKeepsItsPositionWhenChangingFaces() {
        val record = GalaxyRecord(galaxy = "g", star = "b", lyrics = true, readingIndex = 3, readingOffset = 18)
        record.query = "query"
        record.finding = true
        record.reveal(false)
        record.reveal(true)
        assertEquals("g", record.galaxy)
        assertEquals("b", record.star)
        assertEquals(3, record.reading.firstVisibleItemIndex)
        assertEquals(18, record.reading.firstVisibleItemScrollOffset)
        assertEquals("", record.query)
        assertFalse(record.finding)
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
