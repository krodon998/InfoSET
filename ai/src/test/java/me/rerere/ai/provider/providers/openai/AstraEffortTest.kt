package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AstraEffortTest {
    @Test fun bothSerializersNormalizeTheFinalModelAndPreserveTheOtherFields() {
        val body = buildJsonObject {
            put("model", "GPT-6.3-Astra-2026")
            put("reasoning_effort", " NONE ")
            putJsonObject("reasoning") {
                put("effort", "none")
                put("summary", "auto")
            }
        }
        val actual = body.normalizeEffort("default-model")
        assertEquals(JsonPrimitive("low"), actual["reasoning_effort"])
        assertEquals(JsonPrimitive("low"), actual.getValue("reasoning").jsonObject["effort"])
        assertEquals(JsonPrimitive("auto"), actual.getValue("reasoning").jsonObject["summary"])
        assertSame(actual, actual.normalizeEffort("gpt-6.3-astra"))
    }

    @Test fun leaveSupportedOrUnrelatedValuesAlone() {
        val other = buildJsonObject { put("model", "other"); put("reasoning_effort", "none") }
        assertSame(other, other.normalizeEffort("gpt-6.3-astra"))
        val high = buildJsonObject { putJsonObject("reasoning") { put("effort", "high") } }
        assertSame(high, high.normalizeEffort("gpt-6.3-astra"))
        val automatic = buildJsonObject { put("stream", true) }
        assertSame(automatic, automatic.normalizeEffort("gpt-6.3-astra"))
    }
}
