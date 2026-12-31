package me.rerere.rikkahub.data.ai

import kotlin.uuid.Uuid
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.withStablePartIds

/**
 * Memory only, owned by a ChatTurnContext. Keep the untransformed projection: permissions,
 * attachments and post visibility are still resolved at request time. No approval message.
 */
internal class ApprovalContinuation<P> {
    private data class Frame<P>(
        val key: Any,
        val prefix: List<UIMessage>,
        val assistant: Uuid?,
        val projected: List<UIMessage>,
        val params: P,
    )

    private var frame: Frame<P>? = null

    fun retain(key: Any, history: List<UIMessage>, projected: List<UIMessage>, params: P) {
        val tail = history.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }
        frame =
            Frame(
                key,
                if (tail == null) history else history.dropLast(1),
                tail?.id,
                projected,
                params,
            )
    }

    fun resume(key: Any, history: List<UIMessage>, approved: Uuid): Pair<List<UIMessage>, P>? {
        val old = frame ?: return null
        val result = history.lastOrNull() ?: return null
        if (
            old.key != key ||
                result.id != approved ||
                result.role != MessageRole.ASSISTANT ||
                (old.assistant != null && old.assistant != result.id) ||
                result.getTools().none { it.isExecuted } ||
                result.getTools().any { !it.isExecuted } ||
                history.size != old.prefix.size + 1 ||
                old.prefix.indices.any { index ->
                    val before = old.prefix[index]
                    val now = history[index]
                    // A durable write may assign IDs between compilation and an approval click.
                    before != now && before.withStablePartIds() != now.withStablePartIds()
                }
        )
            return null
        val projected =
            old.projected.filterNot { it.role == MessageRole.ASSISTANT && it.id == result.id } +
                result.copy(developerInstruction = false).projectToolResults()
        frame = old.copy(assistant = result.id, projected = projected)
        return projected to old.params
    }
}
