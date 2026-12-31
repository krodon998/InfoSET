package me.rerere.rikkahub.ui.pages.chat

import android.content.ClipData
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.NodeFavoriteTarget
import me.rerere.rikkahub.data.model.favoriteMessage
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.ToastType
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

internal enum class HitAction { Copy, Favorite }

/** A result identifies a message version, independently of how many of its parts matched. */
internal data class MessageHit(val window: String, val node: String, val version: String?) {
    fun resolve(source: MessageNode, options: ExportOptions): MessageNode? {
        if (source.id.toString() != node) return null
        val message = source.messages.favoriteMessage(source.selectIndex, version?.let { Uuid.parse(it) }) ?: return null
        val visible = listOf(message).forChatExport(options).singleOrNull() ?: return null
        return source.copy(messages = listOf(visible), selectIndex = 0)
    }
}

internal fun List<MessageHit>.actionTargets(action: HitAction) =
    if (action == HitAction.Favorite) distinctBy { it.window to it.node } else distinct()

@Composable
internal fun rememberMessageHitAction(): (List<MessageHit>, HitAction, () -> Unit) -> Unit {
    val conversations = koinInject<ConversationRepository>()
    val favorites = koinInject<FavoriteRepository>()
    val chat = koinInject<ChatService>()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val display = LocalSettings.current.displaySetting
    var busy by remember { mutableStateOf(false) }
    return { hits, action, complete ->
        if (!busy && hits.isNotEmpty()) {
            busy = true
            scope.launch {
                val saving = action == HitAction.Favorite
                var count = 0
                try {
                    val targets = hits.actionTargets(action)
                    val body = withContext(Dispatchers.Default) {
                        val options = ExportOptions(
                            breakMode = display.assistantMessageBreakMode,
                            maxSegments = display.messageBreakMaxSegments,
                        )
                        val text = mutableListOf<String>()
                        for (hit in targets) {
                            val source = conversations.exactNode(hit.window, hit.node) ?: continue
                            val node = hit.resolve(source, options) ?: continue
                            if (saving) {
                                val title = conversations.readerTitle(hit.window) ?: continue
                                val owner = Uuid.parse(hit.window)
                                favorites.addNodeFavorite(
                                    NodeFavoriteTarget(owner, title, node.id, node, node.currentMessage.id)
                                )
                                chat.setNodeFavorite(owner, node.id, true)
                            } else {
                                val markdown = node.messages.clipboardMarkdown()
                                if (markdown.isBlank()) continue
                                text += markdown
                            }
                            count++
                        }
                        text.joinToString("\n\n")
                    }
                    if (count == 0) {
                        toaster.show(if (saving) "消息已不可用" else "没有可复制的正文", type = ToastType.Error)
                    } else {
                        if (!saving) context.copyChatExport(ClipData.newPlainText("Markdown", body))
                        complete()
                        val label = if (saving) "已收藏" else "已复制"
                        val unit = if (saving && targets.size < hits.size) "条（同一条消息的多个版本只收藏列表中第一版）" else "条"
                        val skipped = if (count < targets.size) "，跳过 " + (targets.size - count) + " 条" else ""
                        toaster.show(label + " " + count + " " + unit + skipped)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    toaster.show(if (saving) "收藏中断，已处理 " + count + " 条" else "复制失败，请分批重试", type = ToastType.Error)
                } finally {
                    busy = false
                }
            }
        }
    }
}
