package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.RecallPolicy
import me.rerere.rikkahub.data.model.RecallPreferences
import me.rerere.rikkahub.data.repository.DaddyCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecallSettingsToolTest {
    private val other = Assistant()
    private val initial = RecallPreferences(includeAtoms = false, includeArchive = false, tokenBudget = 560)
    private val target = Assistant(recallPolicy = RecallPolicy(initial))
    private var settings = Settings(assistants = listOf(other, target))
    private val policy get() = settings.assistants.last().recallPolicy
    private val capabilities = mutableListOf<DaddyCapability>()
    private val tool = buildRecallSettingsTool(target.id, { settings }, { settings = it(settings) }) {
        capabilities.add(it)
    }

    private suspend fun call(action: String, args: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        val output = tool.execute(buildJsonObject {
            put("action", action)
            put("revision", policy.revision)
            args()
        })
        return Json.parseToJsonElement((output.single() as UIMessagePart.Text).text).jsonObject
    }

    @Test fun toggleExportsImportsAndUndoesForOnlyTheSelectedAssistant() = runBlocking {
        val props = (tool.parameters() as InputSchema.Obj).properties
        assertEquals("boolean", props.getValue("includeGalaxyLedgers").jsonObject.getValue("type").jsonPrimitive.content)
        val read = call("read").getValue("policy").jsonObject.getValue("current").jsonObject
        assertTrue(read.getValue("includeGalaxyLedgers").jsonPrimitive.boolean)
        assertEquals(listOf(DaddyCapability.TOOL_EXECUTE, DaddyCapability.MEMORY_READ), capabilities)
        capabilities.clear()
        call("update") { put("includeGalaxyLedgers", false) }
        assertTrue(capabilities.containsAll(listOf(DaddyCapability.CONTEXT_TUNE, DaddyCapability.SETTINGS_WRITE)))
        assertEquals(initial.copy(includeGalaxyLedgers = false), policy.current)
        val document = call("export").getValue("document").jsonObject
        assertFalse(document.getValue("includeGalaxyLedgers").jsonPrimitive.boolean)
        call("undo")
        assertEquals(initial, policy.current)
        call("import") { put("document", document) }
        call("update") { put("topK", 3) }
        assertEquals(initial.copy(includeGalaxyLedgers = false, topK = 3), policy.current)
        call("import") { put("document", JsonObject(document - "includeGalaxyLedgers")) }
        assertEquals(initial, policy.current)
        assertEquals(other, settings.assistants.first())
    }

    @Test fun invalidValueAndStaleRevisionDoNotWritePreferences() = runBlocking {
        assertTrue(runCatching { call("update") { put("includeGalaxyLedgers", 1) } }.isFailure)
        assertTrue(runCatching {
            call("update") { put("includeGalaxyLedgers", false); put("revision", "stale") }
        }.exceptionOrNull() is IllegalStateException)
        assertEquals(target.recallPolicy, policy)
    }
}
