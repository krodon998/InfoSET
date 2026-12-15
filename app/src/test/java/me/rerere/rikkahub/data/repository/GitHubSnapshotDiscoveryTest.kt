package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class GitHubSnapshotDiscoveryTest {
    @Test fun scanCursorAdvancesOverNonMatchesAndPinsOrdering() {
        val first = githubScanPage(listOf("z.txt", "a.md", "b.md", "c.md"), "", ".md", 2)
        assertEquals(listOf("a.md", "b.md"), first.paths)
        assertEquals("b.md", first.next)
        val second = githubScanPage(listOf("z.txt", "a.md", "b.md", "c.md"), first.next!!, ".md", 2)
        assertEquals(listOf("c.md"), second.paths)
        assertNull(second.next)
    }

    @Test fun detectsUniqueMoveButNeverCollapsesIdenticalCopies() {
        val delta = githubTreeDelta(
            mapOf("old/letter.md" to "one", "a" to "copy", "b" to "copy", "edit" to "v1"),
            mapOf("new/letter.md" to "one", "c" to "copy", "d" to "copy", "edit" to "v2"),
        )
        val move = delta.single { it.kind == "rename_candidate" }
        assertEquals("old/letter.md", move.previousPath)
        assertEquals("new/letter.md", move.path)
        assertEquals(2, delta.count { it.kind == "added" })
        assertEquals(2, delta.count { it.kind == "removed" })
        assertEquals("v1", delta.single { it.kind == "modified" }.beforeBlob)
    }
}
