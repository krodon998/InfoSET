package me.rerere.rikkahub.data.ai.transformers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.db.dao.ChatMomentPreview
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.InfoSetObjectTypes
import me.rerere.rikkahub.data.repository.ObjectRef

/** Resolve only the selected public excerpt at request time, never the media or private discussion. */
internal class MomentReferenceTransformer(private val posts: DynamicPostRepository) : InputMessageTransformer {
    override suspend fun transform(ctx: TransformerContext, messages: List<UIMessage>): List<UIMessage> =
        projectMomentReferences(messages) { id -> posts.observeChatMoment(id).first() }
}

internal suspend fun projectMomentReferences(
    messages: List<UIMessage>,
    resolve: suspend (String) -> ChatMomentPreview,
): List<UIMessage> {
    val quotes = mutableMapOf<String, UIMessagePart.Text>()
    return messages.map { message ->
        if (message.role != MessageRole.USER || message.isPermanentlyDeleted ||
            message.isSynthetic || message.developerInstruction
        ) return@map message
        val refs = message.annotations.filterIsInstance<UIMessageAnnotation.MomentReference>()
            .map { it.postId }.filter { it.isNotBlank() }.distinct()
        val letters = message.annotations.filterIsInstance<UIMessageAnnotation.LetterReference>()
            .map { it.letterId }.filter { it.isNotBlank() }.distinct()
        if (refs.isEmpty() && letters.isEmpty()) return@map message
        val parts = refs.map { id ->
            quotes.getOrPut(id) {
                val source = try {
                    resolve(id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                val excerpt = when (source?.state) {
                    "AVAILABLE" -> source.body?.takeIf { it.isNotBlank() } ?: "附件动态"
                    "DELETED" -> "动态已删除"
                    else -> "动态暂不可用"
                }
                val ref = ObjectRef(InfoSetObjectTypes.NOW_APP, InfoSetObjectTypes.NOW_POST, id)
                val label = JsonPrimitive(ref.stableKey).toString().replace("]", "\\u005d")
                UIMessagePart.Text(
                    "[quoted: object=$label]\n" + excerpt.replace("[/quoted]", "\\[/quoted]") + "\n[/quoted]",
                )
            }
        }
        val letterPointers = letters.map { id ->
            val ref = ObjectRef(InfoSetObjectTypes.MAILBOX_APP, InfoSetObjectTypes.MAILBOX_LETTER, id)
            val label = JsonPrimitive(ref.stableKey).toString().replace("]", "\\u005d")
            UIMessagePart.Text("[quoted: object=$label]\n信件引用（正文未附上；按既有信箱权限按需查询）\n[/quoted]")
        }
        message.copy(parts = parts + letterPointers + message.parts)
    }
}
