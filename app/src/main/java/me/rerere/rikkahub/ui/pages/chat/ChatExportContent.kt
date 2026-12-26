package me.rerere.rikkahub.ui.pages.chat

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.ai.ui.MessageBreakConfig
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.derivedMessageSegments
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.vault.forOrdinaryExport
import me.rerere.rikkahub.ui.components.message.hiddenBubbleKeys
import me.rerere.rikkahub.utils.JsonInstantPretty
import kotlin.uuid.Uuid

/** Match the timeline's live substitution without changing source-window order. */
internal fun selectableChatNodes(
    archived: List<MessageNode>,
    live: List<MessageNode>,
    currentWindow: Uuid,
): List<MessageNode> {
    val latest = if (archived.isEmpty()) emptyMap() else live.associateBy { it.id }
    return (archived.asSequence() + live.asSequence())
        .distinctBy { it.id }
        .map { if (it.sourceConversationId == currentWindow) latest[it.id] ?: it else it }
        .filter { !it.currentMessage.isHiddenFromTimeline && !it.currentMessage.isPermanentlyDeleted }
        .toList()
}

data class ExportOptions(
    val includeReasoning: Boolean = false,
    val expandReasoning: Boolean = false,
    val includeToolCalls: Boolean = false,
    val breakMode: AssistantMessageBreakMode = AssistantMessageBreakMode.OFF,
    val maxSegments: Int = MessageBreakConfig.DEFAULT_MAX_SEGMENTS,
)

@Suppress("DEPRECATION")
private fun UIMessagePart.isToolPart() = this is UIMessagePart.Tool || this is UIMessagePart.ServerTool ||
    this is UIMessagePart.ToolCall || this is UIMessagePart.ToolResult || this is UIMessagePart.Search

/** Apply the original part's visibility before a redacted tool receipt can look like ordinary text. */
@Suppress("DEPRECATION")
internal fun List<UIMessage>.forChatExport(options: ExportOptions): List<UIMessage> = mapNotNull { source ->
    if (source.isHiddenFromTimeline || source.isPermanentlyDeleted ||
        (source.role == MessageRole.TOOL && !options.includeToolCalls)
    ) return@mapNotNull null

    val safe = source.forOrdinaryExport()
    val segments = if (safe.hiddenSegments.isNotEmpty() ||
        options.breakMode == AssistantMessageBreakMode.MODEL_AUTHORED
    ) {
        safe.derivedMessageSegments(options.breakMode, maxSegments = options.maxSegments)
    } else emptyList()
    val hidden = safe.hiddenBubbleKeys(segments)
    val byPart = segments.groupBy { it.sourcePartIndex }

    val visible = safe.parts.mapIndexedNotNull { index, part ->
        if (!options.includeToolCalls && source.parts[index].isToolPart()) return@mapIndexedNotNull null
        when (part) {
            is UIMessagePart.Notice -> null
            is UIMessagePart.Reasoning -> part.takeIf { options.includeReasoning && it.reasoning.isNotBlank() }
            is UIMessagePart.Text -> {
                val all = byPart[index].orEmpty()
                val shown = all.filterNot { it.index in hidden }
                // Auto bubbles are a view. Preserve original whitespace, fences and paragraph separators.
                val text = if (shown.size != all.size ||
                    (options.breakMode == AssistantMessageBreakMode.MODEL_AUTHORED &&
                        safe.role == MessageRole.ASSISTANT && MessageBreakConfig.TAG in part.text && all.isNotEmpty())
                ) shown.joinToString("\n\n") { it.text } else part.text
                if (text.isBlank()) null else part.copy(text = text)
            }
            is UIMessagePart.Tool -> part.copy(output = part.output.filterNot {
                it is UIMessagePart.Notice || (!options.includeReasoning && it is UIMessagePart.Reasoning)
            })
            // Imported legacy envelopes are not supported by the image renderer. Keep a safe label.
            is UIMessagePart.ToolCall -> UIMessagePart.Text("Tool · " + part.toolName)
            is UIMessagePart.ToolResult -> UIMessagePart.Text("Tool result · " + part.toolName)
            is UIMessagePart.Search -> UIMessagePart.Text("Search")
            else -> part
        }
    }
    if (visible.isEmpty()) null else safe.copy(parts = visible)
}

/** Text copy deliberately carries only the selected bodies, in transcript order. */
internal fun List<UIMessage>.clipboardMarkdown(): String =
    map { it.exportMarkdownBody() }.filter { it.isNotBlank() }.joinToString("\n\n")

internal fun UIMessage.exportMarkdownBody(imageData: ((UIMessagePart.Image) -> String?)? = null): String {
    fun reasoning(text: String) = text.lineSequence().joinToString("\n") { "> $it" }

    fun toolText(part: UIMessagePart.Tool) = buildString {
        appendLine("**Tool**: `${part.toolName}`")
        if (part.toolCallId.isNotBlank()) appendLine("- Call ID: `${part.toolCallId}`")
        appendLine("Input:")
        appendLine("```json")
        appendLine(JsonInstantPretty.encodeToString(part.inputAsJson()))
        append("```")
        if (part.output.isNotEmpty()) {
            append("\nOutput:")
            for (output in part.output) when (output) {
                is UIMessagePart.Text -> append("\n```text\n${output.text}\n```")
                is UIMessagePart.Reasoning -> append("\n" + reasoning(output.reasoning))
                is UIMessagePart.Image -> imageData?.invoke(output)?.let { append("\n![Tool Image]($it)") }
                is UIMessagePart.Document -> append("\n[Document: ${output.fileName}](${output.url})")
                is UIMessagePart.Video -> append("\n[Video](${output.url})")
                is UIMessagePart.Audio -> append("\n[Audio](${output.url})")
                else -> Unit
            }
        }
    }

    return parts.mapNotNull { part ->
        when (part) {
            is UIMessagePart.Text -> part.text
            is UIMessagePart.Image -> imageData?.invoke(part)?.let { "![Image]($it)" }
            is UIMessagePart.Reasoning -> reasoning(part.reasoning)
            is UIMessagePart.Tool -> toolText(part)
            is UIMessagePart.ServerTool -> "**Tool**: `${part.toolName}` · ${part.status}"
            else -> null
        }
    }.joinToString("\n\n")
}
