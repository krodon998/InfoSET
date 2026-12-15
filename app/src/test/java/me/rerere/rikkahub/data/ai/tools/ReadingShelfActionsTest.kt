package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ReadingShelfActionsTest {
    private fun parse(text: String) = Json.parseToJsonElement(text).jsonObject.readingSelection()

    @Test
    fun shelfActionsIncludeRestoreAndNoPermanentDelete() {
        assertTrue(readingActions.containsAll(listOf("list_groups", "list_removed", "add_to_group", "remove_from_group", "remove_from_shelf", "restore_to_shelf")))
        assertTrue(readingActions.none { it.contains("delete") || it.contains("purge") })
    }

    @Test
    fun legacyAndBatchSelectionsAreCompatible() {
        assertEquals(listOf("b"), parse("""{"item_id":"b"}"""))
        assertEquals(listOf("b", "a"), parse("""{"item_ids":["b","a","b"]}"""))
    }

    @Test
    fun rejectAmbiguousTargetsAndOwnerOverrides() {
        listOf(
            """{}""",
            """{"item_ids":[]}""",
            """{"item_ids":[null]}""",
            """{"item_ids":["b",2]}""",
            """{"item_ids":"b"}""",
            """{"item_id":"b","item_ids":["a"]}""",
            """{"item_id":" "}""",
            """{"item_id":"b","actor_id":"user:self"}""",
            """{"item_id":"b","owner_actor_id":"user:self"}""",
        ).forEach { assertTrue(it, runCatching { parse(it) }.isFailure) }
    }
}
