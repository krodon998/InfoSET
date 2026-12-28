package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AtomDispatchFenceTest {
    private val cursor = AtomCursor(inputEpoch = "epoch", receipts = listOf("old"))
    private fun read(stamp: String = "source-proof"): AtomRead = AtomRead(0, 2,
        AtomPage(1, 0, null, 2, mapOf(0 to "synthetic text")), emptyMap(),
        mapOf(0 to AtomMark("m1", "USER", 1, stamp)))

    @Test fun dispatchFenceSurvivesSerializationAndExplicitRetryDoesNotMoveCursor() {
        val saved = cursor.copy(extractionDispatch = AtomDispatchFence("token", read().dispatchBasis(cursor)))
        val restored = Json.decodeFromString(AtomCursor.serializer(), Json.encodeToString(AtomCursor.serializer(), saved))
        val paused = restored.pauseUncertainExtraction()
        assertTrue(paused.paused)
        assertTrue(paused.status.contains("不会自动重发"))
        assertEquals(saved.extractionDispatch, paused.extractionDispatch)
        val retry = paused.confirmExtractionRetry()
        assertNull(retry.extractionDispatch)
        assertFalse(retry.paused)
        assertEquals(cursor.position, retry.position)
        assertEquals(cursor.receipts, retry.receipts)
    }

    @Test fun explicitSkipRequiresExactlyThePreviouslySentSourcePage() {
        val sent = read()
        val paused = cursor.copy(extractionDispatch = AtomDispatchFence("token", sent.dispatchBasis(cursor)))
            .pauseUncertainExtraction()
        assertTrue(runCatching { paused.skipUncertainExtraction(read("changed"), "m1") }.isFailure)
        val skipped = paused.copy(confirmedResendBasis = sent.dispatchBasis(cursor)).skipUncertainExtraction(sent, "m1")
        assertNull(skipped.confirmedResendBasis)
        assertEquals(1, skipped.position)
        assertEquals("m1", skipped.anchor)
        assertEquals(1, skipped.deferredExtractionPages)
        assertNull(skipped.extractionDispatch)
        assertEquals(cursor.receipts, skipped.receipts)
        assertTrue(skipped.suppressPrior)
    }
}
