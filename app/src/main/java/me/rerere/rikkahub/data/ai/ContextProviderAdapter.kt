package me.rerere.rikkahub.data.ai

import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

data class ProviderContextProjection(
    val messages: List<UIMessage>,
    /** Context item id -> final Provider request location. */
    val mappings: Map<String, String>,
)

/**
 * Maps a Provider-independent [CompiledContext] onto the existing generic message/tool boundary.
 * Every system-like layer is deliberately folded into one message because Claude, Google and
 * OpenAI Responses consume only the first system message.
 */
object ContextProviderAdapter {
    fun project(
        compiled: CompiledContext,
        provider: ProviderSetting,
        selectedToolNames: Set<String> = emptySet(),
    ): ProviderContextProjection {
        val selected = compiled.selectedItems
        val dialogueKinds = setOf(
            ContextLayerKind.CHECKPOINT,
            ContextLayerKind.RECENT_RAW,
            ContextLayerKind.CURRENT_USER_MESSAGE,
        )
        val systemItems = selected.filter { it.layer !in dialogueKinds }
        val dialogueItems = selected.filter { it.layer in dialogueKinds }
        val systemTextItems = systemItems.mapNotNull { item ->
            item.messages
                .flatMap(UIMessage::parts)
                .filterIsInstance<UIMessagePart.Text>()
                .joinToString("\n") { it.text }
                .takeIf(String::isNotBlank)
                ?.let { item to it }
        }
        val messages = buildList {
            if (systemTextItems.isNotEmpty()) {
                add(
                    UIMessage(
                        role = me.rerere.ai.core.MessageRole.SYSTEM,
                        parts = systemTextItems.map { UIMessagePart.Text(it.second) },
                        isSynthetic = true,
                    )
                )
            }
            dialogueItems.forEach { addAll(it.messages) }
        }

        val systemTarget = provider.systemTarget()
        val mappings = linkedMapOf<String, String>()
        systemItems.forEach { item ->
            val targets = buildList {
                if (systemTextItems.any { it.first.id == item.id }) add(systemTarget)
                if (item.contentKind == ContextContentKind.TOOL) {
                    val toolName = item.provenance.sourceId
                    if (toolName in selectedToolNames) add("tools[$toolName]")
                }
            }
            if (targets.isNotEmpty()) mappings[item.id] = targets.joinToString(" + ")
        }
        var messageIndex = if (systemTextItems.isEmpty()) 0 else 1
        dialogueItems.forEach { item ->
            val range = if (item.messages.size <= 1) {
                "messages[$messageIndex]"
            } else {
                "messages[$messageIndex..${messageIndex + item.messages.lastIndex}]"
            }
            mappings[item.id] = range
            messageIndex += item.messages.size
        }
        return ProviderContextProjection(messages = messages, mappings = mappings)
    }

    private fun ProviderSetting.systemTarget(): String = when (this) {
        is ProviderSetting.Claude -> "system"
        is ProviderSetting.Google -> "systemInstruction"
        is ProviderSetting.OpenAI -> if (useResponseApi) "instructions" else "messages[0].system"
        is ProviderSetting.ChatGPT -> "instructions"
        is ProviderSetting.Grok -> "messages[0].system"
    }
}
