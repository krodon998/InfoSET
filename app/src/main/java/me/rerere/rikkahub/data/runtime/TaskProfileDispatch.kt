package me.rerere.rikkahub.data.runtime

import me.rerere.ai.core.MessageRole
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.openai.DiscountedProcessingException
import me.rerere.ai.provider.providers.openai.requireOfficialProcessingProvider
import me.rerere.ai.provider.providers.openai.supportsOfficialFlex
import me.rerere.ai.provider.providers.openai.OfficialOpenAITier
import me.rerere.ai.provider.providers.openai.withOfficialTier
import me.rerere.ai.registry.ModelRegistry
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.ContextComposer
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.TaskInstructionRole
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.TaskModelProfile
import me.rerere.rikkahub.data.datastore.secretaryRows
import me.rerere.rikkahub.data.datastore.allowedInstructionRoles
import java.io.IOException

/** Refuse dispatch on a task configuration boundary. Never retry another paid candidate instead. */
internal class TaskProfileBoundaryException(message: String) : IOException(message)

internal fun TaskModelProfile.checkCandidate(ref: ModelCandidateRef) {
    if (pool != null && ref !in pool.allowedCandidates)
        throw TaskProfileBoundaryException("此任务所选模型权限已改变；未发送请求，请重新开始。")
}

/** Compile only literal user-authored task instructions over the already authorized task input.
 * Existing mandatory task instructions and evidence remain unchanged. No source retrieval occurs here. */
internal fun TaskModelProfile.projectInstructions(key: TaskModelKey, messages: List<UIMessage>,
                                                  model: Model): List<UIMessage> {
    val rows = if (key == TaskModelKey.SECRETARY) secretaryRows() else instructions.orEmpty()
    val active = rows.filter { it.enabled && (it.modelIds.isEmpty() || model.modelId in it.modelIds) }
    if (active.isEmpty()) return messages
    if (key == TaskModelKey.TRANSLATION && ModelRegistry.QWEN_MT.match(model.modelId)) {
        throw TaskProfileBoundaryException("该专用翻译协议只接受原文；请关闭自定义上下文或选择通用翻译模型。")
    }
    if (active.any { it.role !in key.allowedInstructionRoles() }) {
        throw TaskProfileBoundaryException("当前任务不支持这类上下文角色；未发送请求。")
    }
    active.forEach {
        val cap = it.tokenBudget
        if (cap != null && ContextComposer.estimateTextTokens(it.text) > cap)
            throw TaskProfileBoundaryException("任务提示词超过自己的预算；未截断或发送。")
    }
    val result = messages.toMutableList()
    for (role in TaskInstructionRole.entries) {
        val selected = active.filter { it.role == role }
        if (selected.isEmpty()) continue
        // Preserve task-required protocol and source roles; merge into an existing message.
        // Never attach a new synthetic user turn or an inherited chat context block.
        val target = if (role == TaskInstructionRole.SYSTEM) result.indexOfFirst { it.role == MessageRole.SYSTEM }
            else result.indexOfLast { it.role == MessageRole.USER }
        if (target == -1) throw TaskProfileBoundaryException("任务缺少对应的上下文位置；未发送请求。")
        val original = result[target]
        val text = selected.joinToString("\n\n") { it.text }
        val addition = UIMessagePart.Text(text = "\n\n【用户配置的本任务附加说明】\n$text")
        result[target] = original.copy(parts = original.parts + addition)
    }
    return result
}

internal fun TaskModelProfile.applyRequestLimits(params: TextGenerationParams,
                                                 provider: ProviderSetting): TextGenerationParams {
    val model = serviceTier?.let { params.model.withOfficialTier(it) } ?: params.model
    model.requireOfficialProcessingProvider(provider)
    if (serviceTier == OfficialOpenAITier.FLEX && !model.supportsOfficialFlex())
        throw DiscountedProcessingException("该任务所选模型不在已确认 Flex 名单；未发送请求。")
    val output = maxOutputTokens?.let { cap ->
        listOfNotNull(cap, params.maxTokens, model.maxOutputTokens).minOrNull()
    } ?: params.maxTokens
    val outputKeys = setOf("max_tokens", "max_completion_tokens", "max_output_tokens",
        "maxoutputtokens", "max_tokens_to_sample")
    val effortKeys = setOf("thinking", "reasoning", "reasoning_effort", "enable_thinking",
        "thinking_budget", "thinking_mode", "thinkingconfig", "thinking_config")
    fun blocked(key: String) = (maxOutputTokens != null && key.lowercase() in outputKeys) ||
        (effort != null && key.lowercase() in effortKeys)
    // Recursively remove only conflicting controls from provider-specific nested objects.
    fun prune(value: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement =
        if (value is JsonObject) JsonObject(value.filterKeys { !blocked(it.trim()) }.mapValues { prune(it.value) }) else value
    val body = params.customBody.mapNotNull { custom ->
        if (custom.key.equals("model", true)) {
            val id = custom.value as? JsonPrimitive
            if (id == null || !id.isString || id.content != model.modelId)
                throw TaskProfileBoundaryException("自定义请求不能换掉此任务已选模型；未发送请求。")
        }
        if (blocked(custom.key.trim())) null
        else {
            if ((maxOutputTokens != null || effort != null) &&
                custom.key.trim().lowercase() in setOf("generationconfig", "generation_config") &&
                custom.value !is JsonObject)
                throw TaskProfileBoundaryException("自定义生成参数覆盖任务预算；未发送请求。")
            custom.copy(value = prune(custom.value))
        }
    }
    // Draft custom bodies may not re-expand or replace the actual task cap.
    val configured = params.copy(model = model, maxTokens = output, customBody = body)
    return if (maxOutputTokens != null) configured.enforceOutputTokenCap(provider, maxOutputTokens) else configured
}

internal fun TaskModelProfile.checkContextBudget(messages: List<UIMessage>, params: TextGenerationParams) {
    val cap = contextTokens ?: return
    val estimate = ContextComposer.estimateTokens(messages)
    if (estimate > cap)
        throw TaskProfileBoundaryException("此任务输入约 ${estimate} tokens，超过 ${cap} 的配置预算；原文未截断、未发送。")
    val modelContext = params.model.contextLength
    if (modelContext > 0 && estimate.toLong() + (params.maxTokens ?: 0).toLong() > modelContext.toLong())
        throw TaskProfileBoundaryException("此任务输入与输出预算超过模型上下文；未发送请求。")
}
