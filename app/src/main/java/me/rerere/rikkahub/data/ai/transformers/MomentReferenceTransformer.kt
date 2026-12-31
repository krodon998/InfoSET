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
import me.rerere.rikkahub.data.repository.sourceRefOrNull

/** Resolve availability at request time. Share pointers, not source prose or media. */
internal class MomentReferenceTransformer(
    private val posts: DynamicPostRepository,
    private val objects: me.rerere.rikkahub.data.repository.ObjectReferenceRepository? = null,
    private val books: me.rerere.rikkahub.data.repository.ReadingRepository? = null,
) : InputMessageTransformer {
    override suspend fun transform(ctx: TransformerContext, messages: List<UIMessage>): List<UIMessage> =
        projectMomentReferences(messages, resolveSharedObject = { share ->
            val refs = objects
            val reading = books
            refs != null && reading != null &&
                me.rerere.rikkahub.data.repository.resolveChatObjectShare(share, refs, reading, ctx.assistant.id.toString()) != null
        }) { id -> posts.observeChatMoment(id).first() }
}

internal suspend fun projectMomentReferences(
    messages: List<UIMessage>,
    resolveSharedObject: suspend (UIMessageAnnotation.ChatObjectReference) -> Boolean = { false },
    resolve: suspend (String) -> ChatMomentPreview,
): List<UIMessage> {
    val quotes = mutableMapOf<String, UIMessagePart.Text>()
    val objectPointers = mutableMapOf<UIMessageAnnotation.ChatObjectReference, UIMessagePart.Text>()
    return messages.map { message ->
        if (message.role != MessageRole.USER || message.isPermanentlyDeleted ||
            message.isSynthetic || message.developerInstruction
        ) return@map message
        val refs = message.annotations.filterIsInstance<UIMessageAnnotation.MomentReference>()
            .map { it.postId }.filter { it.isNotBlank() }.distinct()
        val letters = message.annotations.filterIsInstance<UIMessageAnnotation.LetterReference>()
            .map { it.letterId }.filter { it.isNotBlank() }.distinct()
        val objects = message.annotations.filterIsInstance<UIMessageAnnotation.ChatObjectReference>().distinct()
        if (refs.isEmpty() && letters.isEmpty() && objects.isEmpty()) return@map message
        val parts = refs.map { id ->
            quotes.getOrPut(id) {
                val source = try {
                    resolve(id)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                when (source?.state) {
                    "AVAILABLE" -> {
                        val ref = ObjectRef(InfoSetObjectTypes.NOW_APP, InfoSetObjectTypes.NOW_POST, id)
                        val label = JsonPrimitive(ref.stableKey).toString().replace("]", "\\u005d")
                        UIMessagePart.Text("[quoted: object=$label]\n此刻引用（正文未附上；按需调用 infoset_now_manage，action=read，post_id 传完整 object）\n[/quoted]")
                    }
                    "DELETED" -> UIMessagePart.Text("[quoted]\n动态已删除\n[/quoted]")
                    else -> UIMessagePart.Text("[quoted]\n动态暂不可用\n[/quoted]")
                }
            }
        }
        val letterPointers = letters.map { id ->
            val ref = ObjectRef(InfoSetObjectTypes.MAILBOX_APP, InfoSetObjectTypes.MAILBOX_LETTER, id)
            val label = JsonPrimitive(ref.stableKey).toString().replace("]", "\\u005d")
            UIMessagePart.Text("[quoted: object=$label]\n信件引用（正文未附上；按需调用 mailbox_open_letter，letter_id 传完整 object，保留前缀。收件人调用会拆开已到期的来信）\n[/quoted]")
        }
        val otherPointers = objects.map { share -> objectPointers.getOrPut(share) {
            val ref = share.sourceRefOrNull()
            val available = ref != null && try {
                resolveSharedObject(share)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (available && ref != null) {
                val label = JsonPrimitive(ref.stableKey).toString().replace("]", "\\u005d")
                val guide = if (share.kind == "reading_item")
                    "书籍引用，document_version=${share.documentVersion}（正文未附上；按需调用 infoset_reading，action=read_original，item_id 传完整 object，带上此版本）"
                else "共享日记引用（正文未附上；按需调用 infoset_diary，action=read，segmentId 传完整 object）"
                UIMessagePart.Text("[quoted: object=$label]\n$guide\n[/quoted]")
            } else UIMessagePart.Text("[quoted]\n引用原件暂不可用\n[/quoted]")
        } }
        message.copy(parts = parts + letterPointers + otherPointers + message.parts)
    }
}
