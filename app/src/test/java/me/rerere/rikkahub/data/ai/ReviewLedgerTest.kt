package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.MemoryToolNames
import me.rerere.rikkahub.data.model.MemoryFile
import org.junit.Assert.*
import org.junit.Test

class ReviewLedgerTest {
    private fun call(
        input: String = """{"finish_batch":true}""",
        output: String = """{"path":"/topics/a.md","version":"new-version"}""",
        name: String = MemoryToolNames.WRITE,
    ) = UIMessagePart.Tool("call", name, input, listOf(UIMessagePart.Text(output)))

    @Test fun finishOnlyAfterExplicitFinalWriteAndSuccessfulReceipts() {
        assertTrue(listOf(call("{}"), call()).reviewWritesComplete())
        assertFalse(listOf(call("{}")).reviewWritesComplete())
        assertFalse(listOf(call("""{"finish_batch":"true"}""")).reviewWritesComplete())
        assertFalse(listOf(call(output = """{"error":"version conflict"}"""), call()).reviewWritesComplete())
        assertFalse(listOf(call(name = MemoryToolNames.READ), call()).reviewWritesComplete())
        assertFalse(listOf(call(name = MemoryToolNames.DELETE)).reviewWritesComplete())
        assertFalse(listOf(call().copy(output = emptyList())).reviewWritesComplete())
        assertFalse(emptyList<UIMessagePart.Tool>().reviewWritesComplete())
    }

    @Test fun finishFlagIsOptionalAndOnlyVisibleOnTheReviewWriteCopy() {
        val schema = InputSchema.Obj(JsonObject(emptyMap()), required = listOf("path"))
        val tool = Tool(MemoryToolNames.WRITE, "write", parameters = { schema }, execute = { emptyList() })
        val copy = tool.forReviewLedger()
        val updated = copy.parameters() as InputSchema.Obj
        assertSame(tool.execute, copy.execute)
        assertEquals(schema.required, updated.required)
        assertTrue("finish_batch" in updated.properties)
        assertFalse("finish_batch" in schema.properties)
        for (name in listOf(MemoryToolNames.READ, MemoryToolNames.LIST, MemoryToolNames.DELETE)) {
            val other = tool.copy(name = name)
            assertSame(other, other.forReviewLedger())
        }
    }

    @Test fun completeMatchingFileIsReadOnceAndNeverTruncatedOrMixedWithProjections() {
        val exact = MemoryFile("/topics/旅行.md", "第一行\n第二行 \"原文\"  \n", 1L)
        val huge = MemoryFile("/topics/旅行日程.md", "很长".repeat(5000), 1L)
        val files = listOf(huge, exact, MemoryFile(MEMORY_DECISION_PATH, "决策", 0L),
            MemoryFile("/galaxy-ledgers/旅行.md", "投影", 1L), MemoryFile("/topics/其他.md", "其他", 0L))
        val context = reviewFileContext(files, listOf("旅行", "memory"), 200)
        assertTrue(context.length <= 200)
        val row = Json.parseToJsonElement(context).jsonObject
        assertEquals(exact.path, row.getValue("path").jsonPrimitive.content)
        assertEquals(exact.version, row.getValue("version").jsonPrimitive.content)
        assertEquals(exact.content, row.getValue("content").jsonPrimitive.content)
        assertTrue(reviewFileContext(files, listOf("旅行"), context.length - 1).isEmpty())
    }
}
