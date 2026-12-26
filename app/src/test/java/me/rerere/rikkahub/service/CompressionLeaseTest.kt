package me.rerere.rikkahub.service

import org.junit.Assert.*
import org.junit.Test

class CompressionLeaseTest {
    private val pending = CompressionLease("lease", "source-A", "boundary", "runtime")
    @Test fun unknownDispatchNeverAutomaticallyReplaysEvenWhenTailChanges() {
        assertEquals(CompressionLeaseAction.WAIT_UNKNOWN, compressionLeaseAction(pending, "source-A", true))
        assertEquals(CompressionLeaseAction.WAIT_UNKNOWN, compressionLeaseAction(pending, "source-B", true))
        assertEquals(CompressionLeaseAction.ACKNOWLEDGE_RETRY, compressionLeaseAction(pending, "source-A", false))
        val acknowledged = pending.copy(manualRetryAcknowledged = true)
        assertEquals(CompressionLeaseAction.START, compressionLeaseAction(acknowledged, "source-A", false))
        assertEquals(CompressionLeaseAction.WAIT_UNKNOWN, compressionLeaseAction(acknowledged, "source-A", true))
    }
    @Test fun validatedStagedResultIsReusedOnlyAgainstSameSource() {
        val stage = pending.copy(summary = "validated summary", attemptId = "provider-attempt")
        assertEquals(CompressionLeaseAction.REUSE, compressionLeaseAction(stage, "source-A", true))
        assertEquals(CompressionLeaseAction.REUSE, compressionLeaseAction(stage, "source-A", false))
        assertEquals(CompressionLeaseAction.WAIT_STAGED_MANUAL, compressionLeaseAction(stage, "source-B", true))
        assertEquals(CompressionLeaseAction.START, compressionLeaseAction(stage.copy(fromBackground = true), "source-B", true))
    }
    @Test fun digestDistinguishesNullableInputsOrderAndBoundaries() {
        fun digest(vararg values: String?) = CompressionSourceDigest().apply { values.forEach(::add) }.finish()
        assertEquals(digest("owner", "prefix"), digest("owner", "prefix"))
        assertNotEquals(digest("owner", "prefix"), digest("owner", "edited prefix"))
        assertNotEquals(digest("ab", "c"), digest("a", "bc"))
        assertNotEquals(digest(null, "x"), digest("", "x"))
    }
}
