package me.rerere.rikkahub.data.repository

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class V85ReviewCheckpointTest {
    private fun run() = ReviewProgress("run", "gal-a", 3,
        listOf("anchor", "donor", "old", "anchor", "other"), 0, Int.MAX_VALUE,
        fullReview = true, wholeLibrary = true, pageEnds = listOf(2, 3, 5),
        frozenMembers = mapOf("anchor" to setOf("gal-a"), "donor" to setOf("gal-b"),
            "old" to emptySet(), "other" to setOf("gal-a")), pendingDecision = true)
    @Test fun frozenGrantDoesNotExpandAndPausedRunKeepsExactPlannedBoundaries() {
        val original = run()
        assertTrue(original.ownsReviewMember("donor", listOf("gal-b")))
        assertTrue(original.ownsReviewMember("old", emptyList()))
        assertFalse(original.ownsReviewMember("unknown", emptyList()))
        assertFalse(original.ownsReviewMember("donor", listOf("gal-b", "gal-c")))
        assertFalse(original.copy(wholeLibrary = false).ownsReviewMember("donor", listOf("gal-b")))
        assertEquals(listOf("anchor", "donor"), original.batch)
        val first = original.advance(0, emptyList(), 0)
        val restored = Json.decodeFromString<ReviewProgress>(Json.encodeToString(first.pauseWith("budget")))
        assertFalse(restored.accepts("run", 1, 0, 0, 0))
        assertEquals(listOf("old"), restored.copy(paused = false).batch)
        val next = restored.copy(paused = false).advance(1, emptyList(), 0)
        assertEquals(listOf("anchor", "other"), next.batch)
        assertTrue(next.advance(2, emptyList(), 0).readyForDecision)
    }

    @Test fun fullPagesRequireRealCoverageAndNonOverlappingKeepRationales() {
        val c = ReviewChoice(0, duplicate = 1, mergeSummary = "三颗阅读资料", mergeKind = "theme", donors = listOf(2))
        val reply = """{"changes":[{}],"kept":[{"n":3,"reason":"independent"}]}"""
        assertEquals(mapOf(3 to "independent"), fullReviewKeeps(reply, 4, listOf(c)))
        assertTrue(runCatching { fullReviewKeeps("""{"changes":[]}""", 4, emptyList()) }.isFailure)
        assertTrue(runCatching { fullReviewKeeps(reply.replace("3,", "2,"), 4, listOf(c)) }.isFailure)
        assertTrue(runCatching { fullReviewKeeps(reply.replace("independent", "invented"), 4, listOf(c)) }.isFailure)
    }

    @Test fun pendingGroupCannotBeDecodedAsItsFirstPair() {
        val note = ReviewNote("one", 1L, merge = "two", mergeVersion = 2L,
            mergeKind = "theme", mergeSummary = "reading", extraDonors = mapOf("three" to 3L))
        val after = Json.decodeFromString<ReviewNote>(Json.encodeToString(note))
        assertEquals(listOf("one", "two", "three"), after.allIds)
        assertTrue(runCatching { run().advance(0, listOf(after), 0) }.isFailure)
        val old = Json.decodeFromString<ReviewNote>("""{"id":"old","version":1,"merge":"b","mergeVersion":2}""")
        assertEquals(listOf("old", "b"), old.allIds)
    }
}
