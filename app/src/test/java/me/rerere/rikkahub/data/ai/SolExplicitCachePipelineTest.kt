package me.rerere.rikkahub.data.ai

import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.PromptCacheDirective
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test

/**
 * C3 regression: auto-opt-in gate for official Responses + documented cacheLifetime models.
 *
 * Before the fix, all built-in context slots defaulted to FOLLOW_PROVIDER, making optedIn=false,
 * so mark() never stamped promptCacheDirective. That made responseExplicitCachePlan return null
 * and the wire carried no mode:"explicit" and no prompt_cache_breakpoint.
 *
 * The fix adds autoOptIn when officialResponses && supportsExplicitResponseCache(modelId) &&
 * supportsOfficialCacheLifetimeModelId(modelId). explicitCacheModelId is null when the caller
 * supplies custom input/model/instructions overrides, so ChatGPT OAuth, compatible gateways
 * and custom-body callers are excluded automatically.
 *
 * Wire serialization of INHERIT_REQUEST_TTL directives → explicit mode + 12h TTL + breakpoints
 * in the developer block is covered by ExplicitResponseCacheTest.
 */
class SolExplicitCachePipelineTest {

    private val officialProvider = ProviderSetting.OpenAI(
        useResponseApi = true,
        baseUrl = "https://api.openai.com/v1",
        responsesPath = "/responses",
    )

    private fun layer(kind: ContextLayerKind): ContextLayer {
        val item = ContextComposer.item(
            id = kind.name, layer = kind, contentKind = ContextContentKind.RULE,
            source = "context_slot", selectionReason = "fixture",
            provenance = ContextProvenance("context_slot", kind.name),
            messages = listOf(UIMessage.system("${kind.name} data body for cache testing")),
            mappedRole = ContextSlotRole.DEVELOPER,
            cachePolicy = ContextCachePolicy.FOLLOW_PROVIDER, // default: no explicit policy
        )
        return ContextLayer(kind, "context_slot", selectionReason = "fixture", items = listOf(item))
    }

    private fun textParts(projection: ProviderContextProjection): List<UIMessagePart.Text> =
        projection.messages.flatMap { it.parts }.filterIsInstance<UIMessagePart.Text>()

    /**
     * Root cause: with official Responses + gpt-5.6-sol + explicitCacheModelId set,
     * FOLLOW_PROVIDER slots must receive INHERIT_REQUEST_TTL, not remain null.
     * This is the gate that was broken (optedIn=false → no marks → plan=null → no explicit cache).
     */
    @Test fun solOfficialResponsesAutoOptInStampDirectivesOnFollowProviderSlots() {
        val compiled = ContextComposer.compile(
            listOf(
                layer(ContextLayerKind.CORE_IDENTITY),
                layer(ContextLayerKind.USER_PROFILE),
            ), 3000
        )
        val projection = ContextProviderAdapter.project(
            compiled = compiled,
            provider = officialProvider,
            explicitCacheModelId = "gpt-5.6-sol",
        )
        val parts = textParts(projection)
        assertTrue("gpt-5.6-sol auto-opt-in must stamp at least one INHERIT_REQUEST_TTL directive",
            parts.any { it.promptCacheDirective == PromptCacheDirective.INHERIT_REQUEST_TTL })
        assertTrue("auto-opt-in must not stamp null directives alongside non-null ones (all marked)",
            parts.none { it.promptCacheDirective == null })
    }

    /** explicitCacheModelId=null (custom-body caller) must NOT auto-opt-in. */
    @Test fun noExplicitCacheModelIdDoesNotAutoOptIn() {
        val compiled = ContextComposer.compile(listOf(layer(ContextLayerKind.CORE_IDENTITY)), 3000)
        val projection = ContextProviderAdapter.project(
            compiled = compiled,
            provider = officialProvider,
            explicitCacheModelId = null,
        )
        assertTrue("null explicitCacheModelId must not stamp any directive",
            textParts(projection).all { it.promptCacheDirective == null })
    }

    /**
     * Model that passes supportsExplicitResponseCache (major >= 6) but is NOT in the
     * supportsOfficialCacheLifetimeModelId whitelist must NOT auto-opt-in.
     * gpt-6.3-sol: passes explicit (major=6) but absent from the lifetime ID set.
     */
    @Test fun nonLifetimeWhitelistModelDoesNotAutoOptIn() {
        val compiled = ContextComposer.compile(listOf(layer(ContextLayerKind.CORE_IDENTITY)), 3000)
        val projection = ContextProviderAdapter.project(
            compiled = compiled,
            provider = officialProvider,
            explicitCacheModelId = "gpt-6.3-sol",  // passes supportsExplicitResponseCache but NOT supportsOfficialCacheLifetimeModelId
        )
        assertTrue("gpt-6.3-sol must not auto-opt-in (not in cacheLifetime whitelist)",
            textParts(projection).all { it.promptCacheDirective == null })
    }

    /** Compatible gateway (non-official baseUrl) must NOT auto-opt-in even for a supported model ID. */
    @Test fun compatibleGatewayDoesNotAutoOptIn() {
        val gateway = ProviderSetting.OpenAI(
            useResponseApi = true,
            baseUrl = "https://api.example-gateway.com/v1",
            responsesPath = "/responses",
        )
        val compiled = ContextComposer.compile(listOf(layer(ContextLayerKind.CORE_IDENTITY)), 3000)
        val projection = ContextProviderAdapter.project(
            compiled = compiled,
            provider = gateway,
            explicitCacheModelId = "gpt-5.6-sol",
        )
        assertTrue("compatible gateway must not auto-opt-in",
            textParts(projection).all { it.promptCacheDirective == null })
    }

    /** User-set NO_CACHE on a slot must remain NO_BREAKPOINT even when auto-opt-in is active. */
    @Test fun noCachePolicyRemainsNoBreakpointUnderAutoOptIn() {
        val noCacheItem = ContextComposer.item(
            id = ContextLayerKind.RUNTIME_STATE.name,
            layer = ContextLayerKind.RUNTIME_STATE, contentKind = ContextContentKind.RUNTIME,
            source = "context_slot", selectionReason = "fixture",
            provenance = ContextProvenance("context_slot", ContextLayerKind.RUNTIME_STATE.name),
            messages = listOf(UIMessage.system("live dynamic content")),
            mappedRole = ContextSlotRole.USER,
            cachePolicy = ContextCachePolicy.NO_CACHE,
        )
        val noCacheLayer = ContextLayer(
            ContextLayerKind.RUNTIME_STATE, "context_slot", selectionReason = "fixture",
            items = listOf(noCacheItem),
        )
        val compiled = ContextComposer.compile(
            listOf(layer(ContextLayerKind.CORE_IDENTITY), noCacheLayer), 3000
        )
        val projection = ContextProviderAdapter.project(
            compiled = compiled,
            provider = officialProvider,
            explicitCacheModelId = "gpt-5.6-sol",
        )
        val runtimeParts = projection.messages
            .filter { it.toText().contains("live dynamic content") }
            .flatMap { it.parts }
            .filterIsInstance<UIMessagePart.Text>()
        assertTrue("RUNTIME_STATE NO_CACHE must be NO_BREAKPOINT under auto-opt-in, not INHERIT",
            runtimeParts.all { it.promptCacheDirective == PromptCacheDirective.NO_BREAKPOINT })
    }
}
