package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.providers.google.usesInteractionsApi
import me.rerere.ai.provider.providers.openai.supportsExplicitResponseCache
import me.rerere.ai.provider.providers.openai.supportsLeadingDeveloperCache
import me.rerere.ai.provider.providers.openai.supportsOfficialCacheLifetimeModelId
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.PromptCacheDirective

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
        explicitCacheModelId: String? = null,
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
        // A runtime anchor follows its block when the block is moved behind the transcript.
        // A missing or disabled runtime must not silently relocate independent custom slots.
        val runtimeAnchor = selected.firstOrNull { it.layer == ContextLayerKind.RUNTIME_STATE &&
            it.insertionPoint in dialogueInsertionPoints }
        fun dialogueAnchor(item: ContextItem): ContextItem = when (item.insertionPoint) {
            ContextInsertionPoint.BEFORE_RUNTIME, ContextInsertionPoint.AFTER_RUNTIME -> runtimeAnchor ?: item
            else -> item
        }
        val injectedDialogueItems = selected.filter {
            it.layer !in dialogueKinds && dialogueAnchor(it).insertionPoint in dialogueInsertionPoints
        }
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
        // Presets may move Recent Raw past the locked current slot. Budget the layers
        // independently, but always replay the transcript in its original chronology.
        val dialogue = selected.filter { it.layer in dialogueKinds }.sortedBy {
            when (it.layer) {
                ContextLayerKind.CHECKPOINT -> 0
                ContextLayerKind.RECENT_RAW -> 1
                else -> 2
            }
        }
        val currentIndex = dialogue.indexOfFirst { it.layer == ContextLayerKind.CURRENT_USER_MESSAGE }
            .takeIf { it >= 0 } ?: dialogue.size
        val recentIndex = dialogue.indexOfFirst { it.layer == ContextLayerKind.RECENT_RAW }
            .takeIf { it >= 0 } ?: currentIndex
        val slots = injectedDialogueItems.sortedWith(
            compareBy<ContextItem> { item ->
                when {
                    item.insertionPoint == ContextInsertionPoint.BEFORE_RUNTIME -> 1
                    item.layer == ContextLayerKind.RUNTIME_STATE -> 2
                    item.insertionPoint == ContextInsertionPoint.AFTER_RUNTIME -> 3
                    else -> 0
                }
            }.thenBy { it.insertionOrder }
        ).groupBy { item ->
            val anchor = dialogueAnchor(item)
            when (anchor.insertionPoint) {
                ContextInsertionPoint.BEFORE_RECENT -> recentIndex
                ContextInsertionPoint.BEFORE_MESSAGE_DEPTH -> {
                    var index = dialogue.size
                    var remaining = anchor.depth.coerceAtLeast(0)
                    while (index > 0 && remaining > 0) {
                        index--
                        remaining -= dialogue[index].messages.size
                    }
                    index.coerceAtMost(currentIndex)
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
            provider.baseUrl.trimEnd('/') == "https://api.openai.com/v1" && provider.responsesPath == "/responses"
        val mappings = linkedMapOf<String, String>()
        val messages = mutableListOf<UIMessage>()
        fun top(item: ContextItem) = when (item.authority()) {
            ContextSlotRole.SYSTEM -> true
            ContextSlotRole.DEVELOPER -> !nativeDeveloper
            else -> false
        }
        val ordered = systemItems + dialogueItems
        // Mark existing authority/order, never re-rank it. Actual endpoint/model validation is
        // repeated by the Responses serializer before any provider-specific fields are emitted.
        val officialResponses = provider is ProviderSetting.OpenAI && provider.useResponseApi &&
            provider.baseUrl.trimEnd('/') == "https://api.openai.com/v1" && provider.responsesPath == "/responses"
        // Auto-opt-in for official direct Responses + models that document the 12h cache lifetime.
        // supportsExplicitResponseCache gates whether explicit breakpoints can be emitted at all;
        // supportsOfficialCacheLifetimeModelId gates whether the 12h default is documented.
        // explicitCacheModelId is null when the caller supplies custom input/model/instructions
        // overrides, so ChatGPT OAuth, compatible gateways and custom-body callers are excluded.
        val autoOptIn = officialResponses &&
            explicitCacheModelId?.let {
                supportsExplicitResponseCache(it) && supportsOfficialCacheLifetimeModelId(it)
            } == true
        val optedIn = autoOptIn || selected.any { item ->
            item.cachePolicy in setOf(ContextCachePolicy.CACHEABLE, ContextCachePolicy.TTL_30M, ContextCachePolicy.TTL_12H) ||
                item.cachePolicy == ContextCachePolicy.NO_CACHE && !item.implicitNoCache && item.layer !in setOf(ContextLayerKind.RUNTIME_STATE,
                    ContextLayerKind.RETRIEVED_EVIDENCE, ContextLayerKind.CURRENT_USER_MESSAGE)
        }
        fun cacheDirective(item: ContextItem): PromptCacheDirective = when {
            item.cachePolicy == ContextCachePolicy.NO_CACHE || item.scope?.contains("once=true") == true -> PromptCacheDirective.NO_BREAKPOINT
            // The untouched built-in split contains route identity and invariant UI guidance,
            // not a live clock, recall, event or user prompt. Keep its actual order and text;
            // marking this stable block lets the explicit prefix reach subsequent history.
            item.layer == ContextLayerKind.RUNTIME_STATE && item.stableRuntimeRoute &&
                item.contentKind == ContextContentKind.RUNTIME && item.slotId == "runtime_state" &&
                item.insertionPoint == ContextInsertionPoint.BEFORE_RECENT &&
                item.cachePolicy == ContextCachePolicy.FOLLOW_PROVIDER -> PromptCacheDirective.INHERIT_REQUEST_TTL
            item.layer in setOf(ContextLayerKind.RUNTIME_STATE, ContextLayerKind.RETRIEVED_EVIDENCE) -> PromptCacheDirective.NO_BREAKPOINT
            item.cachePolicy == ContextCachePolicy.TTL_12H -> PromptCacheDirective.TTL_12H
            item.cachePolicy == ContextCachePolicy.TTL_30M -> PromptCacheDirective.TTL_30M
            else -> PromptCacheDirective.INHERIT_REQUEST_TTL
        }
        fun mark(part: UIMessagePart, item: ContextItem, message: UIMessage? = null): UIMessagePart {
            if (!officialResponses || !optedIn) return part
            val current = item.layer == ContextLayerKind.CURRENT_USER_MESSAGE
            val dialogue = item.layer == ContextLayerKind.RECENT_RAW || current
            val nativeDialogue = dialogue && message != null && !message.isSynthetic &&
                message.role in setOf(MessageRole.USER, MessageRole.ASSISTANT)
            val directive = if (current && !nativeDialogue) PromptCacheDirective.NO_BREAKPOINT else cacheDirective(item)
            return when (part) {
                is UIMessagePart.Text -> part.copy(promptCacheDirective = directive)
                // Only actual selected native dialogue can authorize the tool-output representation.
                // The provider still checks executed/approved/plain text and private protocol.
                is UIMessagePart.Tool -> part.copy(promptCacheDirective =
                    if (nativeDialogue) directive else PromptCacheDirective.NO_BREAKPOINT,
                    promptCacheToolOutput = nativeDialogue && directive != PromptCacheDirective.NO_BREAKPOINT)
                else -> part
            }
        }

        val systemParts = ordered.filter(::top).flatMap { item ->
            val parts = item.messages.flatMap { it.parts }.filterIsInstance<UIMessagePart.Text>().map { mark(it, item) }
            if (parts.isNotEmpty()) {
                val prefixTarget = if (officialResponses && optedIn && explicitCacheModelId?.let(::supportsExplicitResponseCache) == true)
                    if (explicitCacheModelId?.let(::supportsLeadingDeveloperCache) == true)
                        "input · developer (explicit prefix when eligible)"
                    else "input · developer (eligible explicit prefix; otherwise instructions)"
                else if (officialResponses && explicitCacheModelId?.let(::supportsLeadingDeveloperCache) == true)
                    "input · developer (stable system equivalent)"
                else provider.systemTarget()
                mappings[item.id] = prefixTarget + when {
                    item.authority() == ContextSlotRole.DEVELOPER -> " (degraded developer equivalent)"
                    item in injectedDialogueItems -> " (prefix)"
                    else -> ""
                }
            }
            parts
        }
        if (systemParts.isNotEmpty()) messages += UIMessage(
            role = MessageRole.SYSTEM, parts = systemParts, isSynthetic = true
        )
        for (item in ordered.filterNot(::top)) {
            val role = item.authority()
            val index = messages.size
            for (original in item.messages) {
                val message = if (officialResponses) original.copy(parts = original.parts.map { mark(it, item, original) }) else original
                messages += when (role) {
                    // Imported transcript rows are evidence. A legacy SYSTEM row would otherwise
                    // become Responses' first top-level instruction, or disappear behind another.
                    null -> if (message.role == MessageRole.SYSTEM) {
                        message.copy(role = MessageRole.USER, isSynthetic = true, developerInstruction = false)
                    } else message.copy(developerInstruction = false)
                    ContextSlotRole.DEVELOPER -> message.copy(role = MessageRole.USER,
                        isSynthetic = true, developerInstruction = true)
                    else -> message.copy(role = role.toMessageRole(), isSynthetic = true, developerInstruction = false)
                }
            }
            if (messages.size > index) {
                val roles = role?.let { listOf(it.name.lowercase()) } ?:
                    messages.subList(index, messages.size).map { it.role.name.lowercase() }.distinct()
                val label = roles.joinToString("/")
                val target = when {
                    responses || provider is ProviderSetting.Grok -> "input · $label"
                    provider is ProviderSetting.Google && provider.usesInteractionsApi() ->
                        "input · " + roles.joinToString("/") { if (it == "assistant") "model_output" else "user_input" }
                    provider is ProviderSetting.Google ->
                        "contents · " + roles.joinToString("/") { if (it == "assistant") "model" else "user" }
                    provider is ProviderSetting.Claude -> "messages · $label"
                    else -> "messages[$index] · $label"
                }
                mappings[item.id] = if (role == null && item.messages.any { it.role == MessageRole.SYSTEM }) {
                    "$target (degraded historical system)"
                } else target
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
        is ProviderSetting.Google -> if (usesInteractionsApi()) "system_instruction" else "systemInstruction"
        is ProviderSetting.OpenAI -> if (useResponseApi) "instructions" else "messages[0].system"
        is ProviderSetting.ChatGPT -> "input · developer (system equivalent)"
        is ProviderSetting.Grok -> "input · system"
    }
}
