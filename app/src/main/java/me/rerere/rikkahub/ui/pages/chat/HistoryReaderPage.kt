package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Search01
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.partIdAt
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.archive.archiveOrigin
import me.rerere.rikkahub.data.archive.archiveProvenance
import me.rerere.rikkahub.data.archive.displayTime
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.richtext.MarkdownBlock
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.toLocalDate
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
private fun ReaderBar(title: String, onSearch: (() -> Unit)? = null) {
    val nav = LocalNavController.current
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { BackButton() },
        actions = {
            if (nav.backStackSnapshot().any { it is Screen.Chat }) {
                TextButton(onClick = nav::returnToCurrentChat) { Text("回到当前聊天") }
            }
            if (onSearch != null) IconButton(onClick = onSearch) {
                Icon(HugeIcons.Search01, contentDescription = "搜索消息")
            }
        },
        colors = CustomColors.topBarColors,
    )
}

@Composable
fun WindowPreviewPage(assistantId: String) {
    val repository = koinInject<ConversationRepository>()
    val nav = LocalNavController.current
    val windows by remember(assistantId) {
        repository.getConversationsOfAssistant(Uuid.parse(assistantId))
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    Scaffold(topBar = { ReaderBar("查看所有窗口", onSearch = { nav.navigate(Screen.MessageSearch) }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp)) {
            if (windows.isEmpty()) item { Text("暂无聊天窗口") }
            items(windows, key = { it.id.toString() }) { window ->
                val title = window.title.ifBlank { "未命名窗口" }
                Surface(onClick = { nav.navigate(Screen.HistoryReader(window.id.toString(), title)) }) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        if (window.createAt != java.time.Instant.EPOCH) {
                            Text(window.createAt.toLocalDate(), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HistoryReaderPage(route: Screen.HistoryReader) {
    val repository = koinInject<ConversationRepository>()
    val offset by produceState<Int?>(null, route) {
        value = route.nodeId?.let { repository.readerOffset(route.conversationId, it) } ?: 0
    }
    Scaffold(topBar = { ReaderBar(route.title.ifBlank { "聊天记录" }) }) { padding ->
        val start = offset ?: return@Scaffold
        val rows = remember(route, start) { repository.readerPages(route.conversationId, start) }.collectAsLazyPagingItems()
        val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
        LazyColumn(Modifier.fillMaxSize().padding(padding), state = state) {
            if (rows.loadState.refresh is LoadState.Error) item { TextButton(onClick = rows::retry) { Text("重新加载") } }
            if (rows.loadState.refresh is LoadState.NotLoading && rows.itemCount == 0) item { Text("暂无消息") }
            items(rows.itemCount, key = rows.itemKey { it.id.toString() }) { index ->
                val node = rows[index]
                if (node == null) {
                    Spacer(Modifier.height(64.dp))
                } else {
                    val target = node.messages.firstOrNull { it.id.toString() == route.messageId }
                    HistoryMessage(target ?: node.currentMessage, focused = target != null, partId = route.partId)
                }
            }
        }
    }
}

@Composable
internal fun HistoryMessage(raw: UIMessage, focused: Boolean = false, partId: String? = null) {
    if (raw.isPermanentlyDeleted || raw.role == MessageRole.TOOL || (raw.isHiddenFromTimeline && !focused)) return
    val message = remember(raw) { raw.forOrdinaryChat() }
    val settings = LocalSettings.current
    val speaker = when (message.role) {
        MessageRole.USER -> settings.displaySetting.userNickname.ifBlank { "我" }
        MessageRole.ASSISTANT -> "助手"
        else -> "系统"
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        color = if (focused) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(listOfNotNull(speaker, raw.archiveOrigin?.frontend).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            message.parts.forEachIndexed { index, part ->
                val content = when (part) {
                    is UIMessagePart.Text -> part.text
                    is UIMessagePart.Image -> "图片"
                    is UIMessagePart.Video -> "视频"
                    is UIMessagePart.Audio -> "音频"
                    is UIMessagePart.Document -> part.fileName
                    is UIMessagePart.Notice -> part.text
                    else -> return@forEachIndexed
                }
                val color = if (partId != null && message.partIdAt(index).toString() == partId)
                    MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                if (part is UIMessagePart.Text) MarkdownBlock(content, style = MaterialTheme.typography.bodyMedium.copy(color = color))
                else Text(content, color = color)
            }
            Text(raw.archiveProvenance("").displayTime(), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
