package me.rerere.rikkahub.data.runtime

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.ModelOperation

/** Chat continuations stay CHAT. Standalone agents receive only their own contract,
 * evidence, scoped tools and their own assistant/tool loop. No text-based role inference. */
internal enum class TaskContextPolicy(val agent: Boolean = false) {
    CHAT, TRANSCRIPT, SHORT_SOURCE, IMAGE, TRANSLATION, FACTS, VECTOR,
    EXTRACTION(true), ORGANIZATION(true), TOOL(true);

    fun validate(messages: List<UIMessage>) {
        if (this == CHAT) return
        require(this != VECTOR && messages.isNotEmpty())
        require(messages.none { it.developerInstruction || it.contextBlocks.isNotEmpty() ||
            (it.isSynthetic && this != TRANSCRIPT) }) { "后台任务收到聊天上下文" }
        val system = messages.first().role == MessageRole.SYSTEM
        val data = messages.drop(if (system) 1 else 0)
        require(data.firstOrNull()?.role == MessageRole.USER)
        require(data.drop(1).all { agent && it.role == MessageRole.ASSISTANT })
        if (this in setOf(TRANSCRIPT, IMAGE, FACTS)) require(system)
        if (this == TRANSCRIPT) require(messages.all { it.isSynthetic })
        if (this == SHORT_SOURCE || this == TRANSLATION) require(!system)
        if (!agent) require(messages.all { message ->
            message.parts.all { it is UIMessagePart.Text ||
                (this == IMAGE && message.role == MessageRole.USER && it is UIMessagePart.Image) }
        })
    }

    fun textParams(params: TextGenerationParams, taskId: String): TextGenerationParams {
        if (this == CHAT) return params
        require(this != VECTOR && params.contextBlocks.isEmpty()) { "后台任务不接受聊天层" }
        // A conversation ID in a session header can reconnect a stateful provider to Chat.
        val isolated = java.util.UUID.nameUUIDFromBytes("InfoSET/$name/$taskId".toByteArray()).toString()
        val memory = this == EXTRACTION || this == ORGANIZATION
        return params.copy(
            sessionId = isolated,
            promptCacheKey = params.promptCacheKey.takeIf { memory },
            contextSegmentId = null,
            tools = if (agent) params.tools.filterNot {
                it.name == "use_skill" || it.name == "infoset_create_skill"
            } else emptyList(),
            customBody = params.customBody.filterNot {
                val key = it.key.trim().lowercase()
                key in reserved || (memory && key == "prompt_cache_key")
            },
        )
    }

    fun embeddingParams(params: EmbeddingGenerationParams): EmbeddingGenerationParams {
        require(this == VECTOR)
        return params.copy(customBody = params.customBody.filterNot { it.key.trim().lowercase() in reserved })
    }

    companion object {
        private val reserved = setOf("messages", "prompt", "input", "contents", "system", "instructions",
            "systeminstruction", "system_instruction", "tools", "tool_choice", "tool_config", "toolconfig",
            "previous_response_id", "previous_interaction_id", "conversation", "session_id", "context",
            "cachedcontent", "cached_content", "assistant_id", "thread_id", "developer", "history")
    }
}

internal fun ModelOperation.contextPolicy(): TaskContextPolicy = when (this) {
    ModelOperation.CHAT -> TaskContextPolicy.CHAT
    ModelOperation.COMPRESSION -> TaskContextPolicy.TRANSCRIPT
    ModelOperation.TITLE, ModelOperation.SUGGESTION -> TaskContextPolicy.SHORT_SOURCE
    ModelOperation.OCR -> TaskContextPolicy.IMAGE
    ModelOperation.TRANSLATION -> TaskContextPolicy.TRANSLATION
    ModelOperation.MEMORY_EXTRACT -> TaskContextPolicy.EXTRACTION
    ModelOperation.MEMORY, ModelOperation.MEMORY_ORGANIZE -> TaskContextPolicy.ORGANIZATION
    ModelOperation.MEMORY_EMBED -> TaskContextPolicy.VECTOR
    ModelOperation.TOOL_REASONING -> TaskContextPolicy.TOOL
    ModelOperation.BACKGROUND -> TaskContextPolicy.FACTS
}
