package me.rerere.rikkahub.data.runtime

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.openai.OfficialOpenAITier
import me.rerere.ai.provider.providers.openai.DiscountedProcessingException
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.TaskContextInstruction
import me.rerere.rikkahub.data.datastore.TaskInstructionRole
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.TaskModelProfile
import org.junit.Assert.*
import org.junit.Test

class TaskProfileDispatchTest {
    @Test fun taskInstructionsPreserveMandatoryEvidenceAndRoles() {
        val mandatory = listOf(UIMessage.system("required protocol"), UIMessage.user("exact original"))
        val profile = TaskModelProfile(instructions = listOf(
            TaskContextInstruction("system", "configured system"),
            TaskContextInstruction("user", "task context", TaskInstructionRole.USER),
            TaskContextInstruction("off", "must not leak", enabled = false)))
        val projected = profile.projectInstructions(TaskModelKey.GALAXY_REVIEW, mandatory, Model(modelId = "fixture"))
        assertEquals(listOf(MessageRole.SYSTEM, MessageRole.USER), projected.map { it.role })
        assertTrue(projected[0].toText().contains("required protocol"))
        assertTrue(projected[0].toText().contains("configured system"))
        assertTrue(projected[1].toText().contains("exact original"))
        assertTrue(projected[1].toText().contains("task context"))
        assertFalse(projected.any { it.toText().contains("must not leak") })
        TaskContextPolicy.ORGANIZATION.validate(projected)
        assertThrows(TaskProfileBoundaryException::class.java) {
            profile.copy(contextTokens = 1).checkContextBudget(projected, TextGenerationParams(Model()))
        }
        assertEquals("exact original", mandatory[1].toText())
    }

    @Test fun oauthResponseOmittingOutputCapIsRefusedInsteadOfReportingFakeLimit() {
        // CODEX_CAPABILITIES has supportsSamplingParams=false, asserted at actual
        // body serialization by ChatGPTProviderTest.streams without storage and drops unsupported parameters.
        val provider = ProviderSetting.ChatGPT()
        assertEquals(OutputCapTransport.OMITTED, provider.outputCapTransport())
        val params = TextGenerationParams(Model(modelId = "gpt-5.6-sol"), maxTokens = 100)
        assertThrows(TaskProfileBoundaryException::class.java) {
            TaskModelProfile(maxOutputTokens = 100).applyRequestLimits(params, provider)
        }
        assertThrows(TaskProfileBoundaryException::class.java) {
            params.enforceOutputTokenCap(provider, 100, requireVerifiedTransport = true)
        }
        val relay = ProviderSetting.OpenAI(baseUrl = "https://relay.example/v1")
        assertEquals(OutputCapTransport.UNVERIFIED_GATEWAY, relay.outputCapTransport())
        assertThrows(TaskProfileBoundaryException::class.java) {
            params.enforceOutputTokenCap(relay, 100, requireVerifiedTransport = true)
        }
        assertEquals(100, params.enforceOutputTokenCap(relay, 100).maxTokens)
    }

    @Test fun memoryHardBoundCannotBeExpandedByNestedGeminiConfig() {
        val google = ProviderSetting.Google(baseUrl = "https://generativelanguage.googleapis.com/v1beta")
        val params = TextGenerationParams(Model(modelId = "gemini"), maxTokens = 7000, customBody = listOf(
            CustomBody("generationConfig", buildJsonObject { put("maxOutputTokens", 100_000); put("temperature", 0.2) })))
        val bounded = params.enforceOutputTokenCap(google, 500, requireVerifiedTransport = true)
        assertEquals(500, bounded.maxTokens)
        val config = bounded.customBody.single().value as kotlinx.serialization.json.JsonObject
        assertFalse("maxOutputTokens" in config)
        assertTrue("temperature" in config)
        assertThrows(TaskProfileBoundaryException::class.java) {
            params.copy(customBody = listOf(CustomBody("generationConfig", JsonPrimitive("bad"))))
                .enforceOutputTokenCap(google, 500, requireVerifiedTransport = true)
        }
    }

    @Test fun enforcedOutputDoesNotGetOverwrittenByCustomBodiesAndOnlyOfficialTierIsSent() {
        val model = Model(modelId = "gpt-5.6-sol", maxOutputTokens = 900)
        val params = TextGenerationParams(model, maxTokens = 1000, customBody = listOf(
            CustomBody("max_tokens", JsonPrimitive(99_000)),
            CustomBody("generationConfig", buildJsonObject { put("maxOutputTokens", 99_000); put("temperature", 0.2) })))
        val profile = TaskModelProfile(maxOutputTokens = 800, serviceTier = OfficialOpenAITier.FLEX)
        val official = ProviderSetting.OpenAI(baseUrl = "https://api.openai.com/v1")
        val actual = profile.applyRequestLimits(params, official)
        assertEquals(800, actual.maxTokens)
        assertEquals(OfficialOpenAITier.FLEX, actual.model.officialProcessingTier)
        assertFalse(actual.customBody.any { it.key == "max_tokens" })
        val nested = actual.customBody.single().value as kotlinx.serialization.json.JsonObject
        assertFalse("maxOutputTokens" in nested)
        assertTrue("temperature" in nested)
        assertThrows(DiscountedProcessingException::class.java) {
            profile.applyRequestLimits(params, official.copy(baseUrl = "https://gateway.example/v1"))
        }
        assertThrows(TaskProfileBoundaryException::class.java) {
            profile.applyRequestLimits(params.copy(customBody = listOf(CustomBody("model", JsonPrimitive("other")))), official)
        }
    }
}
