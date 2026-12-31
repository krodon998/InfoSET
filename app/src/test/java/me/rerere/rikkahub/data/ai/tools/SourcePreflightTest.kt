package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.repository.SourceInspection
import me.rerere.rikkahub.data.repository.SourceTreeEntry
import me.rerere.rikkahub.data.repository.SourceTreePage
import org.junit.Assert.*
import org.junit.Test

class SourcePreflightTest {
    private val file =
        SourceInspection(
            "b",
            "org/project",
            "rev",
            "notes/one.md",
            "blob",
            "hash",
            8L,
            "markdown",
            null,
            "NO_MODEL".toByteArray(),
        )
    private val hit = SourceTreeEntry(file.path, file.blobSha)

    @Test
    fun uniqueResultBindsBothDigestsAndDoesNotExposeBytes() = runBlocking {
        val plan =
            documentPreflight(
                "b",
                "one",
                { query ->
                    assertEquals("one", query)
                    SourceTreePage("rev", listOf(hit))
                },
            ) { path, rev, blob ->
                assertEquals(listOf(file.path, "rev", "blob"), listOf(path, rev, blob))
                file
            }
        val args = plan.getValue("arguments").jsonObject
        assertEquals(JsonPrimitive("hash"), args["expected_sha256"])
        assertEquals(JsonPrimitive("blob"), args["expected_blob"])
        assertEquals(JsonPrimitive("import_document"), args["action"])
        assertFalse(plan.toString().contains("NO_MODEL"))
    }

    @Test
    fun ambiguousTruncatedOrMissingCandidatesNeverReadAnyDocument() = runBlocking {
        for (page in
            listOf(
                SourceTreePage("rev", listOf(hit), "next"),
                SourceTreePage("rev", emptyList()),
                SourceTreePage("rev", listOf(hit, hit.copy(path = "two"))),
            )) {
            val plan =
                documentPreflight("b", "one", { page }) { _, _, _ ->
                    error("Read without unique match")
                }
            assertNull(plan["arguments"])
        }
    }

    @Test
    fun changedIdentityCannotBeUsedAsPreflight() = runBlocking {
        for (wrong in
            listOf(
                file.copy(path = "other"),
                file.copy(bindingId = "other"),
                file.copy(blobSha = "other"),
                file.copy(revision = "other"),
            )) {
            val result = runCatching {
                documentPreflight("b", "one", { SourceTreePage("rev", listOf(hit)) }) { _, _, _ ->
                    wrong
                }
            }
            assertTrue(result.isFailure)
        }
    }

    @Test fun monthlyManifestAlwaysPlansTheSealedBatchInsteadOfDocumentImport() = runBlocking {
        val entry = hit.copy(path = "new/manifest.json")
        val bytes = """{"kind":"MONTHLY_LIFE_LETTER","entries":[],"secret":"NEVER_PRINT"}""".toByteArray()
        val plan = documentPreflight("b","manifest",{ SourceTreePage("rev", listOf(entry)) }) { _, _, _ ->
            file.copy(path = entry.path, bytes = bytes)
        }
        assertEquals(JsonPrimitive("historical_import_github"), plan["tool_name"])
        assertEquals(JsonPrimitive("scan"), plan.getValue("arguments").jsonObject["action"])
        assertFalse(plan.toString().contains("NEVER_PRINT"))
        assertFalse(plan.toString().contains("import_document"))
    }
}
