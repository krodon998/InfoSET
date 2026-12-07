package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.db.entity.MailboxSourceDescriptor
import org.junit.Assert.*
import org.junit.Test

class MailboxSourceIdentityTest {
    private val old = MailboxSourceDescriptor(
        sourceType = "github", sourceRef = "binding", sourcePath = "old/a.md",
        externalId = "original-id", contentHash = "hash", sourceVersion = "before", importedAt = 10,
        metadata = buildJsonObject { put("repository", "example/repo"); put("branch", "main"); put("blob", "blob") },
    )

    private suspend fun resolve(path: String, tree: Map<String, String>, previous: Map<String, String>) =
        resolveGithubDraftExternalId(listOf(old), "example/repo", "binding", "main", "main",
            path, path, "blob", "after", { tree }, { previous })

    @Test fun moveKeepsIdWhileIdenticalCopyGetsSeparateIdentity() = runBlocking {
        assertEquals("original-id", resolve("new/a.md", mapOf("new/a.md" to "blob"), mapOf("old/a.md" to "blob")))
        assertNotEquals("original-id", resolve("new/a.md",
            mapOf("old/a.md" to "blob", "new/a.md" to "blob"), mapOf("old/a.md" to "blob")))
        assertEquals("original-id", resolve("old/a.md", mapOf("old/a.md" to "new-blob"), emptyMap()))
    }

    @Test fun ambiguousMovesAreRejectedInsteadOfMergingCopies() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { resolve("new/a.md", mapOf("new/a.md" to "blob", "new/b.md" to "blob"), mapOf("old/a.md" to "blob")) }
        }
    }

    @Test fun provenanceRetainsFirstImportAndPreviousLocation() {
        val moved = mergeMailboxSourceProvenance(old, old.copy(sourcePath = "new/a.md", sourceVersion = "after", importedAt = 20), 30)
        assertEquals(10L, moved.importedAt)
        assertEquals("new/a.md", moved.sourcePath)
        assertTrue(moved.metadata.toString().contains("old/a.md"))
        assertEquals(moved, mergeMailboxSourceProvenance(moved, moved.copy(importedAt = 40), 50))
    }
}
