package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.toolDirectoryTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolResultProjectionTest {
    private val directory = "infoset_tool_directory"
    private val read = """{"action":"execute","tool_name":"infoset_tasks","arguments":{"action":"read","taskId":"42"}}"""
    private val reordered = """{ "tool_name":"infoset_tasks", "arguments":{"taskId":"42","action":"read"}, "action":"execute" }"""
    private val body = "同一条已读取的内容。".repeat(80)
    private fun call(id: String, args: String = read, text: String = body, name: String = directory) =
        UIMessagePart.Tool(id, name, args, listOf(UIMessagePart.Text(text)))
    private fun reply(vararg tools: UIMessagePart.Tool) = UIMessage.assistant("").copy(parts = tools.toList())
    private fun UIMessagePart.Tool.text() = (output.single() as UIMessagePart.Text).text
    private fun List<UIMessage>.results() = flatMap { it.getTools() }.map { it.text() }
    private fun List<UIMessage>.send() = map { it.projectToolResults() }.projectRepeatedResults()

    @Test fun aSelectedReadIsAlwaysReferencedDirectlyAndAnAppendedStepPreservesThePrefix() {
        val history = listOf(reply(call("a")), UIMessage.user("再看"), reply(call("b", reordered), call("c", reordered)))
        val sent = history.send()
        val ref = """{"identical_result_to_call":"a"}"""
        assertEquals(listOf(body, ref, ref), sent.results())
        assertEquals(sent, (history + reply(call("d"))).send().take(sent.size))
        assertEquals(listOf(body, """{"identical_result_to_call":"b"}"""), history.drop(1).send().results())
        assertEquals(listOf(body, body, body), history.results())
        assertEquals(listOf(reordered, reordered), sent.last().getTools().map { it.input })
        assertEquals(listOf("b", "c"), sent.last().getTools().map { it.toolCallId })
    }

    @Test fun exactConversationPageReferencesOnlySurvivingFullBody() {
        val page = """{"title":"fixture","total":2,"messages":[{"text":"${"x".repeat(70_000)}"}]}"""
        val read = """{"action":"execute","tool_name":"conversation_read","schema_version":"v1","arguments":{"conversation_id":"fixture","offset":0,"limit":2}}"""
        val original = reply(call("a", read, page), call("b", read, page))
        assertEquals(listOf(page, """{"identical_result_to_call":"a"}"""), listOf(original).send().results())
        assertEquals(listOf(page), listOf(reply(call("b", read, page))).send().results())
        for (changed in listOf(read.replace("v1", "v2"), read.replace("offset\":0", "offset\":1"))) {
            assertEquals(listOf(page, page), listOf(reply(call("a", read, page), call("b", changed, page))).send().results())
        }
        val denied = call("b", read, page).copy(approvalState = ToolApprovalState.Approved)
        assertEquals(listOf(page, page), listOf(reply(call("a", read, page), denied)).send().results())
        val failure = """{"status":"error","message":"${"x".repeat(70_000)}"}"""
        assertEquals(listOf(failure, failure), listOf(reply(call("a", read, failure), call("b", read, failure))).send().results())
    }

    @Test fun historyBudgetCountsOnlyReferencesWithinAnIndivisibleTurn() {
        val recent = listOf(UIMessage.user("一"), reply(call("a")))
        val current = listOf(UIMessage.user("二"), reply(call("b"), call("c", reordered)))
        val layers = ContextComposer.historyLayers(recent + current, 1)
        val item = layers.currentUserMessage.items.single()
        assertEquals(current, item.messages)
        assertEquals(ContextComposer.estimateTokens(current.send()), item.estimatedTokens)
        assertTrue(item.estimatedTokens < ContextComposer.estimateTokens(current))
        assertEquals(ContextComposer.estimateTokens(recent), layers.recentRaw.items.single().estimatedTokens)
    }

    @Test fun writesVersionsChangedInputsAndFreshResultsStayFull() {
        val variants = listOf(
            call("a"), call("b", read.replace("42", "43")), call("c", text = body + "!"),
            call("d", read.replaceFirst("{", """{"schema_version":"v2",""")),
            call("e", read.replace("read", "edit")), call("f", read.replace("read", "edit")),
            call("g", read.replace("infoset_tasks", "mcp__tasks")), call("h", read.replace("infoset_tasks", "mcp__tasks")),
        )
        val history = listOf(reply(*variants.toTypedArray()))
        assertEquals(history, history.send())
    }

    @Test fun longGalaxyAndProvenanceReadsKeepOneFullSourceWhileEditsAndConflictsStayComplete() {
        for ((tool, action) in listOf("memory_galaxy_manage" to "list", "memory_atom_provenance" to "read",
            "infoset_reading" to "search")) {
            val input = """{"action":"$action"}"""
            val reads = listOf(reply(call("a", input, body, tool)), reply(call("b", input, body, tool)))
            assertEquals(body, reads.send().results().first())
            assertEquals("""{"identical_result_to_call":"a"}""", reads.send().results().last())
            assertEquals(body, reads.takeLast(1).send().results().single())
            val edit = """{"action":"update"}"""
            val writes = listOf(reply(call("a", edit, body, tool), call("b", edit, body, tool)))
            assertEquals(writes, writes.send())
        }
    }

    @Test fun failedReadsAndOperationReceiptsStayVisible() {
        for (result in listOf(
            """{"status":"error","detail":"$body"}""", """{"receipt":"42","result":"$body"}""",
            """{"ok":false,"detail":"$body"}""", """{"operationId":"42","text":"$body"}""",
            """{"status":"locked_by_user","detail":"$body"}""", """{"receiptId":"1","detail":"$body"}""",
            """{"status":"stale","detail":"$body"}""", "Error: $body",
        )) {
            val history = listOf(reply(call("a", text = result), call("b", text = result)))
            assertEquals(history, history.send())
        }
    }

    @Test fun protectedApprovalsMetadataAndAmbiguousCallsCannotAnchor() {
        val meta = buildJsonObject { put("source", "fixture") }
        for (tool in listOf(
            call("a", read.replace("infoset_tasks", "infoset_vault_read")),
            call("a", name = "mcp__fixture"), call("a", name = "infoset_vault_read"),
            call("a").copy(metadata = meta),
            call("a").copy(output = listOf(UIMessagePart.Text(body, meta))),
            call("a").copy(output = listOf(UIMessagePart.Text(body), UIMessagePart.Text("attachment"))),
            call("a").copy(approvalState = ToolApprovalState.Approved),
            call("a").copy(approvalState = ToolApprovalState.Denied()),
            call(""), call("x".repeat(129)),
        )) {
            val history = listOf(reply(tool, tool.copy(toolCallId = "b")))
            assertEquals(history, history.send())
        }
        val ambiguous = listOf(reply(call("a"), call("a")), reply(call("b")))
        assertEquals(ambiguous, ambiguous.send())
    }

    @Test fun unrestrictedRevisionPinnedFileIsProjectedEvenForASingleCallWithoutMutatingHistory() {
        val args = """{"action":"read","bindingId":"fixture","path":"long.md"}"""
        val body = (1..1000).joinToString("\n") { "Line $it: " + "中".repeat(100) }
        val original = buildJsonObject {
            put("repository", "test/docs")
            put("branch", "main")
            put("revision", "a".repeat(40))
            put("blob", "b".repeat(40))
            put("text", body)
        }.toString()
        val history = listOf(reply(call("a", args, original, "github_project_files")))
        val single = history.send()
        val preview = Json.parseToJsonElement(single.results().single()).jsonObject
        assertEquals(JsonPrimitive(true), preview["model_projection_only"])
        assertEquals(JsonPrimitive(1), preview["startLine"])
        assertEquals(JsonPrimitive(1000), preview["totalLines"])
        val end = (preview.getValue("endLine") as JsonPrimitive).content.toInt()
        assertEquals(JsonPrimitive(end + 1), preview["nextStartLine"])
        assertEquals(JsonPrimitive(body.lines().take(end).joinToString("\n")), preview["text"])
        assertEquals(JsonPrimitive("a".repeat(40)), preview["revision"])
        assertEquals(JsonPrimitive("b".repeat(40)), preview["blob"])
        assertEquals(args, single.single().getTools().single().input)
        assertEquals("a", single.single().getTools().single().toolCallId)
        assertEquals(original, history.results().single())
        assertTrue(ContextComposer.estimateTextTokens(single.results().single()) <
            ContextComposer.estimateTextTokens(original) / 10)
        val summary = summaryRequest(history, "compress").last().toText()
        assertTrue("model_projection_only" in summary)
        assertFalse(body.lines().last() in summary)
        println("Unique full file fixture: raw=${ContextComposer.estimateTextTokens(original)} " +
            "projected=${ContextComposer.estimateTextTokens(single.results().single())}")

        val repeated = history + reply(call("b", args, original, "github_project_files"))
        assertEquals(single, repeated.send().take(1))
        assertEquals("""{"identical_result_preview_to_call":"a"}""", repeated.send().results().last())
        assertEquals(single.results(), repeated.takeLast(1).send().results())
    }

    @Test fun explicitRangeReceiptAndNonFileResultsRemainComplete() {
        val args = """{"action":"read","bindingId":"fixture","path":"long.md"}"""
        val result = buildJsonObject {
            put("repository", "test/docs")
            put("branch", "main")
            put("revision", "a".repeat(40))
            put("blob", "b".repeat(40))
            put("text", "abcdefghij\n".repeat(10000))
        }
        for (tool in listOf(
            call("a", args.replaceFirst("{", """{"startLine":1,"endLine":10000,"""), result.toString(), "github_project_files"),
            call("a", args, JsonObject(result + ("receipt" to JsonPrimitive("42"))).toString(), "github_project_files"),
            call("a", args, result.toString(), "mcp__fixture"),
            call("a", args, result.toString(), "github_project_files").copy(approvalState = ToolApprovalState.Approved),
        )) {
            val history = listOf(reply(tool))
            assertEquals(history, history.send())
        }
    }

    private fun fixture(name: String = "infoset_tasks", onRead: () -> Unit = {}): Tool {
        val target = Tool(name, "按编号读取任务，返回当前内容。".repeat(32), parameters = {
            InputSchema.Obj(buildJsonObject {
                put("action", buildJsonObject { put("type", "string") })
                put("taskId", buildJsonObject { put("type", "string") })
            }, listOf("action", "taskId"))
        }, execute = { onRead(); listOf(UIMessagePart.Text(body)) })
        return toolDirectoryTool(listOf(target), Model(modelId = "fixture"))
    }

    private suspend fun Tool.runCall(id: String, args: String) =
        UIMessagePart.Tool(id, name, args, execute(Json.parseToJsonElement(args)))

    private val search = """{"action":"search","query":"infoset_tasks"}"""
    private val describe = """{"action":"describe","tool_name":"infoset_tasks"}"""

    @Test fun searchAndDescribeShareOnlyAnIdenticalCompleteContract() = runBlocking {
        val dir = fixture()
        val a = dir.runCall("a", search)
        val b = dir.runCall("b", describe)
        val c = dir.runCall("c", search)
        val original = Json.parseToJsonElement(b.text()).jsonObject
        val all = listOf(reply(a, b), reply(c))
        val outputs = all.send().results().map { Json.parseToJsonElement(it).jsonObject }
        assertEquals(original, outputs[0].getValue("matches").jsonArray.first())
        assertEquals(JsonPrimitive("a"), outputs[1]["schema_from_call"])
        assertEquals(original["schema_version"], outputs[1]["schema_version"])
        assertEquals(outputs[1], outputs[2].getValue("matches").jsonArray.first())
        assertEquals(JsonPrimitive("execute"), outputs[2]["next_step"])
        assertEquals(all.last(), all.takeLast(1).send().single())
        assertTrue("parameters" in original)
        val altered = JsonObject(original + ("description" to JsonPrimitive(body)))
        val changed = listOf(reply(b, call("d", describe, altered.toString())))
        assertEquals(changed, changed.send())
    }

    @Test fun privateAndRemoteDescriptorsRemainComplete() = runBlocking {
        for (name in listOf("infoset_vault_read", "mcp__fixture", "archive_ciphertext")) {
            val args = describe.replace("infoset_tasks", name)
            val item = fixture(name).runCall("a", args)
            val history = listOf(reply(item, item.copy(toolCallId = "b")))
            assertEquals(history, history.send())
        }
    }

    @Test fun realDirectoryFixtureCountsProjectedResultTextsOnly() = runBlocking {
        var reads = 0
        val dir = fixture { reads++ }
        val calls = listOf(search, describe, read, reordered, search, describe, read)
            .mapIndexed { i, input -> reply(dir.runCall("call-$i", input)) }
        val sent = calls.send().results()
        assertEquals(3, reads)
        assertEquals(body, sent[2])
        assertEquals(calls.map { it.getTools().single().input }, calls.send().map { it.getTools().single().input })
        val bytes = sent.sumOf { it.toByteArray().size }
        val estimated = sent.sumOf { ContextComposer.estimateTextTokens(it) }
        println("Projected directory fixture: calls=${calls.size}, reads=$reads, bytes=$bytes, estimated=$estimated")
        assertFalse(sent[1].contains("parameters"))
        assertTrue(estimated * 2 < calls.results().sumOf { ContextComposer.estimateTextTokens(it) })
    }
}
