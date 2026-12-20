@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package me.rerere.rikkahub.ui.pages.chat

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import me.rerere.hugeicons.stroke.View
import me.rerere.hugeicons.stroke.ArrowUp01
import me.rerere.hugeicons.stroke.ArrowDown01
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.sp
import me.rerere.hugeicons.stroke.Delete01
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import me.rerere.rikkahub.ui.pages.software.dockPowerLimited
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Add01
import androidx.compose.foundation.interaction.MutableInteractionSource
import me.rerere.rikkahub.ui.components.ui.setPressFeedback
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.rikkahub.data.archive.archiveProvenance
import me.rerere.rikkahub.data.archive.displayTime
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
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.RoundSearch
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import me.rerere.rikkahub.ui.pages.software.visual.SearchTopBar
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader

@Composable
internal fun ArchiveTabs(active: Boolean, current: () -> Unit, archive: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.selectableGroup().clip(CircleShape)
                .background(colors.surfaceContainerHigh.copy(alpha = .74f))
                .border(1.dp, colors.outlineVariant.copy(alpha = .48f), CircleShape).padding(3.dp),
        ) {
            for ((first, label) in listOf(true to "进行中", false to "档案馆")) {
                val selected = active == first
                val touch = remember { MutableInteractionSource() }
                val tint by animateColorAsState(
                    if (selected) colors.surface else colors.surface.copy(alpha = 0f),
                    label = "Archive selection",
                )
                Box(
                    Modifier.clip(CircleShape).background(tint)
                        .setPressFeedback(touch)
                        .selectable(selected, touch, indication = null, role = Role.Tab, onClick = if (first) current else archive)
                        .heightIn(min = 42.dp).padding(horizontal = 22.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, style = MaterialTheme.typography.titleSmall,
                        color = if (selected) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ArchiveHeading(title: String, detail: String, focused: Boolean) {
    val colors = MaterialTheme.colorScheme
    Text(
        if (focused) "已定位 · $detail" else detail,
        style = MaterialTheme.typography.labelMedium,
        color = if (focused) colors.primary else colors.onSurfaceVariant,
        modifier = Modifier.padding(top = 14.dp, bottom = 3.dp),
    )
    Text(title, color = colors.onSurface, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun ArchiveEmpty(label: String, local: Boolean, showAll: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (local) TextButton(showAll) { Text("查看全部窗口") }
    }
}

@Composable
internal fun FolderStrip(categories: List<Pair<String, String>>, selected: String, select: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(categories.drop(3).any { it.first == selected }) }
    val colors = MaterialTheme.colorScheme
    Column {
        @Composable fun line(items: List<Pair<String, String>>, first: Boolean) {
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)) {
                items.forEach { (id, label) ->
                    val active = selected == id
                    val tone by animateColorAsState(if (active) colors.primaryContainer else colors.surfaceContainerLow, label = "分类")
                    Box(Modifier.weight(1f).clip(CircleShape).background(tone)
                        .selectable(selected = active, role = Role.Tab, onClick = { select(id) })
                        .padding(vertical = 11.dp), contentAlignment = Alignment.Center) {
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                            color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
                    }
                }
                if (first && categories.size > 3) IconButton({ expanded = !expanded }, Modifier.size(38.dp)) {
                    Icon(if (expanded) HugeIcons.ArrowUp01 else HugeIcons.ArrowDown01,
                        if (expanded) "收起分类" else "展开分类", Modifier.size(17.dp),
                        tint = if (categories.drop(3).any { it.first == selected }) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
        line(categories.take(3), true)
        androidx.compose.animation.AnimatedVisibility(expanded) {
            Column { categories.drop(3).chunked(4).forEach { line(it, false) } }
        }
    }
}

private class ArchiveSelection {
    var tag by mutableStateOf<String?>(null)
    var actions by mutableStateOf<(@Composable () -> Unit)?>(null)
    fun clear() { tag = null; actions = null }
}
private val LocalArchiveSelection = staticCompositionLocalOf<ArchiveSelection> { error("Archive only") }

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
    var searching by rememberSaveable(route) { mutableStateOf(false) }
    var query by rememberSaveable(route) { mutableStateOf("") }
    var removing by remember(owner) { mutableStateOf<Uuid?>(null) }
    val receipts by remember(owner) { repo.archivedRemovals(owner) }.collectAsStateWithLifecycle(emptyList())
    fun back() {
        if (searching) {
            searching = false
            query = ""
        } else if (route.targetId != null) nav.popBackStack() else active()
    }
    removing?.let { id ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text("移除归档分支和合流记录？") },
            text = { Text("保留主线和已执行的操作。可在「已移除」中一起恢复。") },
            confirmButton = { TextButton(onClick = {
                removing = null
                perform {
                    check(windows.any { it.id == id && it.join?.archiveId == id })
                    service.deleteSelectedWindows(owner, listOf(id), java.util.UUID.randomUUID(), "ARCHIVE_UI")
                }
            }) { Text("移除") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("取消") } })
    }
    val selection = remember(owner, section, query, local) { ArchiveSelection() }
    val glass = if (android.os.Build.VERSION.SDK_INT >= 33 && !systemReducedMotion() && !dockPowerLimited()) rememberHazeState() else null
    var purge by remember(owner) { mutableStateOf<java.util.UUID?>(null) }
    purge?.let { batch ->
        AlertDialog(onDismissRequest = { purge = null }, title = { Text("彻底删除这批分支？") },
            text = { Text("这批分支和合流记录将无法恢复。保留主线。") },
            confirmButton = { TextButton({ purge = null; perform { service.finalizeSelectedWindows(owner, batch) } }) { Text("彻底删除") } },
            dismissButton = { TextButton({ purge = null }) { Text("取消") } })
    }
    BackHandler { if (selection.tag != null) selection.clear() else back() }
    CompositionLocalProvider(LocalArchiveSelection provides selection) {
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().then(if (glass != null) Modifier.hazeSource(glass) else Modifier).safeDrawingPadding()) {
        SearchHeader(searching) { expanded ->
            if (expanded) {
                SearchTopBar {
                    SearchCapsule(query, { query = it }, "搜索档案", ::back, active = searching,
                        submit = { nav.navigate(Screen.MessageSearch) })
                }
            } else {
                TopAppBar(
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    navigationIcon = { IconButton({ back() }) { Icon(HugeIcons.ArrowLeft01, "返回") } },
                    title = { Text("窗口与档案", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    actions = {
                        if (route.currentId != null && section != "removed") TextButton({ local = !local }) {
                            Text(if (local) "当前" else "全部")
                        }
                        if (section != "removed") SoftwareVisualHost { RoundSearch("搜索档案") { searching = true } }
                    },
                )
            }
        }
        if (!searching) ArchiveTabs(false, active, {})
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val categories = listOf("windows" to "已归档窗口", "branches" to "已归档分支",
            "hidden" to "已隐藏消息", "joins" to "合流记录", "removed" to "已移除")
        FolderStrip(categories, section, select)
        if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.error)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val target = route.targetId.takeIf { section == route.section }
        if (section == "removed") {
            if (receipts.isEmpty()) Text("没有待恢复的分支")
            LazyColumn(Modifier.weight(1f)) {
                items(receipts, key = { it.id }) { receipt ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val whenRemoved = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(receipt.occurredAt))
                        Text("$whenRemoved · ${receipt.targetRef.orEmpty().take(8)}", Modifier.weight(1f))
                        TextButton(enabled = !busy, onClick = {
                            perform { service.restoreSelectedWindows(owner, java.util.UUID.fromString(requireNotNull(receipt.detail))) }
                        }) { Text("恢复") }
                        TextButton(enabled = !busy, onClick = {
                            purge = java.util.UUID.fromString(requireNotNull(receipt.detail))
                        }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        } else if (section == "hidden") {
            key(filter) {
                val rows by remember(owner, filter) { repo.hiddenArchive(owner, filter) }
                    .collectAsStateWithLifecycle(initialValue = null)
                fun focused(source: Uuid?, id: Uuid) =
                    id.toString() == target && source?.toString() == route.currentId
                val ordered = rows.orEmpty().filter { node ->
                    val needle = query.trim()
                    needle.isEmpty() || windows.any { it.id == node.sourceConversationId && it.title.contains(needle, true) } ||
                        node.currentMessage.forOrdinaryChat().parts.filterIsInstance<UIMessagePart.Text>()
                            .any { it.text.contains(needle, true) }
                }.sortedByDescending { focused(it.sourceConversationId, it.currentMessage.id) }
                if (rows == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (ordered.isEmpty()) ArchiveEmpty("没有已隐藏消息", local) { local = false }
                else if (target != null && ordered.none { focused(it.sourceConversationId, it.currentMessage.id) }) Text("此消息已恢复或移除")
                LazyColumn(Modifier.weight(1f)) {
                    items(ordered, key = { "${it.sourceConversationId}/${it.id}" }) { node ->
                        val source = checkNotNull(node.sourceConversationId)
                        val message = node.currentMessage
                        val title = windows.find { it.id == source }?.title.orEmpty().ifBlank { "未命名窗口" }
                        val preview = message.forOrdinaryChat().parts.filterIsInstance<UIMessagePart.Text>()
                            .firstOrNull()?.text.orEmpty().take(240)
                        HorizontalDivider()
                        ArchiveRow("archive.hidden.${node.id}", content = {
                        ArchiveHeading(title, message.archiveProvenance("").displayTime(), focused(source, message.id))
                        Text(preview.ifBlank { "非文字消息" }, maxLines = 4, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                        }) {
                            ArchiveAction("查看原文") {
                                nav.navigate(Screen.HistoryReader(source.toString(), title, node.id.toString(), message.id.toString()))
                            }
                            ArchiveAction(if (message.hiddenSegments.isEmpty()) "恢复消息" else "恢复本条全部气泡", !busy) {
                                perform {
                                    if (message.isHiddenFromTimeline) service.restoreHiddenMessage(source, message.id)
                                    for (part in message.hiddenSegments) service.setBubbleHidden(source, message.id, part, false)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val records = windows.filter { row ->
                val join = row.join
                val related = filter == null || row.id.toString() == filter ||
                    join?.mainId?.toString() == filter || row.origin?.parentId?.toString() == filter
                val matches = query.isBlank() || row.title.contains(query.trim(), true) ||
                    join?.label?.contains(query.trim(), true) == true || join?.summary?.contains(query.trim(), true) == true
                related && matches && when (section) {
                    "joins" -> join != null
                    "branches" -> row.origin != null && (join != null || row.id.toString() in hidden)
                    else -> row.origin == null && (join != null || row.id.toString() in hidden)
                }
            }.sortedByDescending { it.id.toString() == target }
            if (records.isEmpty()) ArchiveEmpty(
                when (section) {
                    "joins" -> "还没有合流记录"
                    "branches" -> "还没有归档的分支"
                    else -> "还没有归档的窗口"
                }, local,
            ) { local = false }
            key(section, filter) {
                LazyColumn(Modifier.weight(1f)) {
                    items(records, key = { it.id.toString() }) { row ->
                        val join = row.join
                        val title = row.title.ifBlank { "未命名窗口" }
                        HorizontalDivider()
                        val detail = when {
                            join != null -> "合流 · " + java.text.DateFormat.getDateTimeInstance(
                                java.text.DateFormat.SHORT, java.text.DateFormat.SHORT,
                            ).format(java.util.Date(join.createdAt))
                            row.origin != null -> "已归档分支"
                            else -> "已归档窗口"
                        }
                        ArchiveRow("archive.window.${row.id}", content = {
                            ArchiveHeading(join?.label?.takeIf { it.isNotBlank() } ?: title, detail, row.id.toString() == target)
                            if (join != null) {
                            val summary by remember(repo, join) { repo.joinSummary(join) }.collectAsStateWithLifecycle(join.summary)
                            Text(summary, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                            }
                        }) {
                            if (join != null) {
                                ArchiveAction("主线原文") {
                                    nav.navigate(Screen.HistoryReader(join.mainId.toString(), "主线", join.afterNode?.toString()))
                                }
                                ArchiveAction("分支原文") {
                                    nav.navigate(Screen.HistoryReader(row.id.toString(), title, join.topicNodeId?.toString(), join.topicMessageId?.toString()))
                                }
                                ArchiveAction("另开分支续聊", !busy) {
                                    perform {
                                        val original = checkNotNull(repo.getConversationById(row.id))
                                        check(original.assistantId == owner && original.config?.branchJoin == join)
                                        val last = original.currentMessages.last { !it.isPermanentlyDeleted }
                                        nav.openChatSurface(Screen.Chat(row.id.toString(), composeFrom = last.id.toString()))
                                    }
                                }
                                if (windows.none { it.join?.mainId == row.id }) {
                                    ArchiveAction("移除", !busy) { removing = row.id }
                                }
                            } else {
                                ArchiveAction("查看原文") { nav.navigate(Screen.HistoryReader(row.id.toString(), title)) }
                                ArchiveAction(if (row.origin == null) "恢复窗口" else "重新打开分支", !busy) {
                                    perform { vm.setTimelineHidden(owner, setOf(row.id), false) }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
    selection.tag?.let { tag ->
        val actions = selection.actions
        if (actions != null) key(tag) {
            Box(Modifier.align(Alignment.BottomCenter).testTag("actions.$tag")) {
                WindowFloatingActions(glass) { actions() }
            }
        }
    }
    }
    }
}

@Composable
private fun ArchiveRow(tag: String, content: @Composable () -> Unit, actions: @Composable () -> Unit) {
    val selection = LocalArchiveSelection.current
    val current by rememberUpdatedState(actions)
    val open = selection.tag == tag
    DisposableEffect(tag, selection) {
        onDispose { if (selection.tag == tag) selection.clear() }
    }
    fun show() {
        selection.tag = tag
        selection.actions = { current() }
    }
    Column(Modifier.fillMaxWidth().testTag(tag).clip(MaterialTheme.shapes.large)
        .background(if (open) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .45f) else androidx.compose.ui.graphics.Color.Transparent)
        .combinedClickable(onLongClickLabel = "显示操作", onLongClick = { show() },
            onClick = { if (open) selection.clear() else show() })
        .padding(horizontal = 8.dp, vertical = 10.dp)) { content() }
}

@Composable
private fun ArchiveAction(label: String, enabled: Boolean = true, action: () -> Unit) {
    val icon = when (label) {
        "查看原文", "主线原文" -> HugeIcons.View
        "分支原文" -> HugeIcons.ArrowLeft01
        "另开分支续聊" -> HugeIcons.Add01
        "移除" -> HugeIcons.Delete01
        else -> HugeIcons.Refresh01
    }
    IconButton(onClick = action, enabled = enabled) { Icon(icon, label) }
}
