package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.dao.ReadingTrashEntry
import me.rerere.rikkahub.data.repository.sharedRemovedPage
import org.junit.Assert.*
import org.junit.Test

class ReadingShelfActionsTest {
    @Test fun failuresHaveMachineReadableCodesAndSafeReasons() {
        val invalid = readingFailure(IllegalArgumentException("请提供章节"))
        assertFalse(invalid.getValue("ok").jsonPrimitive.boolean)
        assertEquals("INVALID_ARGUMENT", invalid.getValue("error_code").jsonPrimitive.content)
        assertEquals("请提供章节", invalid.getValue("reason").jsonPrimitive.content)
        assertEquals("READING_CONFLICT", readingFailure(IllegalStateException("目录不一致"))["error_code"]?.jsonPrimitive?.content)
        assertFalse(readingFailure(Exception("internal details")).toString().contains("internal details"))
    }

    private fun parse(text: String) = Json.parseToJsonElement(text).jsonObject.readingSelection()

    @Test
    fun shelfActionsIncludeRestoreAndNoPermanentDelete() {
        assertTrue(readingActions.containsAll(listOf("list_groups", "list_removed", "add_to_group", "remove_from_group", "remove_from_shelf", "restore_to_shelf")))
        assertTrue(readingActions.containsAll(listOf("list_shared_removed", "restore_chapter", "restore_book")))
        assertEquals(setOf("delete_group", "delete_annotation"),
            readingActions.filter { it.contains("delete") || it.contains("purge") }.toSet())
    }

    @Test
    fun sharedPageHasStableRestoreKeysAndNoDocumentOrActorPayload() = runBlocking {
        val entries = listOf(
            ReadingTrashEntry("second", "第二章", "Aire", "novel:test", "书架章节衔接验收", 1, 2, true, true),
            ReadingTrashEntry("old", "单篇", null, null, null, null, 1, false, false),
        )
        suspend fun page(start: Int) = sharedRemovedPage(start, 1) { size, offset ->
            entries.drop(offset).take(size)
        }.toReadingReceipt()
        val first = page(0)
        assertEquals("shared", first.getValue("scope").jsonPrimitive.content)
        assertTrue(first.getValue("has_more").jsonPrimitive.boolean)
        val row = first.getValue("items").jsonArray.single().jsonObject
        assertEquals(Json.parseToJsonElement("""{
            "item_id":"second","title":"第二章","author":"Aire","series_id":"novel:test",
            "series_title":"书架章节衔接验收","order_index":1,"document_version":2,
            "favorite":true,"shared_trash":true,"authored_by_me":true
        }"""), row)
        val last = page(first.getValue("next_offset").jsonPrimitive.int)
        val single = last.getValue("items").jsonArray.single().jsonObject
        assertFalse("series_id" in single)
        assertFalse(single.getValue("authored_by_me").jsonPrimitive.boolean)
        assertFalse(last.getValue("has_more").jsonPrimitive.boolean)
        assertFalse("next_offset" in last)
        assertTrue(page(2).getValue("items").jsonArray.isEmpty())
    }

    @Test
    fun sharedPaginationRejectsOutOfBoundsBeforeQuery() = runBlocking {
        for ((start, limit) in listOf(-1 to 1, 0 to 0, 0 to 101, Int.MAX_VALUE to 30)) {
            val failure = runCatching { sharedRemovedPage(start, limit) { _, _ -> error("must not read") } }
            assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        }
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
