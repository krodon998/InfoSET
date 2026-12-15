package me.rerere.rikkahub.data.ai

import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

data class ProviderContextProjection(
    val messages: List<UIMessage>,
    val mappings: Map<String, String>,
)

internal fun ContextItem.authority(): ContextSlotRole? = when {
    layer in setOf(ContextLayerKind.RECENT_RAW, ContextLayerKind.CURRENT_USER_MESSAGE) -> null
    layer in setOf(ContextLayerKind.USER_PROFILE, ContextLayerKind.LONG_TERM_MEMORY_SUMMARY,
        ContextLayerKind.RETRIEVED_EVIDENCE, ContextLayerKind.CHECKPOINT, ContextLayerKind.RUNTIME_STATE) ||
        provenance.sourceType.lowercase() in setOf("workspace", "workspace_file", "project_file", "project") ||
        (layer == ContextLayerKind.PROJECT_CONTEXT && contentKind != ContextContentKind.RULE) -> ContextSlotRole.USER
    provenance.sourceType.equals("project_instructions", true) -> ContextSlotRole.DEVELOPER
    layer == ContextLayerKind.TOOL_CONTRACT -> ContextSlotRole.DEVELOPER
    else -> mappedRole ?: ContextSlotRole.SYSTEM
}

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
        val dialogueInsertionPoints = setOf(
            ContextInsertionPoint.BEFORE_RECENT,
            ContextInsertionPoint.AFTER_RECENT,
            ContextInsertionPoint.BEFORE_CURRENT_USER,
            ContextInsertionPoint.BEFORE_MESSAGE_DEPTH,
        )
        val injectedDialogueItems = selected.filter { it.layer !in dialogueKinds && it.insertionPoint in dialogueInsertionPoints }
        val baseSystemItems = selected.filter { it.layer !in dialogueKinds && it !in injectedDialogueItems }
        val baseOrder = selected.mapIndexed { index, item -> item.id to index * 100 }.toMap()
        val toolOrder = selected.indexOfFirst { it.layer == ContextLayerKind.TOOL_CONTRACT }
            .takeIf { it >= 0 }?.times(100) ?: 9_000
        val runtimeOrder = selected.indexOfFirst { it.layer == ContextLayerKind.RUNTIME_STATE }
            .takeIf { it >= 0 }?.times(100) ?: 10_000
        val systemItems = baseSystemItems.sortedWith(
            compareBy<ContextItem> { item ->
                when (item.insertionPoint) {
                    ContextInsertionPoint.SYSTEM_START -> -10_000
                    ContextInsertionPoint.BEFORE_TOOL_CONTRACT -> toolOrder - 10
                    ContextInsertionPoint.AFTER_TOOL_CONTRACT -> toolOrder + 10
                    ContextInsertionPoint.BEFORE_RUNTIME -> runtimeOrder - 10
                    ContextInsertionPoint.AFTER_RUNTIME -> runtimeOrder + 10
                    ContextInsertionPoint.DEVELOPER_EQUIVALENT -> 19_000
                    ContextInsertionPoint.SYSTEM_END -> 20_000
                    else -> baseOrder[item.id] ?: 0
                }
            }.thenBy(ContextItem::insertionOrder)
        )
        val dialogueItems = selected.filter { it.layer in dialogueKinds }.toMutableList()
        injectedDialogueItems.sortedBy(ContextItem::insertionOrder).forEach { item ->
            val currentIndex = dialogueItems.indexOfFirst { it.layer == ContextLayerKind.CURRENT_USER_MESSAGE }
                .takeIf { it >= 0 } ?: dialogueItems.size
            val recentIndex = dialogueItems.indexOfFirst { it.layer == ContextLayerKind.RECENT_RAW }
                .takeIf { it >= 0 } ?: currentIndex
            val insertAt = when (item.insertionPoint) {
                ContextInsertionPoint.BEFORE_RECENT -> recentIndex
                ContextInsertionPoint.AFTER_RECENT, ContextInsertionPoint.BEFORE_CURRENT_USER -> currentIndex
                ContextInsertionPoint.BEFORE_MESSAGE_DEPTH -> (dialogueItems.size - item.depth).coerceIn(0, dialogueItems.size)
                else -> currentIndex
            }
            dialogueItems.add(insertAt, item)
        }
        val responses = provider is ProviderSetting.ChatGPT ||
            provider is ProviderSetting.OpenAI && provider.useResponseApi
        val nativeDeveloper = responses || provider is ProviderSetting.OpenAI &&
            provider.baseUrl.trimEnd('/') == "https://api.openai.com/v1"
        val mappings = linkedMapOf<String, String>()
        val messages = mutableListOf<UIMessage>()
        fun top(item: ContextItem) = when (item.authority()) {
            ContextSlotRole.SYSTEM -> true
            ContextSlotRole.DEVELOPER -> !nativeDeveloper
            else -> false
        }
        val ordered = systemItems + dialogueItems
        val systemParts = ordered.filter(::top).flatMap { item ->
            val parts = item.messages.flatMap { it.parts }.filterIsInstance<UIMessagePart.Text>()
            if (parts.isNotEmpty()) {
                mappings[item.id] = provider.systemTarget() + when {
                    item.authority() == ContextSlotRole.DEVELOPER -> " (degraded developer equivalent)"
                    item in injectedDialogueItems -> " (prefix)"
                    else -> ""
                }
            }
            parts
        }
        if (systemParts.isNotEmpty()) messages += UIMessage(
            role = me.rerere.ai.core.MessageRole.SYSTEM, parts = systemParts, isSynthetic = true
        )
        // Keep stable rules ahead of changing evidence without sorting by retention priority.
        val inputs = systemItems.sortedBy { item ->
            when {
                item.layer in setOf(ContextLayerKind.TOOL_CONTRACT, ContextLayerKind.RUNTIME_STATE) -> 2
                item.authority() == ContextSlotRole.DEVELOPER -> 0
                else -> 1
            }
        } + dialogueItems
        for (item in inputs.filterNot(::top)) {
            val role = item.authority()
            val index = messages.size
            for (message in item.messages) {
                messages += when (role) {
                    null -> message.copy(developerInstruction = false)
                    ContextSlotRole.DEVELOPER -> message.copy(role = me.rerere.ai.core.MessageRole.USER,
                        isSynthetic = true, developerInstruction = true)
                    else -> message.copy(role = role.toMessageRole(), isSynthetic = true, developerInstruction = false)
                }
            }
            if (messages.size > index) {
                val label = role?.name?.lowercase() ?: item.messages.map { it.role.name.lowercase() }.distinct().joinToString("/")
                mappings[item.id] = if (responses) "input · $label" else "messages[$index] · $label"
            }
        }
        for (item in selected.filter { it.contentKind == ContextContentKind.TOOL }) {
            val name = item.provenance.sourceId
            if (name in selectedToolNames) mappings[item.id] =
                listOfNotNull(mappings[item.id], "tools[$name]").joinToString(" + ")
        }
        return ProviderContextProjection(messages, mappings)
    }

    private fun ProviderSetting.systemTarget(): String = when (this) {
        is ProviderSetting.Claude -> "system"
        is ProviderSetting.Google -> "systemInstruction"
        is ProviderSetting.OpenAI -> if (useResponseApi) "instructions" else "messages[0].system"
        is ProviderSetting.ChatGPT -> "input · developer (system equivalent)"
        is ProviderSetting.Grok -> "messages[0].system"
    }
}
