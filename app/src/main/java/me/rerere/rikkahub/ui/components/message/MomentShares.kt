package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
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
        state.letterShares.forEach { (id, text) ->
            key("letter:$id") {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .78f),
                    shape = MaterialTheme.shapes.large,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(start = 14.dp, top = 8.dp, bottom = 8.dp)) {
                            Text(text.substringBefore('\n'), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall)
                            Text(if (state.isEditing()) "编辑结束后附上信件全文" else "发送时附上信件全文",
                                style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { state.removeLetter(id) }) {
                            Icon(HugeIcons.Cancel01, "移除信件", modifier = Modifier.size(18.dp))
                        }
                    }
                }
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
    if (refs.isEmpty()) return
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
