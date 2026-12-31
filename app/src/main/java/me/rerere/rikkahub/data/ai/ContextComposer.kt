package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.limitContext
import me.rerere.ai.ui.withoutPermanentlyDeleted
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

internal fun UIMessage.contextTimestamp() = (finishedAt ?: createdAt)
    .toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

/** Provider-independent layers in their canonical insertion order. */
enum class ContextLayerKind(val insertionOrder: Int, val retentionPriority: Int) {
    CORE_IDENTITY(0, 900),
    CORE_BOND(10, 900),
    USER_PROFILE(20, 700),
    STYLE_PROFILE(30, 680),
    ADULT_PERMISSION(32, 810),
    CUSTOM_PROMPT(35, 820),
    PROJECT_CONTEXT(40, 850),
    LONG_TERM_MEMORY_SUMMARY(50, 550),
    RETRIEVED_EVIDENCE(60, 720),
    CHECKPOINT(70, 600),
    RECENT_RAW(80, 740),
    TOOL_CONTRACT(90, 800),
    RUNTIME_STATE(100, 500),
    CURRENT_USER_MESSAGE(110, 1_000),
}

enum class ContextContentKind {
    RAW,
    SUMMARY,
    RULE,
    TOOL,
    RUNTIME,
}

/** Exact source metadata. Raw text stays in [ContextItem.messages], never in this descriptor. */
data class ContextProvenance(
    val sourceType: String,
    val sourceId: String,
    val conversationId: String? = null,
    val nodeId: String? = null,
    val messageId: String? = null,
    val partId: String? = null,
    val fileRef: String? = null,
    val branchIndex: Int? = null,
    val selectedBranch: Boolean? = null,
)

data class ContextItem(
    val id: String,
    val layer: ContextLayerKind,
    val contentKind: ContextContentKind,
    val source: String,
    val priority: Int = layer.retentionPriority,
    val insertionOrder: Int = 0,
    val estimatedTokens: Int,
    val enabled: Boolean = true,
    val selectionReason: String,
    val provenance: ContextProvenance,
    val relevance: Float? = null,
    val required: Boolean = false,
    val messages: List<UIMessage> = emptyList(),
    /** Logical payload, without the transport wrapper. Structured media and tool calls keep their identity. */
    val content: String = contextText(messages),
    val semanticKey: String = contextSemanticKey(content, provenance),
    val sourceTimestamp: Long? = null,
    val slotId: String? = null,
    val insertionPoint: ContextInsertionPoint? = null,
    val mappedRole: ContextSlotRole? = null,
    val scope: String? = null,
    val depth: Int = 0,
    val cachePolicy: ContextCachePolicy = ContextCachePolicy.FOLLOW_PROVIDER,
    val trimmedFromTokens: Int? = null,
    /** Internal tail-placement default is not a user's explicit provider cache opt-in. */
    val implicitNoCache: Boolean = false,
    /** Request-only classification set solely by the default runtime split. */
    val stableRuntimeRoute: Boolean = false,
) {
    val sourceType get() = provenance.sourceType
    val sourceId get() = provenance.sourceId
    val type get() = contentKind
    val tokenEstimate get() = estimatedTokens
}

data class ContextLayer(
    val kind: ContextLayerKind,
    val source: String,
    val priority: Int = kind.retentionPriority,
    val insertionOrder: Int = kind.insertionOrder,
    val enabled: Boolean = true,
    val selectionReason: String,
    /** Optional sub-budget, used for recall/tool layers before the global budget is applied. */
    val tokenBudget: Int? = null,
    val items: List<ContextItem> = emptyList(),
)

data class DroppedContextItem(
    val item: ContextItem,
    val reason: String,
)

/** The only business-layer product accepted by a chat Provider projection. */
data class CompiledContext(
    val layers: List<ContextLayer>,
    val droppedCandidates: List<DroppedContextItem>,
    val tokenBudget: Int,
    val resolutions: List<ContextResolution> = emptyList(),
) {
    val selectedItems: List<ContextItem> = layers
        .sortedBy(ContextLayer::insertionOrder)
        .flatMap { layer -> layer.items.sortedBy(ContextItem::insertionOrder) }
    val estimatedTokens: Int = selectedItems.sumOf(ContextItem::estimatedTokens)
}

data class HistoryContextLayers(
    val checkpoint: ContextLayer,
    val recentRaw: ContextLayer,
    val currentUserMessage: ContextLayer,
)

/**
 * Deterministic, Provider-independent Context Composer.
 *
 * Candidates are atomic. A historical turn is one item, so budget pressure never cuts a turn in
 * half. Required items may intentionally exceed a malformed tiny budget; the inspector exposes the
 * overage instead of silently deleting the current user message.
 */
object ContextComposer {
    fun compile(
        layers: List<ContextLayer>,
        totalTokenBudget: Int,
    ): CompiledContext {
        val budget = totalTokenBudget.coerceAtLeast(0)
        val dropped = mutableListOf<DroppedContextItem>()
        val eligible = mutableListOf<ContextItem>()

        layers.sortedBy(ContextLayer::insertionOrder).forEach { layer ->
            layer.items.sortedBy(ContextItem::insertionOrder).forEach { item ->
                when {
                    item.layer == ContextLayerKind.RETRIEVED_EVIDENCE &&
                        (item.source == "branch_join" || item.sourceType == "branch_join") ->
                        dropped += DroppedContextItem(item, "archived_branch")
                    !layer.enabled -> dropped += DroppedContextItem(item, "layer_disabled")
                    !item.enabled -> dropped += DroppedContextItem(item, "item_disabled")
                    item.estimatedTokens <= 0 && item.messages.none { it.hasContextContent() } ->
                        dropped += DroppedContextItem(item, "empty")
                    else -> eligible += item
                }
            }
        }

        val resolutions = resolveContextItems(eligible)
        val winners = resolutions.filter { it.status == ContextResolutionStatus.KEPT }.map { it.original }
        val winnersByLayer = winners.groupBy(ContextItem::layer)
        val layerEligible = mutableListOf<ContextItem>()
        layers.filter(ContextLayer::enabled).forEach { layer ->
            val candidates = winnersByLayer[layer.kind].orEmpty()
            val layerBudget = layer.tokenBudget
            if (layerBudget == null) {
                layerEligible += candidates
                return@forEach
            }
            var layerUsed = 0
            candidates.filter(ContextItem::required).sortedWith(candidateRetentionOrder()).forEach { item ->
                layerEligible += item
                layerUsed += item.estimatedTokens
            }
            candidates.filterNot(ContextItem::required).sortedWith(candidateRetentionOrder()).forEach { item ->
                if (layerUsed + item.estimatedTokens <= layerBudget.coerceAtLeast(0)) {
                    layerEligible += item
                    layerUsed += item.estimatedTokens
                } else {
                    dropped += DroppedContextItem(item, "layer_token_budget")
                }
            }
        }

        val selected = mutableSetOf<Pair<ContextLayerKind, String>>()
        var used = 0
        layerEligible.filter(ContextItem::required)
            .sortedWith(candidateRetentionOrder())
            .forEach { item ->
                selected += item.layer to item.id
                used += item.estimatedTokens
            }

        layerEligible.filterNot(ContextItem::required)
            .sortedWith(candidateRetentionOrder())
            .forEach { item ->
                if (used + item.estimatedTokens <= budget) {
                    selected += item.layer to item.id
                    used += item.estimatedTokens
                } else {
                    dropped += DroppedContextItem(item, "token_budget")
                }
            }

        val compiledLayers = layers.sortedBy(ContextLayer::insertionOrder).map { layer ->
            val items = winnersByLayer[layer.kind].orEmpty().filter { (it.layer to it.id) in selected }
            layer.copy(items = items.sortedBy(ContextItem::insertionOrder))
        }
        return CompiledContext(
            layers = compiledLayers,
            droppedCandidates = dropped.sortedWith(
                compareBy<DroppedContextItem> { it.item.layer.insertionOrder }
                    .thenBy { it.item.insertionOrder }
            ),
            tokenBudget = budget,
            resolutions = resolutions,
        )
    }

    fun item(
        id: String,
        layer: ContextLayerKind,
        contentKind: ContextContentKind,
        source: String,
        selectionReason: String,
        provenance: ContextProvenance,
        messages: List<UIMessage> = emptyList(),
        priority: Int = layer.retentionPriority,
        insertionOrder: Int = 0,
        relevance: Float? = null,
        required: Boolean = false,
        enabled: Boolean = true,
        estimatedTokens: Int = estimateTokens(messages),
        content: String = contextText(messages),
        semanticKey: String = contextSemanticKey(content, provenance),
        sourceTimestamp: Long? = null,
        slotId: String? = null,
        insertionPoint: ContextInsertionPoint? = null,
        scope: String? = null,
        mappedRole: ContextSlotRole? = null,
        depth: Int = 0,
        cachePolicy: ContextCachePolicy = ContextCachePolicy.FOLLOW_PROVIDER,
        trimmedFromTokens: Int? = null,
    ) = ContextItem(
        id = id,
        layer = layer,
        contentKind = contentKind,
        source = source,
        priority = priority,
        insertionOrder = insertionOrder,
        estimatedTokens = estimatedTokens,
        enabled = enabled,
        selectionReason = selectionReason,
        provenance = provenance,
        relevance = relevance,
        required = required,
        messages = messages,
        content = content,
        semanticKey = semanticKey.ifBlank { contextSemanticKey(content, provenance) },
        sourceTimestamp = sourceTimestamp,
        slotId = slotId,
        insertionPoint = insertionPoint,
        mappedRole = mappedRole,
        scope = scope,
        depth = depth,
        cachePolicy = cachePolicy,
        trimmedFromTokens = trimmedFromTokens,
    )

    /** Split persisted history into checkpoint, complete earlier turns, and the active user turn. */
    fun historyLayers(
        messages: List<UIMessage>,
        minimumRecentTurns: Int,
        conversationId: String? = null,
    ): HistoryContextLayers {
        val limited = messages.withoutPermanentlyDeleted()
        val checkpointIndex = limited.indexOfLast(UIMessage::isContextCheckpoint)
        val checkpointMessage = limited.getOrNull(checkpointIndex)?.takeIf(UIMessage::isContextCheckpoint)
        val tail = if (checkpointIndex >= 0) limited.drop(checkpointIndex + 1) else limited
        val currentStart = tail.indexOfLast { it.role == MessageRole.USER && !it.isContextCheckpoint }
        val currentTurn = if (currentStart >= 0) tail.drop(currentStart) else emptyList()
        val earlier = if (currentStart >= 0) tail.take(currentStart) else tail
        val chunks = earlier.toTurnChunks()
        val requiredEarlierTurns = (
            minimumRecentTurns.coerceAtLeast(0) - if (currentTurn.isNotEmpty()) 1 else 0
            ).coerceAtLeast(0)
        val requiredChunkIndexes = chunks.indices
            .filter { index -> chunks[index].any { it.role == MessageRole.USER } }
            .takeLast(requiredEarlierTurns)
            .toSet()

        val checkpointItem = checkpointMessage?.let { checkpoint ->
            item(
                id = "checkpoint:${checkpoint.id}",
                layer = ContextLayerKind.CHECKPOINT,
                contentKind = ContextContentKind.SUMMARY,
                source = "conversation_checkpoint",
                selectionReason = "latest checkpoint after archived raw history",
                provenance = ContextProvenance(
                    sourceType = "checkpoint",
                    sourceId = checkpoint.id.toString(),
                    conversationId = conversationId,
                    messageId = checkpoint.id.toString(),
                ),
                messages = listOf(checkpoint),
                sourceTimestamp = checkpoint.contextTimestamp(),
            )
        }
        val recentItems = chunks.mapIndexed { index, chunk ->
            val required = index in requiredChunkIndexes
            val firstId = chunk.firstOrNull()?.id?.toString() ?: index.toString()
            item(
                id = "recent:$firstId",
                layer = ContextLayerKind.RECENT_RAW,
                contentKind = ContextContentKind.RAW,
                source = "conversation_archive",
                selectionReason = if (required) {
                    "minimum recent raw turn"
                } else {
                    "recent raw turn retained while budget permits"
                },
                provenance = ContextProvenance(
                    sourceType = "chat_turn",
                    sourceId = firstId,
                    conversationId = conversationId,
                    messageId = chunk.firstOrNull()?.id?.toString(),
                ),
                messages = chunk,
                // Only savings inside this atomic turn survive independent history trimming.
                estimatedTokens = estimateTokens(chunk.projectRepeatedResults()),
                content = if (chunk.first().role == MessageRole.USER) contextText(chunk.take(1)) else contextText(chunk),
                sourceTimestamp = chunk.firstOrNull()?.contextTimestamp(),
                priority = if (required) 950 else ContextLayerKind.RECENT_RAW.retentionPriority,
                insertionOrder = index,
                required = required,
            )
        }
        val currentItem = currentTurn.takeIf { it.isNotEmpty() }?.let { turn ->
            val user = turn.firstOrNull { it.role == MessageRole.USER } ?: turn.first()
            item(
                id = "current:${user.id}",
                layer = ContextLayerKind.CURRENT_USER_MESSAGE,
                contentKind = ContextContentKind.RAW,
                source = "current_turn",
                selectionReason = "current user message and in-flight tool continuation",
                provenance = ContextProvenance(
                    sourceType = "current_message",
                    sourceId = user.id.toString(),
                    conversationId = conversationId,
                    messageId = user.id.toString(),
                ),
                messages = turn,
                estimatedTokens = estimateTokens(turn.projectRepeatedResults()),
                content = contextText(listOf(user)),
                sourceTimestamp = user.contextTimestamp(),
                required = true,
            )
        }

        return HistoryContextLayers(
            checkpoint = ContextLayer(
                kind = ContextLayerKind.CHECKPOINT,
                source = "conversation_checkpoint",
                selectionReason = "derived continuity summary; raw archive remains canonical",
                enabled = checkpointItem != null,
                items = listOfNotNull(checkpointItem),
            ),
            recentRaw = ContextLayer(
                kind = ContextLayerKind.RECENT_RAW,
                source = "conversation_archive",
                selectionReason = "complete persisted turns after the latest checkpoint",
                enabled = recentItems.isNotEmpty(),
                items = recentItems,
            ),
            currentUserMessage = ContextLayer(
                kind = ContextLayerKind.CURRENT_USER_MESSAGE,
                source = "current_turn",
                selectionReason = "the request being answered",
                enabled = currentItem != null,
                items = listOfNotNull(currentItem),
            ),
        )
    }

    fun estimateTokens(messages: List<UIMessage>): Int = messages.sumOf(::estimateTokens)

    fun estimateTokens(message: UIMessage): Int = 4 + message.parts.sumOf(::estimateTokens)

    internal fun estimateTextTokens(text: String): Int {
        if (text.isEmpty()) return 0
        var ascii = 0
        var nonAscii = 0
        text.forEach { if (it.code < 128) ascii++ else nonAscii++ }
        return ((ascii + 3) / 4 + nonAscii).coerceAtLeast(1)
    }

    private fun estimateTokens(part: UIMessagePart): Int = when (part) {
        is UIMessagePart.Text -> estimateTextTokens(part.text)
        is UIMessagePart.Reasoning -> estimateTextTokens(part.reasoning)
        is UIMessagePart.Tool -> estimateTextTokens(part.toolName) + estimateTextTokens(part.input) +
            part.output.sumOf(::estimateTokens) + 16
        is UIMessagePart.ServerTool -> estimateTextTokens(part.toolName) +
            estimateTextTokens(part.input?.toString().orEmpty()) +
            estimateTextTokens(part.output?.toString().orEmpty()) + 16
        is UIMessagePart.ToolCall -> estimateTextTokens(part.toolName) + estimateTextTokens(part.arguments) + 12
        is UIMessagePart.ToolResult -> estimateTextTokens(part.content.toString()) +
            estimateTextTokens(part.arguments.toString()) + 12
        is UIMessagePart.Notice -> estimateTextTokens(part.title) + estimateTextTokens(part.text) + 4
        is UIMessagePart.Image -> 1024
        is UIMessagePart.Video -> 2048
        is UIMessagePart.Audio -> 1024
        is UIMessagePart.Document -> 512
        UIMessagePart.Search -> 8
    }

    private fun candidateRetentionOrder() =
        compareByDescending<ContextItem> { it.priority }
            .thenByDescending { it.relevance ?: 0f }
            .thenByDescending { it.layer.insertionOrder }
            .thenByDescending(ContextItem::insertionOrder)

    private fun List<UIMessage>.toTurnChunks(): List<List<UIMessage>> {
        val result = mutableListOf<MutableList<UIMessage>>()
        for (message in this) {
            if (result.isEmpty() || (message.role == MessageRole.USER && !message.isContextCheckpoint)) {
                result += mutableListOf<UIMessage>()
            }
            result.last() += message
        }
        return result
    }

    private fun UIMessage.hasContextContent() = parts.any { part ->
        when (part) {
            is UIMessagePart.Text -> part.text.isNotBlank()
            else -> true
        }
    }

    private fun UIMessage.trimmedToTokenBudget(budget: Int): UIMessage? {
        if (budget <= 0) return null
        if (estimateTokens(this) <= budget) return this
        val text = parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
        if (text.isBlank()) return this
        var low = 0
        var high = text.length
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (estimateTextTokens(text.take(mid)) <= budget) low = mid else high = mid - 1
        }
        return copy(parts = listOf(UIMessagePart.Text(text.take(low).trimEnd() + "\n[召回内容已按 token 预算截断]")))
    }

    // Compatibility for callers/tests that still exercise the MEM-011 v1 surface.
    fun compose(
        coreBond: UIMessage?,
        currentSharedState: UIMessage?,
        optionalRecall: UIMessage?,
        toolContract: UIMessage?,
        recentRaw: List<UIMessage>,
        totalTokenBudget: Int,
        recallTokenBudget: Int,
        minimumRecentTurns: Int,
        legacyMessageLimit: Int = 0,
    ): ComposedContext {
        val core = coreBond?.takeIf { it.hasContextContent() }?.let(::listOf).orEmpty()
        val state = currentSharedState?.takeIf { it.hasContextContent() }?.let(::listOf).orEmpty()
        val recall = optionalRecall
            ?.takeIf { it.hasContextContent() }
            ?.trimmedToTokenBudget(recallTokenBudget)
            ?.let(::listOf)
            .orEmpty()
        val tools = toolContract?.takeIf { it.hasContextContent() }?.let(::listOf).orEmpty()
        val fixed = core + state + recall + tools
        val recentBudget = (totalTokenBudget - estimateTokens(fixed)).coerceAtLeast(0)
        val recent = selectRecentRawLegacy(
            messages = recentRaw.limitContext(legacyMessageLimit),
            tokenBudget = recentBudget,
            minimumRecentTurns = minimumRecentTurns,
        )
        val groups = listOf(
            ContextBlockKind.CORE_BOND to core,
            ContextBlockKind.CURRENT_SHARED_STATE to state,
            ContextBlockKind.OPTIONAL_RECALL to recall,
            ContextBlockKind.TOOL_CONTRACT to tools,
            ContextBlockKind.RECENT_RAW to recent,
        )
        return ComposedContext(
            messages = groups.flatMap { it.second },
            blocks = groups.map { (kind, group) -> ContextBlockUsage(kind, estimateTokens(group), group.size) },
        )
    }

    private fun selectRecentRawLegacy(
        messages: List<UIMessage>,
        tokenBudget: Int,
        minimumRecentTurns: Int,
    ): List<UIMessage> {
        val visible = messages.withoutPermanentlyDeleted()
        if (visible.isEmpty()) return emptyList()
        val checkpointIndex = visible.indexOfLast(UIMessage::isContextCheckpoint)
        val checkpoint = visible.getOrNull(checkpointIndex)?.takeIf(UIMessage::isContextCheckpoint)
        val tail = if (checkpointIndex >= 0) visible.drop(checkpointIndex + 1) else visible
        val chunks = tail.toTurnChunks()
        if (chunks.isEmpty()) return listOfNotNull(checkpoint)
        val checkpointTokens = checkpoint?.let(::estimateTokens) ?: 0
        val tailBudget = (tokenBudget - checkpointTokens).coerceAtLeast(1)
        val chunkTokens = chunks.map(::estimateTokens)
        val total = chunkTokens.sum()
        if (total <= tailBudget) return listOfNotNull(checkpoint) + tail
        val target = (tailBudget / 2).coerceAtLeast(1)
        val stride = (tailBudget - target).coerceAtLeast(1)
        val stages = (total - tailBudget) / stride + 1
        val dropTarget = stages * stride
        var remainingUserTurns = chunks.count { chunk -> chunk.any { it.role == MessageRole.USER } }
        var dropped = 0
        var start = 0
        while (start < chunks.lastIndex && dropped < dropTarget) {
            val isUserTurn = chunks[start].any { it.role == MessageRole.USER }
            if (isUserTurn && remainingUserTurns <= minimumRecentTurns) break
            dropped += chunkTokens[start]
            if (isUserTurn) remainingUserTurns--
            start++
        }
        return listOfNotNull(checkpoint) + chunks.drop(start).flatten()
    }
}

/** MEM-011 v1 compatibility types retained for migrations and old diagnostics. */
enum class ContextBlockKind {
    CORE_BOND,
    CURRENT_SHARED_STATE,
    OPTIONAL_RECALL,
    TOOL_CONTRACT,
    RECENT_RAW,
}

data class ContextBlockUsage(
    val kind: ContextBlockKind,
    val estimatedTokens: Int,
    val messageCount: Int,
)

data class ComposedContext(
    val messages: List<UIMessage>,
    val blocks: List<ContextBlockUsage>,
) {
    val estimatedTokens: Int = blocks.sumOf(ContextBlockUsage::estimatedTokens)
}
