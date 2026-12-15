package me.rerere.rikkahub.data.archive

import me.rerere.rikkahub.utils.toLocalDateTime
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart

/**
 * Stable origin metadata for one message in the future unified timeline.
 *
 * The archive layer keeps this separate from the mutable conversation UI so imported messages can
 * always be traced back to their source window, branch, model, and frontend.
 */
@Serializable
data class ArchiveProvenance(
    val source: String,
    val conversation: String,
    val messageTimeEpochMillis: Long?,
    val branch: String?,
    val model: String?,
    val frontend: String,
    val sourceMessageId: String?,
    val sourceOrder: Long,
    val sourceNodeId: String? = null,
    val sourceParentNodeId: String? = null,
    val sourceChildNodeIds: List<String> = emptyList(),
    val sourceBranchIds: List<String> = emptyList(),
    val timePrecision: ArchiveTimePrecision = if (messageTimeEpochMillis == null) {
        ArchiveTimePrecision.UNKNOWN
    } else {
        ArchiveTimePrecision.EXACT
    },
    val sourceTime: String? = null,
)

/** A stable target used when the unified timeline opens the original conversation. */
@Serializable
data class ArchiveMessageTarget(
    val provenance: ArchiveProvenance,
    val localConversationId: String?,
    val localMessageId: String?,
)

val UIMessage.archiveOrigin: UIMessageAnnotation.ArchiveOrigin?
    get() = annotations.filterIsInstance<UIMessageAnnotation.ArchiveOrigin>().lastOrNull()

/**
 * C 端精选原文用 Markdown blockquote 包住每条消息正文。这个 '>' 是归档容器，不属于原消息。
 * 只在整段所有非空行都带容器前缀时剥掉一层；真正的嵌套引用（'> > 原文'）会保留成 '> 原文'。
 */
internal fun unwrapGitHubArchiveQuoteEnvelope(text: String): String {
    val normalized = text.replace("\r\n", "\n")
    val lines = normalized.split('\n')
    val nonBlank = lines.filter(String::isNotBlank)
    if (nonBlank.isEmpty() || nonBlank.any { !it.startsWith(">") }) return text
    return lines.joinToString("\n") { line ->
        when {
            line == ">" -> ""
            line.startsWith("> ") -> line.drop(2)
            line.startsWith(">") -> line.drop(1)
            else -> line
        }
    }
}

/**
 * Backward-compatible projection for C 端 GitHub archive rows imported before the envelope fix.
 * Stored provenance/raw archive stays untouched; UI and model history see the original message body.
 */
fun UIMessage.normalizeGitHubArchiveMarkdownEnvelope(): UIMessage {
    val origin = archiveOrigin ?: return this
    if (origin.source != "github" || origin.frontend != "DeepSeek") return this
    val normalizedParts = parts.map { part ->
        if (part is UIMessagePart.Text) {
            val text = unwrapGitHubArchiveQuoteEnvelope(part.text)
            if (text == part.text) part else part.copy(text = text)
        } else {
            part
        }
    }
    return if (normalizedParts == parts) this else copy(parts = normalizedParts)
}


private val CHATGPT_URL_DISPLAY_TOKEN =
    Regex("""url([^]+)([^]+)""")
private val CHATGPT_INTERNAL_DISPLAY_TOKEN =
    Regex("""(?:memcite|cite|filecite|filenavlist|entity|image_group|navlist|video|product|products|genui)(?:[^]*)?""")

private val CHATGPT_PLAIN_CJK = Regex("""[\u3400-\u9FFF\uF900-\uFAFF]""")
private val CHATGPT_MARKDOWN_LINE = Regex("""^\s*(?:[-*+]\s|\d+[.)]\s|#{1,6}\s|>|[~`]{3}|\|)""")

private fun collapseChatGptShortProseWraps(text: String): String {
    // ChatGPT 导出里会混入渲染器的软换行。它们看起来像真实换段，实际只是旧客户端按宽度折行。
    // 真正的空行段落、Markdown 行和 URL 保留原样。
    if (text.length > 320 || "\n" !in text || "\n\n" in text || "://" in text) return text
    val lines = text.split('\n')
    if (lines.size !in 2..12 ||
        lines.any(String::isBlank) ||
        lines.any(CHATGPT_MARKDOWN_LINE::containsMatchIn) ||
        lines.any { !CHATGPT_PLAIN_CJK.containsMatchIn(it) }
    ) return text
    return lines.joinToString("")
}

internal fun cleanChatGptDisplayText(text: String): String {
    val withUrls = CHATGPT_URL_DISPLAY_TOKEN.replace(text) { match ->
        val label = match.groupValues[1].trim()
        val target = match.groupValues[2].trim()
        when {
            target.startsWith("https://") || target.startsWith("http://") ->
                if (label == target) target else "[$label]($target)"
            else -> label
        }
    }
    val cleaned = CHATGPT_INTERNAL_DISPLAY_TOKEN.replace(withUrls, "")
        .replace(Regex("[ \\t]+\\n"), "\n")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trimEnd()
    return collapseChatGptShortProseWraps(cleaned)
}

/**
 * ChatGPT export text can contain renderer-only citation/memory tokens. Keep the stored source
 * byte-for-byte intact and project a clean display/model-history view so already imported archives
 * benefit immediately without re-importing.
 */
fun UIMessage.normalizeChatGptDisplayArtifacts(): UIMessage {
    val origin = archiveOrigin ?: return this
    if (origin.source != "chatgpt" || origin.frontend != "ChatGPT") return this
    val normalizedParts = parts.map { part ->
        if (part is UIMessagePart.Text) {
            val text = cleanChatGptDisplayText(part.text)
            if (text == part.text) part else part.copy(text = text)
        } else {
            part
        }
    }
    return if (normalizedParts == parts) this else copy(parts = normalizedParts)
}

fun UIMessage.archiveProvenance(localConversationId: String): ArchiveProvenance {
    val origin = archiveOrigin
    return if (origin == null) {
        ArchiveProvenance(
            source = "infoset",
            conversation = localConversationId,
            messageTimeEpochMillis = createdAt.toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds(),
            branch = null,
            model = modelSnapshot?.displayName,
            frontend = "InfoSET",
            sourceMessageId = id.toString(),
            sourceOrder = 0,
            timePrecision = ArchiveTimePrecision.EXACT,
            sourceTime = createdAt.toString(),
        )
    } else {
        ArchiveProvenance(
            source = origin.source,
            conversation = origin.sourceConversationId,
            messageTimeEpochMillis = origin.sourceTimeEpochMillis,
            branch = origin.sourceBranchIds.singleOrNull(),
            model = origin.model,
            frontend = origin.frontend,
            sourceMessageId = origin.sourceMessageId,
            sourceOrder = origin.sourceOrder,
            sourceNodeId = origin.sourceNodeId,
            sourceParentNodeId = origin.sourceParentNodeId,
            sourceChildNodeIds = origin.sourceChildNodeIds,
            sourceBranchIds = origin.sourceBranchIds,
            timePrecision = origin.sourceTimePrecision,
            sourceTime = origin.sourceTime,
        )
    }
}

fun ArchiveProvenance.displayTime(): String = when (timePrecision) {
    ArchiveTimePrecision.EXACT -> messageTimeEpochMillis?.let { Instant.ofEpochMilli(it).toLocalDateTime() }
    ArchiveTimePrecision.DATE, ArchiveTimePrecision.RANGE -> sourceTime
    ArchiveTimePrecision.WINDOW_ANCHOR -> sourceTime?.let { "窗口起点 · $it" }
    ArchiveTimePrecision.UNKNOWN -> null
} ?: "原文未标时间"


/** A relocation must not leave a known source-graph edge across two local windows.
 * Node identities are scoped to the original source and conversation, never to the file path. */
internal fun requireArchiveRelocationClosed(
    moved: List<UIMessageAnnotation.ArchiveOrigin>,
    remaining: List<UIMessageAnnotation.ArchiveOrigin>,
) {
    fun UIMessageAnnotation.ArchiveOrigin.key(node: String = sourceNodeId) =
        Triple(source, sourceConversationId, node)
    val selected = moved.mapTo(hashSetOf()) { it.key() }
    val retained = remaining.mapTo(hashSetOf()) { it.key() }
    require(selected.intersect(retained).isEmpty()) { "Source node spans the relocation boundary" }
    require(moved.all { origin ->
        (origin.sourceParentNodeId?.let { origin.key(it) in selected } ?: true) &&
            origin.sourceChildNodeIds.none { origin.key(it) in retained }
    }) { "Relocation must include the connected source nodes" }
    require(remaining.none { origin ->
        origin.sourceParentNodeId?.let { origin.key(it) in selected } == true ||
            origin.sourceChildNodeIds.any { origin.key(it) in selected }
    }) { "Relocation would strand a source graph edge" }
}
