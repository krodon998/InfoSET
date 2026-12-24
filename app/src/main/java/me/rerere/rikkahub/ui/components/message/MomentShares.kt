package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.catch
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.rikkahub.data.db.dao.ChatMomentPreview
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.ui.hooks.ChatInputState
import org.koin.compose.koinInject

@Composable
internal fun PendingMomentShares(state: ChatInputState) {
    if (state.momentIds.isEmpty() && state.letterShares.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = 7.dp)
            .heightIn(max = 128.dp).verticalScroll(rememberScrollState()),
    ) {
        state.letterShares.keys.forEach { id ->
            key("letter:$id") {
                LetterShare(id, Modifier.fillMaxWidth().testTag("chat.pendingLetter.$id"),
                    editing = state.isEditing(), onRemove = { state.removeLetter(id) })
            }
        }
        state.momentIds.forEach { id ->
            key(id) {
                MomentShare(
                    id,
                    modifier = Modifier.fillMaxWidth().testTag("chat.pendingMoment.$id"),
                    editing = state.isEditing(),
                    onRemove = { state.removeMoment(id) },
                )
            }
        }
    }
}

@Composable
internal fun SentMomentShares(message: UIMessage) {
    if (message.role != MessageRole.USER || message.isPermanentlyDeleted) return
    val refs = message.annotations.filterIsInstance<UIMessageAnnotation.MomentReference>()
    val openLetter = LocalOpenChatLetter.current
    message.annotations.filterIsInstance<UIMessageAnnotation.LetterReference>()
        .distinctBy { it.letterId }.forEach { ref ->
            key("letter:${ref.letterId}") {
                LetterShare(ref.letterId, Modifier.testTag("chat.sentLetter.${ref.letterId}"),
                    onOpen = openLetter?.let { navigate -> { navigate(ref.letterId, message.id.toString()) } })
            }
        }
    val open = LocalOpenChatMoment.current
    refs.distinctBy { it.postId }.forEach { ref ->
        key(ref.postId) {
            MomentShare(
                ref.postId,
                modifier = Modifier.testTag("chat.sentMoment.${ref.postId}"),
                onOpen = open?.let { navigate -> { navigate(ref.postId, message.id.toString()) } },
            )
        }
    }
}

@Composable
private fun MomentShare(
    postId: String,
    modifier: Modifier,
    editing: Boolean = false,
    onOpen: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    val posts = koinInject<DynamicPostRepository>()
    val source by remember(posts, postId) {
        posts.observeChatMoment(postId).catch { emit(ChatMomentPreview("UNAVAILABLE", null)) }
    }.collectAsStateWithLifecycle(initialValue = null)
    val visible = source?.state == "AVAILABLE"
    val preview = when (source?.state) {
        null -> "正在读取动态…"
        "AVAILABLE" -> source?.body?.takeIf { it.isNotBlank() } ?: "附件动态"
        "DELETED" -> "动态已删除"
        else -> "动态暂不可用"
    }
    ChatReferenceBlock(
        heading = if (editing) "此刻 · 编辑结束后待发送" else "此刻",
        preview = preview,
        modifier = modifier,
        onClick = if (visible) onOpen else null,
        trailing = if (onRemove == null) null else {
            {
                IconButton(onClick = onRemove) {
                    Icon(HugeIcons.Cancel01, contentDescription = "移除此刻引用", modifier = Modifier.size(17.dp))
                }
            }
        },
    )
}

val LocalOpenChatLetter = androidx.compose.runtime.staticCompositionLocalOf<((String, String) -> Unit)?> { null }

@Composable
private fun LetterShare(
    id: String,
    modifier: Modifier,
    editing: Boolean = false,
    onOpen: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    val db = koinInject<me.rerere.rikkahub.data.db.AppDatabase>()
    val refs = koinInject<me.rerere.rikkahub.data.repository.ObjectReferenceRepository>()
    val context = androidx.compose.ui.platform.LocalContext.current
    val letter by remember(db, refs, id) {
        me.rerere.rikkahub.ui.pages.mailbox.chatMailboxReference(db, refs, id)
            .catch { emit(null) }
    }.collectAsStateWithLifecycle(initialValue = null)
    val visible = letter?.takeUnless { id in me.rerere.rikkahub.ui.pages.mailbox.MailTrash.ids(context) }
    ChatReferenceBlock(
        heading = if (editing) "信件 · 编辑结束后待发送" else "信件",
        preview = visible?.let { (it.title + "\n" + it.body.take(180)).trim() } ?: "信件暂不可用",
        modifier = modifier,
        onClick = if (visible != null) onOpen else null,
        trailing = onRemove?.let { remove ->
            { IconButton(onClick = remove) {
                Icon(HugeIcons.Cancel01, contentDescription = "移除信件引用", modifier = Modifier.size(17.dp))
            } }
        },
    )
}
