package me.rerere.rikkahub.data.model

import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.partIndexOf
import me.rerere.ai.ui.withStablePartIds
import me.rerere.ai.ui.isPermanentlyDeleted
import kotlin.uuid.Uuid

private val forkTitleSuffixRegex = Regex("""\((\d+)\)$""")

internal fun forkConversationTitle(sourceTitle: String, existingTitles: Set<String>): String {
    // 源标题已带 (N) 后缀时递增序号，避免多次 fork 后叠加成 xxx(1)(1)(1)
    val suffix = forkTitleSuffixRegex.find(sourceTitle)
    val baseTitle = suffix?.let { sourceTitle.removeRange(it.range) } ?: sourceTitle
    val start = suffix?.groupValues?.get(1)?.toIntOrNull()?.plus(1) ?: 1
    return generateSequence(start) { it + 1 }
        .map { "$baseTitle($it)" }
        .first { it !in existingTitles }
}

/**
 * 从开头复制到 [messageId] 所在的节点（含），得到一个新会话；没有这条消息时返回 null。
 *
 * 继承助手、系统提示词、提示词注入、会话配置、工作目录和文件夹，标题在 [existingTitles] 中顺延编号。
 * 节点换新 id；本地附件经 [copyFile] 复制一份，两个会话之后各删各的文件，互不影响。
 */
internal fun Conversation.fork(
    messageId: Uuid,
    existingTitles: Set<String>,
    throughPartId: Uuid? = null,
    beforeMessage: Boolean = false,
    newTitle: String = forkConversationTitle(title, existingTitles),
    copyFile: (url: String) -> String,
): Conversation? {
    val nodeIndex = messageNodes.indexOfFirst { node -> node.messages.any { it.id == messageId } }
    if (nodeIndex == -1) return null
    val targetNode = messageNodes[nodeIndex]
    val targetMessage = targetNode.messages.first { it.id == messageId }
    val targetPartIndex = throughPartId?.let { partId ->
        targetMessage.partIndexOf(partId) ?: return null
    }
    val forkNodeId = Uuid.random()
    val childId = Uuid.random()
    val kept = messageNodes.take(if (beforeMessage) nodeIndex else nodeIndex + 1)
    val anchorIndex = if (beforeMessage) kept.indexOfLast {
        !it.currentMessage.isHiddenFromTimeline && !it.currentMessage.isPermanentlyDeleted
    } else nodeIndex
    return Conversation(
        id = childId,
        assistantId = assistantId,
        title = newTitle,
        messageNodes = kept.mapIndexed { index, node ->
            if (index == nodeIndex && targetPartIndex != null) {
                val retained = targetMessage.copy(
                    parts = targetMessage.parts.take(targetPartIndex + 1).map { it.mapLocalFileUrls(copyFile) },
                )
                val stable = retained.withStablePartIds()
                val retainedPartIds = stable.parts.mapNotNullTo(HashSet()) { it.partId }
                node.copy(
                    id = forkNodeId,
                    messages = listOf(stable),
                    selectIndex = 0,
                    reactions = node.reactions.filter {
                        it.messageId == retained.id && it.partId?.let(retainedPartIds::contains) != false
                    },
                )
            } else {
                node.copy(
                    id = if (index == anchorIndex) forkNodeId else Uuid.random(),
                    messages = node.messages.map { message ->
                        message.copy(parts = message.parts.map { it.mapLocalFileUrls(copyFile) })
                    },
                )
            }
        },
        customSystemPrompt = customSystemPrompt,
        modeInjectionIds = modeInjectionIds,
        lorebookIds = lorebookIds,
        config = config?.copy(branchJoin = null, forkOrigin = ConversationForkOrigin(id, targetNode.id, if (anchorIndex < 0) childId else forkNodeId, if (beforeMessage) null else throughPartId)),
        workspaceCwd = workspaceCwd,
        folderId = folderId,
    )
}
