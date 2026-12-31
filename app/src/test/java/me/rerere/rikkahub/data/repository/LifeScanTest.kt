package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class LifeScanTest {
    private fun plan() = LifeScan("actor", "scope", "revision", (10..26).map { "$it.md" },
        LifeScan.id("actor", "request"), 1L)

    @Test fun boundariesAndCancellation() {
        var scan = plan()
        for (size in listOf(8, 8, 1)) {
            assertEquals(size, scan.next.size)
            for (path in scan.next) scan = scan.advance(LifeScanItem(path, "blob", "digest", 10, "mailbox"))
        }
        assertTrue(scan.ready)
        assertTrue(scan.next.isEmpty())
        assertFalse(scan.copy(cancelled = true).ready)
        assertTrue(plan().copy(cancelled = true).next.isEmpty())
        assertTrue(scan.expired(86_400_001L))
    }

    @Test fun pinActorScopePathsAndContent() {
        val scan = plan()
        assertNotEquals(scan.operationId, LifeScan.id("other", "request"))
        assertNotEquals(scan.fingerprint, scan.copy(scope = "other").fingerprint)
        assertNotEquals(scan.fingerprint, scan.copy(revision = "moved").fingerprint)
        val first = LifeScanItem("10.md", "a", "hash", 12, "note")
        assertNotEquals(scan.advance(first).scanHash, scan.advance(first.copy(digest = "other")).scanHash)
        assertTrue(runCatching { scan.advance(first.copy(path = "11.md")) }.isFailure)
        assertTrue(runCatching { scan.advance(first.copy(size = LifeScan.MAX_BYTES + 1)) }.isFailure)
        assertTrue(runCatching { scan.copy(paths = scan.paths + scan.paths) }.isFailure)
    }
}
