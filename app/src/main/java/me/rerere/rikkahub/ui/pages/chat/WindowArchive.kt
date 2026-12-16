package me.rerere.rikkahub.ui.pages.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.history.HistoryVM
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
internal fun ArchiveTabs(active: Boolean, current: () -> Unit, archive: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.CenterHorizontally)) {
        FilterChip(active, current, label = { Text("进行中") })
        FilterChip(!active, archive, label = { Text("档案馆") })
    }
}

@Composable
internal fun WindowArchive(
    route: Screen.WindowPreview, section: String, vm: HistoryVM, select: (String) -> Unit, active: () -> Unit,
) {
    val nav = LocalNavController.current
    val owner = Uuid.parse(route.assistantId)
    val repo = koinInject<ConversationRepository>()
    val service = koinInject<ChatService>()
    val scope = rememberCoroutineScope()
    val windows by remember(owner) { repo.observeBranchMetadata(owner) }.collectAsStateWithLifecycle(emptyList())
    val hidden = LocalSettings.current.timelineHiddenWindows[route.assistantId].orEmpty()
    var local by rememberSaveable(route) { mutableStateOf(route.targetId != null) }
    val filter = route.currentId.takeIf { local }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        note = ""
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                note = "记录已变化或当前不可操作，请重新核对。"
            } finally {
                busy = false
            }
        }
    }
    fun back() { if (route.targetId != null) nav.popBackStack() else active() }
    BackHandler { back() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            TextButton({ back() }) { Text("返回") }
            Text("窗口与档案", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            if (route.currentId != null) TextButton({ local = !local }) { Text(if (local) "当前窗口" else "全部窗口") }
        }
        ArchiveTabs(false, active, {})
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((id, name) in listOf("windows" to "已归档窗口与分支", "hidden" to "已隐藏消息", "joins" to "合流记录")) {
                FilterChip(section == id, { select(id) }, label = { Text(name) })
            }
        }
        if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.error)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val target = route.targetId.takeIf { section == route.section }
        if (section == "hidden") {
            key(filter) {
                val rows by remember(owner, filter) { repo.hiddenArchive(owner, filter) }
                    .collectAsStateWithLifecycle(initialValue = null)
                val ordered = rows.orEmpty().sortedByDescending { it.currentMessage.id.toString() == target }
                if (rows == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (ordered.isEmpty()) Text("没有已隐藏消息")
                else if (target != null && ordered.none { it.currentMessage.id.toString() == target }) Text("此消息已恢复或移除")
                LazyColumn(Modifier.weight(1f)) {
                    items(ordered, key = { "${it.sourceConversationId}/${it.id}" }) { node ->
                        val source = checkNotNull(node.sourceConversationId)
                        val message = node.currentMessage
                        val title = windows.find { it.id == source }?.title.orEmpty().ifBlank { "未命名窗口" }
                        val preview = message.forOrdinaryChat().parts.filterIsInstance<UIMessagePart.Text>()
                            .firstOrNull()?.text.orEmpty().take(240)
                        HorizontalDivider()
                        Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                        Text(preview.ifBlank { "非文字消息" }, maxLines = 4)
                        Row {
                            TextButton({
                                nav.navigate(Screen.HistoryReader(source.toString(), title, node.id.toString(), message.id.toString()))
                            }) { Text("查看原文") }
                            TextButton({
                                perform {
                                    if (message.isHiddenFromTimeline) service.restoreHiddenMessage(source, message.id)
                                    for (part in message.hiddenSegments) service.setBubbleHidden(source, message.id, part, false)
                                }
                            }, enabled = !busy) { Text(if (message.hiddenSegments.isEmpty()) "恢复消息" else "恢复本条全部气泡") }
                        }
                    }
                }
            }
        } else {
            val records = windows.filter { row ->
                val join = row.join
                (filter == null || row.id.toString() == filter || join?.mainId?.toString() == filter) &&
                    (join != null || (section == "windows" && row.id.toString() in hidden))
            }.sortedByDescending { it.id.toString() == target }
            if (records.isEmpty()) Text(if (section == "joins") "还没有合流记录" else "还没有归档的窗口")
            key(section, filter) {
                LazyColumn(Modifier.weight(1f)) {
                    items(records, key = { it.id.toString() }) { row ->
                        val join = row.join
                        val title = row.title.ifBlank { "未命名窗口" }
                        HorizontalDivider()
                        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                        if (join != null) {
                            val summary by remember(repo, join) { repo.joinSummary(join) }.collectAsStateWithLifecycle(join.summary)
                            Text(summary)
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                TextButton({
                                    nav.navigate(Screen.HistoryReader(join.mainId.toString(), "主线", join.afterNode?.toString()))
                                }) { Text("主线原文") }
                                TextButton({
                                    nav.navigate(Screen.HistoryReader(row.id.toString(), title, join.topicNodeId?.toString()))
                                }) { Text("分支原文") }
                                TextButton({
                                    perform {
                                        val original = checkNotNull(repo.getConversationById(row.id))
                                        check(original.assistantId == owner && original.config?.branchJoin == join)
                                        val last = original.currentMessages.last { !it.isPermanentlyDeleted }
                                        val fork = service.forkConversationAtMessage(row.id, last.id)
                                        nav.openChatSurface(Screen.Chat(fork.id.toString()))
                                    }
                                }, enabled = !busy) { Text("另开分支续聊") }
                            }
                        } else {
                            Row {
                                TextButton({ nav.navigate(Screen.HistoryReader(row.id.toString(), title)) }) { Text("查看原文") }
                                TextButton({
                                    perform { vm.setTimelineHidden(owner, setOf(row.id), false) }
                                }, enabled = !busy) { Text("恢复窗口") }
                            }
                        }
                    }
                }
            }
        }
    }
}
