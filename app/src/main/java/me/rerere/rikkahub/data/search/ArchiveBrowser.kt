package me.rerere.rikkahub.data.search

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.partIdAt
import me.rerere.ai.ui.ArchiveTimePrecision
import me.rerere.rikkahub.data.archive.ArchiveMessageTarget
import me.rerere.rikkahub.data.archive.ArchiveProvenance
import me.rerere.rikkahub.data.archive.archiveProvenance
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.data.model.Conversation

enum class ArchiveBrowseKind {
    MESSAGE,
    IMAGE,
    VIDEO,
    FILE,
    LINK,
}

data class ArchiveBrowseResult(
    val kind: ArchiveBrowseKind,
    val conversationId: String,
    val nodeId: String,
    val messageId: String,
    val partId: String?,
    val title: String,
    val createdAt: LocalDateTime,
    val preview: String,
    val branchIndex: Int = 0,
    val branchCount: Int = 1,
    val selectedBranch: Boolean = true,
    val provenance: ArchiveProvenance,
    val target: ArchiveMessageTarget,
    val displayTime: String,
    val assistantId: String,
)

private val URL_REGEX = Regex("""https?://[^\s<>()\[\]{}]+""", RegexOption.IGNORE_CASE)

fun Conversation.projectArchive(
    kind: ArchiveBrowseKind,
    date: LocalDate? = null,
): List<ArchiveBrowseResult> = buildList {
    messageNodes.forEach { node ->
        node.messages.forEachIndexed messageLoop@ { branchIndex, raw ->
            if (raw.isPermanentlyDeleted || raw.role == MessageRole.TOOL) return@messageLoop
            val message = raw.forOrdinaryChat()
            if (date != null && message.createdAt.date != date) return@messageLoop
            when (kind) {
                ArchiveBrowseKind.MESSAGE -> add(
                    message.result(
                        conversation = this@projectArchive,
                        nodeId = node.id.toString(),
                        kind = kind,
                        partId = message.partIdAt(0)?.toString(),
                        preview = message.archivePreview(),
                        branchIndex = branchIndex,
                        branchCount = node.messages.size,
                        selectedBranch = node.selectIndex == branchIndex,
                    )
                )

                ArchiveBrowseKind.IMAGE -> message.parts.forEachIndexed { index, part ->
                    if (part is UIMessagePart.Image) {
                        add(
                            message.result(
                                this@projectArchive,
                                node.id.toString(),
                                kind,
                                message.partIdAt(index)?.toString(),
                                "图片 · ${part.url.substringAfterLast('/').takeIf { it.isNotBlank() } ?: "image"}",
                            branchIndex,
                                node.messages.size,
                                node.selectIndex == branchIndex,
                            )
                        )
                    }
                }

                ArchiveBrowseKind.VIDEO -> message.parts.forEachIndexed { index, part ->
                    if (part is UIMessagePart.Video) {
                        add(
                            message.result(
                                this@projectArchive,
                                node.id.toString(),
                                kind,
                                message.partIdAt(index)?.toString(),
                                "视频 · ${part.url.substringAfterLast('/').takeIf { it.isNotBlank() } ?: "video"}",
                            branchIndex,
                                node.messages.size,
                                node.selectIndex == branchIndex,
                            )
                        )
                    }
                }

                ArchiveBrowseKind.FILE -> message.parts.forEachIndexed { index, part ->
                    when (part) {
                        is UIMessagePart.Document -> add(
                            message.result(
                                this@projectArchive,
                                node.id.toString(),
                                kind,
                                message.partIdAt(index)?.toString(),
                                part.fileName,
                            branchIndex,
                                node.messages.size,
                                node.selectIndex == branchIndex,
                            )
                        )

                        is UIMessagePart.Audio -> add(
                            message.result(
                                this@projectArchive,
                                node.id.toString(),
                                kind,
                                message.partIdAt(index)?.toString(),
                                "音频 · ${part.url.substringAfterLast('/').takeIf { it.isNotBlank() } ?: "audio"}",
                            branchIndex,
                                node.messages.size,
                                node.selectIndex == branchIndex,
                            )
                        )

                        else -> Unit
                    }
                }

                ArchiveBrowseKind.LINK -> {
                    message.parts.forEachIndexed { index, part ->
                        if (part is UIMessagePart.Text) {
                            URL_REGEX.findAll(part.text).forEach { match ->
                                add(
                                    message.result(
                                        this@projectArchive,
                                        node.id.toString(),
                                        kind,
                                        message.partIdAt(index)?.toString(),
                                        match.value.trimEnd('.', ',', ';', '，', '。', '；'),
                                    branchIndex,
                                        node.messages.size,
                                        node.selectIndex == branchIndex,
                                    )
                                )
                            }
                        }
                    }
                    val citationPartId = message.parts.indexOfFirst { it is UIMessagePart.Text }
                        .takeIf { it >= 0 }
                        ?.let { message.partIdAt(it)?.toString() }
                        ?: message.partIdAt(0)?.toString()
                    message.annotations.filterIsInstance<UIMessageAnnotation.UrlCitation>().forEach { citation ->
                        add(
                            message.result(
                                this@projectArchive,
                                node.id.toString(),
                                kind,
                                citationPartId,
                                citation.url,
                            branchIndex,
                                node.messages.size,
                                node.selectIndex == branchIndex,
                            )
                        )
                    }
                }
            }
        }
    }
}.distinctBy { result ->
    listOf(result.conversationId, result.messageId, result.partId.orEmpty(), result.preview)
}.sortedWith(
    compareByDescending<ArchiveBrowseResult> { it.provenance.messageTimeEpochMillis != null }
        .thenByDescending { it.provenance.messageTimeEpochMillis ?: Long.MIN_VALUE }
        .thenByDescending { it.provenance.sourceOrder }
)

private fun UIMessage.result(
    conversation: Conversation,
    nodeId: String,
    kind: ArchiveBrowseKind,
    partId: String?,
    preview: String,
    branchIndex: Int,
    branchCount: Int,
    selectedBranch: Boolean,
) : ArchiveBrowseResult {
    val provenance = archiveProvenance(conversation.id.toString())
    return ArchiveBrowseResult(
    kind = kind,
    conversationId = conversation.id.toString(),
    nodeId = nodeId,
    messageId = id.toString(),
    partId = partId,
    title = conversation.title,
    assistantId = conversation.assistantId.toString(),
    createdAt = createdAt,
    preview = preview,
    branchIndex = branchIndex,
    branchCount = branchCount,
    selectedBranch = selectedBranch,
    provenance = provenance,
    target = ArchiveMessageTarget(
        provenance = provenance,
        localConversationId = conversation.id.toString(),
        localMessageId = id.toString(),
    ),
    displayTime = when (provenance.timePrecision) {
        ArchiveTimePrecision.EXACT -> createdAt.toString().replace('T', ' ')
        ArchiveTimePrecision.DATE -> provenance.sourceTime ?: createdAt.date.toString()
        ArchiveTimePrecision.RANGE -> provenance.sourceTime ?: "日期范围"
        ArchiveTimePrecision.WINDOW_ANCHOR -> "窗口起点 · " + provenance.sourceTime.orEmpty()
        ArchiveTimePrecision.UNKNOWN -> "time unknown"
    },
    )
}

private fun UIMessage.archivePreview(): String {
    val text = parts.filterIsInstance<UIMessagePart.Text>()
        .joinToString("\n") { it.text }
        .trim()
    if (text.isNotBlank()) return text.take(240)

    return when (val part = parts.firstOrNull()) {
        is UIMessagePart.Image -> "图片"
        is UIMessagePart.Video -> "视频"
        is UIMessagePart.Audio -> "音频"
        is UIMessagePart.Document -> part.fileName
        is UIMessagePart.Tool -> "工具 · ${part.toolName}"
        is UIMessagePart.Notice -> part.title
        else -> "(无文字内容)"
    }
}
