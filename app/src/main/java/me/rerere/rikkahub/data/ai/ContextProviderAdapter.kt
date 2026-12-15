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
        provenance.sourceType.lowercase() in setOf(
            "workspace", "workspace_file", "project_file", "project", "memory_file", "memory_atom",
            "memory_store", "conversation_archive", "branch_join",
        ) ||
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
        // Rank the prefix only once. Anchored slots must travel with the actual contract or
        // runtime block, even when their role differs from the block's role.
        fun phase(item: ContextItem): Int = when (item.insertionPoint) {
            ContextInsertionPoint.SYSTEM_START -> 0
            ContextInsertionPoint.DEVELOPER_EQUIVALENT -> 2
            ContextInsertionPoint.SYSTEM_END -> 3
            ContextInsertionPoint.BEFORE_TOOL_CONTRACT -> 5
            ContextInsertionPoint.AFTER_TOOL_CONTRACT -> 7
            ContextInsertionPoint.BEFORE_RUNTIME -> 8
            ContextInsertionPoint.AFTER_RUNTIME -> 10
            else -> when {
                item.layer == ContextLayerKind.TOOL_CONTRACT -> 6
                item.layer == ContextLayerKind.RUNTIME_STATE -> 9
                item.authority() == ContextSlotRole.USER || item.authority() == ContextSlotRole.ASSISTANT -> 4
                else -> 1
            }
        }
        val systemItems = baseSystemItems.sortedWith(
            compareBy<ContextItem> { phase(it) }
                .thenBy { if (it.insertionPoint != null) it.insertionOrder else 0 }
        )
        // Anchor to the undisturbed transcript. Inserting one mode must not change the
        // depth of a second. Round depth to the start of an atomic historical exchange.
        val dialogue = selected.filter { it.layer in dialogueKinds }
        val currentIndex = dialogue.indexOfFirst { it.layer == ContextLayerKind.CURRENT_USER_MESSAGE }
            .takeIf { it >= 0 } ?: dialogue.size
        val recentIndex = dialogue.indexOfFirst { it.layer == ContextLayerKind.RECENT_RAW }
            .takeIf { it >= 0 } ?: currentIndex
        val slots = injectedDialogueItems.sortedBy(ContextItem::insertionOrder).groupBy { item ->
            when (item.insertionPoint) {
                ContextInsertionPoint.BEFORE_RECENT -> recentIndex
                ContextInsertionPoint.BEFORE_MESSAGE_DEPTH -> {
                    var index = dialogue.size
                    var remaining = item.depth.coerceAtLeast(0)
                    while (index > 0 && remaining > 0) {
                        index--
                        remaining -= dialogue[index].messages.size
                    }
                    index
                }
                else -> currentIndex
            }
        }
        val dialogueItems = buildList {
            for (index in 0..dialogue.size) {
                addAll(slots[index].orEmpty())
                dialogue.getOrNull(index)?.let { add(it) }
            }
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
        for (item in ordered.filterNot(::top)) {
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
