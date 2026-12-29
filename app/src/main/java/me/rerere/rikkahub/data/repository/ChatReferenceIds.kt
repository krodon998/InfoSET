package me.rerere.rikkahub.data.repository

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.lifecycleState

/** Decode only the expected namespace. The opaque ID may itself contain ':' or '/'. */
internal enum class ChatReferenceKind(val prefix: String) {
    LETTER("infoset.mailbox/letter/"),
    POST("infoset.now/post/"),
    BOOK("infoset.reading/item/"),
    DIARY("infoset.diary/segment/"),
    TASK("infoset.todo/task/"),
    EVENT("infoset.calendar/event/"),
    SOURCE("infoset.source/document/");

    fun id(raw: String): String {
        val value = raw.trim()
        require(!value.startsWith("infoset.") || value.startsWith(prefix)) { "wrong_reference_type" }
        val id = value.removePrefix(prefix)
        require(id.isNotBlank() && id == id.trim() && !id.startsWith("infoset.") &&
            id.none { it.isISOControl() }) { "invalid_reference" }
        return id
    }
}

/** A pasted string, an imported transcript or a model reply cannot share the user's letters. */
internal fun List<UIMessage>.sharedLetterIds(): Set<String> = buildSet {
    val history = this@sharedLetterIds
    val start = history.indexOfLast { it.isContextCheckpoint } + 1
    val segment = history.lastOrNull { it.role == MessageRole.USER && !it.isContextCheckpoint }?.contextSegmentId
    for (message in history.subList(start, history.size)) {
        if (segment != null && message.contextSegmentId != null && message.contextSegmentId != segment) continue
        if (message.role != MessageRole.USER || message.isSynthetic || message.developerInstruction ||
            message.lifecycleState != null || message.annotations.any { it is UIMessageAnnotation.ArchiveOrigin }
        ) continue
        for (ref in message.annotations.filterIsInstance<UIMessageAnnotation.LetterReference>()) {
            val id = runCatching { ChatReferenceKind.LETTER.id(ref.letterId) }.getOrNull() ?: continue
            add(id)
        }
    }
}
