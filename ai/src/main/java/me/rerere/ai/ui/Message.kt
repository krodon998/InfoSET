package me.rerere.ai.ui

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelPricing
import me.rerere.ai.util.json
import java.nio.charset.StandardCharsets
import java.text.BreakIterator
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.uuid.Uuid

// 公共消息抽象, 具体的Provider实现会转换为API接口需要的DTO
@Serializable
data class UIMessage(
    val id: Uuid = Uuid.random(),
    val role: MessageRole,
    val parts: List<UIMessagePart>,
    val annotations: List<UIMessageAnnotation> = emptyList(),
    val createdAt: LocalDateTime = Clock.System.now()
        .toLocalDateTime(TimeZone.currentSystemDefault()),
    val finishedAt: LocalDateTime? = null,
    val modelId: Uuid? = null,
    // 模型名称的快照：modelId 指向的模型被删除后，靠它继续显示这条消息由谁生成
    val modelSnapshot: ModelSnapshot? = null,
    val usage: TokenUsage? = null,
    // 模型实际生成耗时（各步从首个 chunk 到响应结束的累计），不含首 token 延迟、工具执行和审批等待
    val generationTimeMs: Long? = null,
    // 最后一次请求自己的 usage；usage 是多步累计值，看上下文占用和缓存命中要用这个
    val lastUsage: TokenUsage? = null,
    // 这条消息累计请求了多少次模型（多轮工具调用共用同一条消息）
    val stepCount: Int? = null,
    // 生成时的请求归属快照；Provider、模型配置之后被改动也不影响历史详情
    val providerId: Uuid? = null,
    val providerSnapshot: String? = null,
    val reasoningLevel: ReasoningLevel? = null,
    val contextSegmentId: String? = null,
    val contextBlocks: List<ContextBlockSnapshot> = emptyList(),
    /** Stable task identity; detailed call facts are projected from RuntimeFactStore. */
    val runtimeTaskId: String? = null,
    /** Immutable Provider-call evidence captured when this assistant message was generated. */
    val modelCalls: List<ModelCallEvidence> = emptyList(),
    // 以生成当时的模型价格计算，单位为百万分之一美元（micro USD）
    val estimatedCostMicros: Long? = null,
    val translation: String? = null,
    // 压缩检查点：此消息是它之前全部历史的摘要，组装请求时从最后一个检查点开始取
    val isContextCheckpoint: Boolean = false,
    // 请求期间生成的内部消息；该标记仅在内存中使用
    @Transient
    val isSynthetic: Boolean = false,
    // Request-only authority. Archive/imported messages can never set this bit.
    @Transient val developerInstruction: Boolean = false,
    val interruption: String? = null,
    val hiddenSegments: Set<String> = emptySet(),
    val toolLifecycle: ToolTurnSnapshot? = null,
    val turnTiming: TurnTiming? = null,
    // Local form values belong to this message version, never to a provider request.
    val inlineUiState: Map<String, String> = emptyMap(),
    /** Exact successful request boundary; references only, never memory text. */
    val passiveRecallUses: List<PassiveRecallUse> = emptyList(),
) {
    fun summaryAsText(maxLength: Int = Int.MAX_VALUE): String {
        val text = "[${role.name}]: " + parts.joinToString(separator = "\n") { part ->
            when (part) {
                is UIMessagePart.Text -> part.text
                else -> ""
            }
        }
        return if (text.length > maxLength) text.take(maxLength) + "..." else text
    }

    fun toText() = parts.joinToString(separator = "\n") { part ->
        when (part) {
            is UIMessagePart.Text -> part.text
            else -> ""
        }
    }

    /**
     * 只有 [UIMessagePart.Notice]，没有用户或模型说的话。
     * user 消息这样是运行时事件单独开了一轮，助手消息这样是取走通知后回复还没出来或失败了。
     */
    val isNoticeOnly: Boolean
        get() = parts.isNotEmpty() && parts.all { it is UIMessagePart.Notice }

    fun getTools() = parts.filterIsInstance<UIMessagePart.Tool>()

    /** A compact, grapheme-safe excerpt suitable for a persisted reply-reference snapshot. */
    fun replyPreview(
        partIndex: Int? = null,
        segmentIndex: Int? = null,
        mode: AssistantMessageBreakMode = AssistantMessageBreakMode.MODEL_AUTHORED,
        maxSegments: Int = MessageBreakConfig.DEFAULT_MAX_SEGMENTS,
        streaming: Boolean = false,
    ): String {
        if (segmentIndex != null) {
            return derivedMessageSegments(mode, streaming, maxSegments)
                .getOrNull(segmentIndex)
                ?.takeIf { partIndex == null || it.sourcePartIndex == partIndex }
                ?.text
                .orEmpty()
                .asReplyReferenceExcerpt()
        }
        val selected = partIndex?.let(parts::getOrNull)?.let(::listOf) ?: parts
        return selected.mapNotNull { part ->
            when (part) {
                is UIMessagePart.Text -> part.text.takeIf { it.isNotBlank() }
                is UIMessagePart.Image -> if (part.isSticker()) "表情包" else "图片"
                is UIMessagePart.Document -> part.fileName.ifBlank { "文件" }
                is UIMessagePart.Video -> "视频"
                is UIMessagePart.Audio -> "音频"
                else -> null
            }
        }.joinToString(separator = "\n").asReplyReferenceExcerpt()
    }

    fun isValidToUpload() = parts.any { part ->
        when (part) {
            is UIMessagePart.Text -> part.text.isNotBlank()
            is UIMessagePart.Image -> part.url.isNotBlank()
            is UIMessagePart.Video -> part.url.isNotBlank()
            is UIMessagePart.Audio -> part.url.isNotBlank()
            is UIMessagePart.Document -> part.url.isNotBlank()
            is UIMessagePart.Reasoning -> part.reasoning.isNotBlank()
            else -> true
        }
    }

    inline fun <reified P : UIMessagePart> hasPart(): Boolean {
        return parts.any {
            it is P
        }
    }

    fun hasBase64Part(): Boolean = parts.any {
        it is UIMessagePart.Image && it.url.startsWith("data:")
    }

    /**
     * 最后一次请求的 usage
     *
     * 没有 [lastUsage] 的旧消息退回用 [usage]：多步消息的 usage 是累计值，会比实际偏大。
     */
    fun lastRequestUsage(): TokenUsage? = lastUsage ?: usage

    /** 最后一次请求结束时的上下文占用（prompt + completion） */
    fun contextTokens(): Int? = lastRequestUsage()?.let { it.promptTokens + it.completionTokens }

    /**
     * 用快照还原出一个只用于展示名称和图标的 [Model]
     *
     * 仅在按 [modelId] 查不到模型时使用；其余字段都是默认值，不能拿它发起请求。
     */
    fun snapshotModel(): Model? {
        val id = modelId ?: return null
        val snapshot = modelSnapshot ?: return null
        return Model(modelId = snapshot.modelId, displayName = snapshot.displayName, id = id)
    }

    companion object {
        fun system(prompt: String) = UIMessage(
            role = MessageRole.SYSTEM,
            parts = listOf(UIMessagePart.Text(prompt))
        )

        fun user(prompt: String) = UIMessage(
            role = MessageRole.USER,
            parts = listOf(UIMessagePart.Text(prompt))
        )

        fun assistant(prompt: String) = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text(prompt))
        )
    }
}

val UIMessage.messageRevision: UIMessageAnnotation.MessageRevision?
    get() = annotations.filterIsInstance<UIMessageAnnotation.MessageRevision>().lastOrNull()

/** Apply a visible correction without changing message identity or pretending the historical model saw the corrected text. */
fun UIMessage.withDirectCorrection(
    correctedParts: List<UIMessagePart>,
    revisedAtEpochMillis: Long = System.currentTimeMillis(),
): UIMessage {
    val existing = messageRevision
    val revision = if (existing == null) {
        UIMessageAnnotation.MessageRevision(
            originalParts = parts,
            revisedAtEpochMillis = revisedAtEpochMillis,
        )
    } else {
        existing.copy(
            previousDisplayParts = existing.previousDisplayParts + listOf(parts),
            revisedAtEpochMillis = revisedAtEpochMillis,
        )
    }
    val keptAnnotations = annotations.filterNot { it is UIMessageAnnotation.MessageRevision }
    return copy(
        parts = correctedParts,
        annotations = keptAnnotations + revision,
    ).withStablePartIds()
}

/** Provider/context replay uses the pre-correction parts; the correction remains a UI/archive projection only. */
fun UIMessage.asModelHistoryVersion(): UIMessage {
    if (inlineUiState.isNotEmpty()) return copy(inlineUiState = emptyMap()).asModelHistoryVersion()
    val revision = messageRevision ?: return this
    return copy(
        parts = revision.originalParts,
        annotations = annotations.filterNot { it is UIMessageAnnotation.MessageRevision },
    )
}

val UIMessage.lifecycleState: MessageLifecycleState?
    get() = annotations.filterIsInstance<UIMessageAnnotation.MessageLifecycle>().lastOrNull()?.state

val UIMessage.isHiddenFromTimeline: Boolean
    get() = lifecycleState == MessageLifecycleState.HIDDEN

val UIMessage.isPermanentlyDeleted: Boolean
    get() = lifecycleState == MessageLifecycleState.DELETED

fun UIMessage.withLifecycleState(state: MessageLifecycleState?, hiddenByArchiveBatch: String? = null): UIMessage {
    val kept = annotations.filterNot { it is UIMessageAnnotation.MessageLifecycle }
    return copy(
        annotations = if (state ==
            null) {
            kept
        } else {
            kept + UIMessageAnnotation.MessageLifecycle(state, hiddenByArchiveBatch)
        },
    )
}

/**
 * Content-free permanent-delete tombstone. Stable message identity, role and timing remain so branches/references
 * keep their structure; user content, attachments, translation and embedded reference snapshots are removed.
 */
fun UIMessage.asPermanentDeleteTombstone(): UIMessage = copy(
    inlineUiState = emptyMap(),
    parts = emptyList(),
    annotations = listOf(UIMessageAnnotation.MessageLifecycle(MessageLifecycleState.DELETED)),
    translation = null,
)

fun List<UIMessage>.withoutPermanentlyDeleted(): List<UIMessage> = filterNot(UIMessage::isPermanentlyDeleted)

fun String.asReplyReferenceExcerpt(): String =
    replace(Regex("\\s+"), " ").trim().truncateGraphemes(
        maxGraphemes = MessageBreakConfig.REPLY_EXCERPT_MAX_GRAPHEMES,
        ellipsisCounts = MessageBreakConfig.REPLY_ELLIPSIS_COUNTS_TOWARD_LIMIT,
    )

private fun String.truncateGraphemes(maxGraphemes: Int, ellipsisCounts: Boolean): String {
    if (isEmpty() || maxGraphemes <= 0) return ""
    val iterator = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(this@truncateGraphemes) }
    val ends = mutableListOf<Int>()
    iterator.first()
    while (true) {
        val next = iterator.next()
        if (next == BreakIterator.DONE) break
        ends += next
    }
    if (ends.size <= maxGraphemes) return this
    val contentLimit = (maxGraphemes - if (ellipsisCounts) 1 else 0).coerceAtLeast(0)
    val end = ends.getOrElse(contentLimit - 1) { 0 }
    return substring(0, end).trimEnd() + "…"
}

/** Stable identity for one top-level part, including legacy messages that predate persisted IDs. */
fun UIMessage.partIdAt(index: Int): Uuid? = parts.getOrNull(index)?.let { part ->
    part.partId ?: stablePartId(id, index.toString())
}

/** Resolve a top-level part by identity without trusting a stale list index. */
fun UIMessage.partIndexOf(partId: Uuid): Int? = parts.indices.firstOrNull { index ->
    partIdAt(index) == partId
}

/**
 * Persist IDs for every part while preserving identities already written by a newer client.
 *
 * Legacy IDs are deterministic from message ID and structural path, so references remain valid even before the
 * migrated conversation is next saved. Tool outputs are included because they can later become first-class cards.
 */
fun UIMessage.withStablePartIds(): UIMessage {
    val identified = parts.mapIndexed { index, part ->
        part.withStablePartId(messageId = id, path = index.toString())
    }
    return if (identified == parts) this else copy(parts = identified)
}

/** New message branches must own new part identities instead of copying IDs from the source branch. */
fun List<UIMessagePart>.withoutPartIds(): List<UIMessagePart> = map { it.withoutPartId() }

private fun UIMessagePart.withStablePartId(messageId: Uuid, path: String): UIMessagePart {
    val identified = withPartId(partId ?: stablePartId(messageId, path))
    return if (identified is UIMessagePart.Tool) {
        identified.copy(
            output = identified.output.mapIndexed { index, part ->
                part.withStablePartId(messageId, "$path.output.$index")
            }
        )
    } else {
        identified
    }
}

private fun UIMessagePart.withoutPartId(): UIMessagePart {
    val cleared = withPartId(null)
    return if (cleared is UIMessagePart.Tool) {
        cleared.copy(output = cleared.output.map { it.withoutPartId() })
    } else {
        cleared
    }
}

private fun stablePartId(messageId: Uuid, path: String): Uuid = Uuid.parse(
    UUID.nameUUIDFromBytes(
        "infoset-part:$messageId:$path".toByteArray(StandardCharsets.UTF_8)
    ).toString()
)

@Serializable
data class ContextBlockSnapshot(
    val kind: String,
    val estimatedTokens: Int,
    val messageCount: Int,
    val source: String = "",
    val priority: Int = 0,
    val insertionOrder: Int = 0,
    val enabled: Boolean = true,
    val selectionReason: String = "",
    val tokenBudget: Int? = null,
    val items: List<ContextItemSnapshot> = emptyList(),
    val droppedCandidates: List<ContextDroppedItemSnapshot> = emptyList(),
    val resolutions: List<ContextResolutionSnapshot> = emptyList(),
)

@Serializable
data class ContextResolutionSnapshot(
    val status: String,
    val semanticKey: String,
    val source: ContextProvenanceSnapshot,
    val retainedSource: ContextProvenanceSnapshot,
    val reason: String,
    val savedTokens: Int,
    val retainedInRequest: Boolean,
)

@Serializable
data class ContextItemSnapshot(
    val id: String,
    val contentKind: String,
    val source: String,
    val estimatedTokens: Int,
    val priority: Int,
    val insertionOrder: Int,
    val enabled: Boolean,
    val selectionReason: String,
    val relevance: Float? = null,
    val providerTarget: String? = null,
    val provenance: ContextProvenanceSnapshot,
    val content: String = "",
    val slotId: String? = null,
    val insertionPoint: String? = null,
    val mappedRole: String? = null,
    val scope: String? = null,
    val depth: Int = 0,
    val cachePolicy: String = "FOLLOW_PROVIDER",
    val trimmedFromTokens: Int? = null,
)

@Serializable
data class ContextDroppedItemSnapshot(
    val id: String,
    val layer: String,
    val source: String,
    val estimatedTokens: Int,
    val relevance: Float? = null,
    val reason: String,
    val provenance: ContextProvenanceSnapshot,
)

@Serializable
data class ContextProvenanceSnapshot(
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

@Serializable
data class PassiveRecallUse(val traceId: String, val atomIds: List<String>, val partStart: Int)

/** Select only explicitly mapped atom items from an actual successful request. */
fun passiveRecallUses(blocks: List<ContextBlockSnapshot>, partStart: Int): List<PassiveRecallUse> =
    blocks.filter { it.enabled }.flatMap { it.items }.mapNotNull { item ->
        if (!item.enabled || item.providerTarget.isNullOrBlank() || item.provenance.sourceType != "memory_atom" ||
            item.source !in setOf("memory_atom_recall", "galaxy_ledger_recall")) return@mapNotNull null
        val atom = item.provenance.sourceId
        val trace = item.id.removePrefix("atomic:").removeSuffix(":$atom")
        if (item.id != "atomic:$trace:$atom" || trace.isBlank() || ':' in trace) return@mapNotNull null
        trace to atom
    }.groupBy({ it.first }, { it.second }).map { (trace, atoms) ->
        PassiveRecallUse(trace, atoms.distinct(), partStart)
    }

/** 按模型价格估算一次或多步请求的费用，单位为 micro USD。 */
fun TokenUsage.estimatedCostMicros(pricing: ModelPricing, officialExplicitCache: Boolean = false): Long? {
    val inputPrice = pricing.inputPerMillion ?: return null
    val cachedPrice = pricing.cachedInputPerMillion ?: inputPrice
    val cacheWritePrice = pricing.cacheWritePerMillion ?: inputPrice
    val outputPrice = pricing.outputPerMillion ?: return null
    val reasoningPrice = pricing.reasoningPerMillion ?: outputPrice
    val uncachedInput = (promptTokens - cachedTokens - cacheWriteTokens).coerceAtLeast(0)
    val visibleOutput = (completionTokens - reasoningTokens).coerceAtLeast(0)
    val longContext = pricing.longContextThreshold?.let { promptTokens > it } == true
    val inputMultiplier = if (longContext) pricing.longContextInputMultiplier else 1.0
    val outputMultiplier = if (longContext) pricing.longContextOutputMultiplier else 1.0
    val cacheWriteCost = if (officialExplicitCache) {
        val breakdown = cacheWriteTtlUsage?.takeIf { it.total == cacheWriteTokens }
        if (breakdown != null) breakdown.ttl30mTokens * inputPrice * 1.25 + breakdown.ttl12hTokens * inputPrice * 2.5
        // An aggregate-only receipt cannot establish the lifetime mix. Upper-bound estimate
        // protects the user's budget and deliberately does not claim invoice precision.
        else cacheWriteTokens * maxOf(cacheWritePrice, inputPrice * 2.5)
    } else cacheWriteTokens * cacheWritePrice
    val usd = (uncachedInput * inputPrice + cachedTokens * cachedPrice + cacheWriteCost) *
        inputMultiplier / 1_000_000.0 +
        (visibleOutput * outputPrice + reasoningTokens * reasoningPrice) * outputMultiplier / 1_000_000.0
    return (usd * 1_000_000.0).roundToLong()
}

/**
 * 消息上保存的模型名称快照, 对应 [Model.modelId] 与 [Model.displayName]
 */
@Serializable
data class ModelSnapshot(
    val modelId: String,
    val displayName: String,
)

/**
 * Durable identity evidence for one Provider request.
 *
 * [actualModel] is populated only when [actualModelEvidenceSource] names a Provider response field
 * (for example `response.model`). Request configuration, prompt text and assistant self-description
 * are deliberately absent from that evidence path.
 */
@Serializable
data class ModelCallEvidence(
    val providerId: String? = null,
    val providerName: String? = null,
    val configuredModel: String,
    val requestedModel: String,
    val actualModel: String? = null,
    val actualModelEvidenceSource: String? = null,
    val fallbackFrom: String? = null,
    val fallbackTo: String? = null,
    val fallbackReason: String? = null,
    val attemptId: String,
    val responseId: String? = null,
    val usage: TokenUsage? = null,
    val timestampEpochMillis: Long,
    /** Small allow-listed Provider evidence only; never stores the full response or prompt. */
    val providerEvidence: Map<String, String> = emptyMap(),
)

/**
 * 判断这个消息是否有有任何用户**可输入内容**
 *
 * 例如: 文本，图片, 文档
 */
fun List<UIMessagePart>.isEmptyInputMessage(): Boolean {
    if (this.isEmpty()) return true
    return this.all { message ->
        when (message) {
            is UIMessagePart.Text -> message.text.isBlank()
            is UIMessagePart.Image -> message.url.isBlank()
            is UIMessagePart.Document -> message.url.isBlank()
            is UIMessagePart.Video -> message.url.isBlank()
            is UIMessagePart.Audio -> message.url.isBlank()
            else -> true
        }
    }
}

/**
 * 判断这个消息在UI上是否显示任何内容
 */
fun List<UIMessagePart>.isEmptyUIMessage(): Boolean {
    if (this.isEmpty()) return true
    return this.all { message ->
        when (message) {
            is UIMessagePart.Text -> message.text.isBlank()
            is UIMessagePart.Image -> message.url.isBlank()
            is UIMessagePart.Document -> message.url.isBlank()
            is UIMessagePart.Reasoning -> message.reasoning.isBlank()
            is UIMessagePart.Video -> message.url.isBlank()
            is UIMessagePart.Audio -> message.url.isBlank()
            is UIMessagePart.Tool,
            is UIMessagePart.ServerTool,
            is UIMessagePart.Notice,
            -> false
            else -> true
        }
    }
}

/**
 * 截断后保留的消息条数占上限的比例
 *
 * 越小则截断点前进的步幅越大, 连续命中缓存的轮数越多, 但一次丢弃的上下文也越多
 */
private const val CONTEXT_KEEP_RATIO = 0.5f

/**
 * 截取实际发送给模型的上下文
 *
 * 先丢弃最后一个压缩检查点之前的消息(它们只保留给用户查看), 再按 [limit] 限制条数。
 * 检查点本身是被压缩历史的唯一来源, 始终保留, 条数限制只作用于它之后的消息。
 *
 * @param limit 触发截断的消息条数上限, 小于等于 0 表示不限制
 */
fun List<UIMessage>.limitContext(limit: Int): List<UIMessage> {
    val checkpointIndex = indexOfLast { it.isContextCheckpoint }
    if (checkpointIndex < 0) return limitMessageCount(limit)
    return listOf(this[checkpointIndex]) + subList(checkpointIndex + 1, size).limitMessageCount(limit)
}

/**
 * 按阶梯式(滞回)策略限制上下文消息数量
 *
 * 与每轮平移一条的滑动窗口不同, 截断点只在消息数越过 [limit] 时才前进一大步,
 * 在此之后的连续多轮里保持不动, 使请求前缀保持稳定, 从而命中提示词缓存。
 * 截断点仅由消息条数推导, 不需要额外持久化状态, 且对追加消息天然稳定。
 *
 * 保留的条数始终落在 `[limit * CONTEXT_KEEP_RATIO, limit)` 区间内。
 *
 * @param limit 触发截断的消息条数上限, 小于等于 0 表示不限制
 */
private fun List<UIMessage>.limitMessageCount(limit: Int): List<UIMessage> {
    if (limit <= 0 || this.size <= limit) return this

    // 截断后回落到的目标条数, 以及两次截断之间截断点前进的步幅
    // limit 为 1 时无法构造滞回(步幅至少为 1), 此时退化为逐条平移的滑动窗口
    val target = (limit * CONTEXT_KEEP_RATIO).roundToInt().coerceIn(1, limit)
    val stride = (limit - target).coerceAtLeast(1)

    // 每越过一级台阶, 截断点前进 stride 条; 台阶之内截断点不动
    // 上界兜底保证至少保留一条消息, 正常路径(limit >= 2)不会触发
    val startIndex = (((this.size - limit) / stride + 1) * stride).coerceAtMost(this.size - 1)

    return this.subList(alignContextStart(startIndex), this.size)
}

/**
 * 将截断起点回退到安全边界, 避免把 tool call 与其结果拆散, 或让上下文从半截的工具调用开始
 *
 * 只会向前(下标减小)调整, 因此不会破坏 [limitMessageCount] 保留条数的下界。
 * 调整只依赖 `[0, startIndex]` 区间内的消息, 这部分在追加新消息时不会变化, 结果因此保持稳定。
 */
private fun List<UIMessage>.alignContextStart(startIndex: Int): Int {
    var adjustedStartIndex = startIndex

    // 循环往前查找, 直到满足所有依赖条件
    var needsAdjustment = true
    val visitedIndices = mutableSetOf<Int>()

    while (needsAdjustment && adjustedStartIndex > 0) {
        needsAdjustment = false

        // 防止无限循环
        if (adjustedStartIndex in visitedIndices) break
        visitedIndices.add(adjustedStartIndex)

        val currentMessage = this[adjustedStartIndex]

        // 如果当前消息包含已执行的tool（有output），往前查找对应的tool call
        if (currentMessage.getTools().any { it.isExecuted }) {
            for (i in adjustedStartIndex - 1 downTo 0) {
                if (this[i].getTools().any { !it.isExecuted }) {
                    adjustedStartIndex = i
                    needsAdjustment = true
                    break
                }
            }
        }

        // 如果当前消息包含未执行的tool call，往前查找对应的用户消息
        if (currentMessage.getTools().any { !it.isExecuted }) {
            for (i in adjustedStartIndex - 1 downTo 0) {
                if (this[i].role == MessageRole.USER) {
                    adjustedStartIndex = i
                    needsAdjustment = true
                    break
                }
            }
        }
    }

    return adjustedStartIndex
}

/**
 * Sort message parts by type priority:
 * - Reasoning (-1): shown first
 * - Text, Tool, ServerTool, ToolCall, ToolResult, Search (0): middle
 * - Image, Video, Audio, Document (1): shown last
 *
 * WARNING: This function is intended for migration only.
 * Do not use for new messages as it may break the semantic order
 * when a message contains multiple Reasoning/Text parts.
 */
@Deprecated(
    message = "Only use for migration. May break semantic order for messages with multiple Reasoning/Text parts.",
    level = DeprecationLevel.WARNING
)
fun List<UIMessagePart>.toSortedMessageParts(): List<UIMessagePart> {
    // Skip sorting if multiple Reasoning or Text parts exist to preserve semantic order
    val reasoningCount = count { it is UIMessagePart.Reasoning }
    val textCount = count { it is UIMessagePart.Text }
    // Notice 的位置决定它在请求里插在哪, 排序会把它挪到推理之后
    if (reasoningCount > 1 || textCount > 1 || any { it is UIMessagePart.Notice }) {
        return this
    }
    return sortedBy { part ->
        when (part) {
            is UIMessagePart.Reasoning -> -1
            is UIMessagePart.Text -> 0
            is UIMessagePart.Tool -> 0
            is UIMessagePart.ServerTool -> 0
            is UIMessagePart.ToolCall -> 0
            is UIMessagePart.ToolResult -> 0
            is UIMessagePart.Search -> 0
            is UIMessagePart.Notice -> 0
            is UIMessagePart.Image -> 1
            is UIMessagePart.Video -> 1
            is UIMessagePart.Audio -> 1
            is UIMessagePart.Document -> 1
        }
    }
}

fun UIMessage.finishReasoning(): UIMessage {
    return copy(
        parts = parts.map { part ->
            when (part) {
                is UIMessagePart.Reasoning -> {
                    if (part.finishedAt == null) {
                        part.copy(
                            finishedAt = Clock.System.now()
                        )
                    } else {
                        part
                    }
                }

                else -> part
            }
        }
    )
}

fun UIMessage.finishPendingTools(
    transform: (UIMessagePart.Tool) -> UIMessagePart.Tool
): UIMessage {
    val updatedParts = parts.map { part ->
        if (part is UIMessagePart.Tool && !part.isExecuted) {
            transform(part)
        } else {
            part
        }
    }

    if (updatedParts == parts) {
        return this
    }

    return copy(
        parts = updatedParts,
        finishedAt = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    ).finishReasoning()
}

/**
 * Migrate legacy ToolCall parts to new Tool type within a single message.
 * This converts ToolCall parts to Tool parts with empty output.
 */
@Suppress("DEPRECATION")
private fun UIMessage.migrateToolParts(): UIMessage {
    val toolCalls = parts.filterIsInstance<UIMessagePart.ToolCall>()
    if (toolCalls.isEmpty()) {
        // Even if no ToolCall migration needed, ensure parts are sorted
        val sortedParts = parts.toSortedMessageParts()
        return if (sortedParts != parts) copy(parts = sortedParts) else this
    }

    val migratedParts = parts.map { part ->
        if (part is UIMessagePart.ToolCall) {
            UIMessagePart.Tool(
                toolCallId = part.toolCallId,
                toolName = part.toolName,
                input = part.arguments,
                output = emptyList(),
                approvalState = part.approvalState,
                metadata = part.metadata
            )
        } else {
            part
        }
    }
    return copy(parts = migratedParts.toSortedMessageParts())
}

/**
 * Migrate TOOL role messages into previous ASSISTANT messages by
 * merging ToolResult parts into corresponding Tool parts.
 * Returns the migrated list with TOOL messages removed.
 */
@Suppress("DEPRECATION")
fun List<UIMessage>.migrateToolMessages(): List<UIMessage> {
    val result = mutableListOf<UIMessage>()
    var i = 0

    while (i < size) {
        val message = this[i]

        // If this is a TOOL role message, merge its results into previous ASSISTANT message
        if (message.role == MessageRole.TOOL) {
            val toolResults = message.parts.filterIsInstance<UIMessagePart.ToolResult>()
            if (result.isNotEmpty() && result.last().role == MessageRole.ASSISTANT) {
                // Find the last ASSISTANT message and update its Tool parts with results
                val lastAssistant = result.removeAt(result.lastIndex)
                val updatedParts = lastAssistant.parts.map { part ->
                    if (part is UIMessagePart.Tool && !part.isExecuted) {
                        val matchingResult = toolResults.find { result -> result.toolCallId == part.toolCallId }
                        if (matchingResult != null) {
                            part.copy(
                                output = listOf(
                                    UIMessagePart.Text(
                                        json.encodeToString(matchingResult.content)
                                    )
                                )
                            )
                        } else {
                            part
                        }
                    } else if (part is UIMessagePart.ToolCall) {
                        // Also handle legacy ToolCall parts
                        val matchingResult = toolResults.find { result -> result.toolCallId == part.toolCallId }
                        if (matchingResult != null) {
                            UIMessagePart.Tool(
                                toolCallId = part.toolCallId,
                                toolName = part.toolName,
                                input = part.arguments,
                                output = listOf(
                                    UIMessagePart.Text(
                                        json.encodeToString(matchingResult.content)
                                    )
                                ),
                                approvalState = part.approvalState,
                                metadata = part.metadata
                            )
                        } else {
                            UIMessagePart.Tool(
                                toolCallId = part.toolCallId,
                                toolName = part.toolName,
                                input = part.arguments,
                                output = emptyList(),
                                approvalState = part.approvalState,
                                metadata = part.metadata
                            )
                        }
                    } else {
                        part
                    }
                }
                result.add(lastAssistant.copy(parts = updatedParts.toSortedMessageParts()))
            }
            // Skip the TOOL message (don't add it to result)
            i++
            continue
        }

        // For other messages, migrate their tool parts first
        result.add(message.migrateToolParts())
        i++
    }

    return result
}

/**
 * Migrate legacy TOOL role messages at the MessageNode level.
 * This handles the case where TOOL messages are stored in separate MessageNodes
 * by merging ToolResult parts into the previous ASSISTANT node's Tool parts.
 *
 * @param MessageNode A container holding one or more UIMessages for branching.
 * @return Migrated list with TOOL nodes removed and their results merged into ASSISTANT nodes.
 */
@Suppress("DEPRECATION")
fun <T> List<T>.migrateToolNodes(
    getMessages: (T) -> List<UIMessage>,
    setMessages: (T, List<UIMessage>) -> T
): List<T> {
    val result = mutableListOf<T>()
    var i = 0

    while (i < size) {
        val node = this[i]
        val messages = getMessages(node)

        // Check if this node contains TOOL role messages
        val isToolNode = messages.any { it.role == MessageRole.TOOL }

        if (isToolNode && result.isNotEmpty()) {
            // Find the previous ASSISTANT node
            val lastIndex = result.lastIndex
            val lastNode = result[lastIndex]
            val lastMessages = getMessages(lastNode)
            val isAssistantNode = lastMessages.any { it.role == MessageRole.ASSISTANT }

            if (isAssistantNode) {
                // Collect all ToolResults from the TOOL node
                val toolResults = messages.flatMap { msg ->
                    msg.parts.filterIsInstance<UIMessagePart.ToolResult>()
                }

                // Update the ASSISTANT node's messages by merging ToolResults
                val updatedMessages = lastMessages.map { assistantMsg ->
                    if (assistantMsg.role != MessageRole.ASSISTANT) return@map assistantMsg

                    val updatedParts = assistantMsg.parts.map { part ->
                        when (part) {
                            is UIMessagePart.Tool -> {
                                if (!part.isExecuted) {
                                    val matchingResult = toolResults.find { it.toolCallId == part.toolCallId }
                                    if (matchingResult != null) {
                                        part.copy(
                                            output = listOf(
                                                UIMessagePart.Text(
                                                    json.encodeToString(matchingResult.content)
                                                )
                                            )
                                        )
                                    } else {
                                        part
                                    }
                                } else {
                                    part
                                }
                            }

                            is UIMessagePart.ToolCall -> {
                                val matchingResult = toolResults.find { it.toolCallId == part.toolCallId }
                                if (matchingResult != null) {
                                    UIMessagePart.Tool(
                                        toolCallId = part.toolCallId,
                                        toolName = part.toolName,
                                        input = part.arguments,
                                        output = listOf(
                                            UIMessagePart.Text(
                                                json.encodeToString(matchingResult.content)
                                            )
                                        ),
                                        approvalState = part.approvalState,
                                        metadata = part.metadata
                                    )
                                } else {
                                    UIMessagePart.Tool(
                                        toolCallId = part.toolCallId,
                                        toolName = part.toolName,
                                        input = part.arguments,
                                        output = emptyList(),
                                        approvalState = part.approvalState,
                                        metadata = part.metadata
                                    )
                                }
                            }

                            else -> part
                        }
                    }
                    assistantMsg.copy(parts = updatedParts.toSortedMessageParts())
                }

                result[lastIndex] = setMessages(lastNode, updatedMessages)
                // Skip the TOOL node (don't add it to result)
                i++
                continue
            }
        }

        // For non-TOOL nodes, migrate their internal tool parts
        val migratedMessages = messages.migrateToolMessages()
        result.add(setMessages(node, migratedMessages))
        i++
    }

    return result
}

/** Local call-detail counters. No prompt text, tool payloads or approval events. */
@Serializable
data class TurnTiming(
    val modelWaitUs: Long = 0,
    val modelAttempts: Int = 0,
    val discoveryUs: Long = 0,
    val discoveries: Int = 0,
    val approvalMs: Long = 0,
    val approvalBatches: Int = 0,
    val awaitingSinceMs: Long? = null,
    val networkUs: Long = 0,
    val networkRequests: Int = 0,
    val compileUs: Long = 0,
    val compilations: Int = 0,
    val projectionReuses: Int = 0,
    val executeUs: Long = 0,
    val executions: Int = 0,
)
