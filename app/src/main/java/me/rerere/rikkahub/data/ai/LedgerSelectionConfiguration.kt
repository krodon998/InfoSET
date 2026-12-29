package me.rerere.rikkahub.data.ai

import kotlin.uuid.Uuid
import kotlinx.serialization.json.*
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.*

/** Only the effective ledger/decision task configuration, never credential refreshes,
 * price updates, unrelated chat/task settings, or read counters. Stored as an opaque digest. */
internal fun Settings.ledgerSelectionConfiguration(owner: Uuid, final: Boolean): String {
    val op = ModelOperation.MEMORY_ORGANIZE
    val key = if (final) TaskModelKey.MEMORY_DECISION else TaskModelKey.GALAXY_LEDGER
    val route = routingForTaskProfile(owner, op, if (final) "总决策" else "星系账本", "memory-decision/selection")
    val profile = taskModelProfile(owner, key)
    fun address(p: ProviderSetting?) = when (p) {
        is ProviderSetting.OpenAI -> listOf("openai",p.baseUrl,p.useResponseApi.toString(),
            if (p.useResponseApi) p.responsesPath else p.chatCompletionsPath)
        is ProviderSetting.Google -> listOf("google",p.baseUrl,p.vertexAI.toString(),p.location,p.useInteractionsApi.toString())
        is ProviderSetting.Claude -> listOf("claude",p.baseUrl)
        is ProviderSetting.ChatGPT -> listOf("chatgpt")
        is ProviderSetting.Grok -> listOf("grok")
        null -> emptyList()
    }
    return memoryStamp(buildJsonObject {
        put("version",1); put("effort",route.modelRoutingPolicy.effort[op]?.toString().orEmpty())
        put("reasoning",memoryModelReasoningLevel.name)
        put("priority",Json.encodeToJsonElement(route.effectiveModelPool(op)?.priority.orEmpty()))
        put("inputs",Json.encodeToJsonElement(profile?.instructions.orEmpty().filter { it.enabled }))
        put("context",profile?.contextTokens); put("output",profile?.maxOutputTokens)
        put("tier",profile?.serviceTier?.name)
        put("candidates",buildJsonArray { for (candidate in route.enabledModelCandidates(op)) {
            val m = candidate.model
            val provider = route.providers.firstOrNull { it.id == candidate.ref.providerId }
            add(buildJsonObject {
                put("provider",candidate.ref.providerId.toString()); put("id",m.id.toString()); put("name",m.modelId)
                put("address",Json.encodeToJsonElement(address(m.providerOverwrite ?: provider)))
                put("context",m.contextLength); put("output",m.maxOutputTokens)
                put("efforts",Json.encodeToJsonElement(m.reasoningLevels)); put("abilities",Json.encodeToJsonElement(m.abilities))
                put("body",Json.encodeToJsonElement(m.customBodies)); put("tier",m.officialProcessingTier?.name)
            })
        } })
    }.toString())
}
