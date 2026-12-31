package me.rerere.rikkahub.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceMigrationCoreTest {
    @Test
    fun frontmatterProvidesStableIdentityWithoutReadingBodySemantics() {
        val bytes = """
            ---
            infosetId: home-book-001
            kind: reading_document
            ---
            正文可以是任意原始文本。
        """.trimIndent().toByteArray()

        val parsed = parseSourceFrontmatter(bytes)

        assertEquals("home-book-001", parsed?.infosetId)
        assertEquals("reading_document", parsed?.kind)
    }

    @Test
    fun malformedOrBodyOnlyTextDoesNotInventIdentity() {
        assertNull(parseSourceFrontmatter("plain body".toByteArray()))
        assertNull(parseSourceFrontmatter(byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0x00)))
    }

    @Test
    fun duplicateStableIdsRemainExplicitConflictCandidates() {
        val items = listOf(
            DiscoveredSourceIdentity("same", "a/one.md", "b1", "h1", "document", "markdown"),
            DiscoveredSourceIdentity("same", "b/two.md", "b2", "h2", "document", "markdown"),
            DiscoveredSourceIdentity("other", "c/three.md", "b3", "h3", "document", "markdown"),
        )

        val conflicts = duplicateInfoSetIds(items)

        assertEquals(setOf("same"), conflicts.keys)
        assertEquals(listOf("a/one.md", "b/two.md"), conflicts.getValue("same").map { it.path })
    }

    @Test
    fun previousPathsAreStableDistinctAliases() {
        val first = appendPreviousSourcePath("[]", "old/a.md")
        val second = appendPreviousSourcePath(first, "old/a.md")
        val third = appendPreviousSourcePath(second, "older/a.md")

        assertEquals(listOf("old/a.md", "older/a.md"), previousSourcePaths(third))
    }

    @Test
    fun sha256IsByteExactAndDeterministic() {
        val a = byteArrayOf(0, 1, 2, 3, 127, -1)
        val b = a.copyOf()
        val changed = a.copyOf().also { it[3] = 4 }

        assertEquals(sourceSha256(a), sourceSha256(b))
        assertTrue(sourceSha256(a) != sourceSha256(changed))
    }
}
