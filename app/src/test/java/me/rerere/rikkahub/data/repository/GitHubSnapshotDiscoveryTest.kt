package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class GitHubSnapshotDiscoveryTest {
    @Test fun migrationPreviewAndNativeImportUseLargerPagesWithoutGaps() {
        val paths = (0..1000).map { "file-" + it.toString().padStart(4, '0') }
        for (limit in listOf(300, 500)) {
            var after = ""
            val seen = mutableListOf<String>()
            do {
                val page = githubScanPage(paths.reversed(), after, "", limit)
                seen.addAll(page.paths)
                after = page.next.orEmpty()
            } while (after.isNotEmpty())
            assertEquals(paths, seen)
        }
        assertTrue(runCatching { githubScanPage(paths, "", "", 501) }.isFailure)
    }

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
