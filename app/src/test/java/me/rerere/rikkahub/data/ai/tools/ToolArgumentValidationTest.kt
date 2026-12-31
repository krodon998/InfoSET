package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.*
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test

class ToolArgumentValidationTest {
    @Test
    fun directoryChecksArgumentsBeforeApprovalAndForwardsIdentity() = runBlocking {
        var calls = 0
        var approvals = 0
        var observed: JsonElement? = null
        val schema = InputSchema.Obj(buildJsonObject {
            put("kind", buildJsonObject { put("type", "string") })
            put("use_authorized_record", buildJsonObject { put("type", "boolean") })
        }, listOf("kind"))
        val tool = Tool(VAULT_APPEND, "fixture", parameters = { schema }, needsApproval = {
            approvals++
            true
        }) {
            calls++
            observed = it
            listOf(UIMessagePart.Text("ok"))
        }
        val directory = toolDirectoryTool(listOf(tool), Model(modelId = "fixture"))
        fun envelope(args: JsonElement) = buildJsonObject {
            put("action", "execute")
            put("tool_name", tool.name)
            put("arguments", args)
        }
        for (input in listOf("{}", "null", "[]", """{"kind":"unknown"}""", """{"kind":"journal","body":"secret"}""")) {
            val request = envelope(Json.parseToJsonElement(input))
            assertFalse(directory.needsApproval(request))
            val result = directory.execute(request).single() as UIMessagePart.Text
            assertEquals(VaultWriteError.INVALID_ARGUMENT.json(), result.text)
        }
        assertEquals(0, calls)
        assertEquals(0, approvals)
        val raw = Json.parseToJsonElement("""{"kind":"journal","requestId":"id-42","use_authorized_record":false}""")
        directory.execute(envelope(raw))
        assertSame(raw, observed)
        assertEquals(1, calls)
    }

    @Test
    fun nestedRequiredEnumTypeAndBoundAreChecked() {
        val schema = InputSchema.Obj(Json.parseToJsonElement(
            """{"items":{"type":"array","minItems":1,"items":{"type":"object","required":["x"],"properties":{"x":{"type":"integer","minimum":1},"mode":{"enum":["on","off"]}}}}}"""
        ).jsonObject, listOf("items"))
        fun invalid(json: String) = argumentError("fixture", schema, Json.parseToJsonElement(json).jsonObject)
        for (item in listOf("{}", """{"x":"2"}""", """{"x":0}""", """{"x":2,"mode":"maybe"}""")) {
            assertNotNull(invalid("""{"items":[$item]}"""))
        }
        assertNull(invalid("""{"items":[{"x":2,"mode":"on"}]}"""))
    }
}
