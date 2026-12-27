@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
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
import kotlinx.coroutines.flow.flowOn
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
    var tags by mutableStateOf(emptySet<String>())
    var actions by mutableStateOf<(@Composable () -> Unit)?>(null)
    fun clear() { tags = emptySet(); actions = null }
    fun toggle(id: String, show: @Composable () -> Unit) {
        tags = if (id in tags) tags - id else tags + id
        actions = if (tags.singleOrNull() == id) show else null
    }
}

@Composable
private fun SelectionBar(ids: List<String>, busy: Boolean, controls: @Composable (Set<String>) -> Unit) {
    val selection = LocalArchiveSelection.current
    val chosen = if (selection.tags.isEmpty()) emptySet() else selection.tags.intersect(ids.toSet())
    LaunchedEffect(chosen, selection) {
        if (chosen.isEmpty()) selection.clear()
        else if (selection.tags != chosen) { selection.tags = chosen; selection.actions = null }
    }
    if (chosen.isEmpty()) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly) {
        TextButton(enabled = !busy, onClick = {
            if (chosen.size == ids.size) selection.clear()
            else { selection.tags = ids.toSet(); selection.actions = null }
        }) { Text(if (chosen.size == ids.size) "取消全选" else "全选") }
        Text("已选 " + chosen.size, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        if (chosen.size > 1 || selection.actions == null) controls(chosen)
        TextButton(onClick = selection::clear, enabled = !busy) { Text("取消") }
    }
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
    val snapshot by remember(owner) {
        repo.observeBranchMetadata(owner).flowOn(kotlinx.coroutines.Dispatchers.Default)
    }.collectAsStateWithLifecycle(initialValue = null)
    val windows = snapshot.orEmpty()
    val task by service.archiveTask.collectAsStateWithLifecycle()
    val job = task?.takeIf { it.owner == owner }
    val hidden = LocalSettings.current.timelineHiddenWindows[route.assistantId].orEmpty()
    var local by rememberSaveable(route) { mutableStateOf(route.targetId != null) }
    val filter = route.currentId.takeIf { local }
    var working by remember { mutableStateOf(false) }
    val busy = working || task?.running == true
    var note by remember { mutableStateOf("") }
    fun perform(action: suspend () -> Unit) {
        if (busy) return
        working = true
        note = ""
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                note = "记录已变化或当前不可操作，请重新核对。"
            } finally {
                working = false
            }
        }
    }
    var searching by rememberSaveable(route) { mutableStateOf(false) }
    var query by rememberSaveable(route) { mutableStateOf("") }
    val selection = remember(owner, section, query, local) { ArchiveSelection() }
    var removing by remember(owner) { mutableStateOf<List<Uuid>?>(null) }
    val removalRows by remember(owner) { repo.archivedRemovals(owner) }.collectAsStateWithLifecycle(initialValue = null)
    val receipts = removalRows.orEmpty()
    fun back() {
        if (selection.tags.isNotEmpty()) selection.clear() else if (searching) {
            searching = false
            query = ""
        } else if (route.targetId != null) nav.popBackStack() else active()
    }
    removing?.let { ids ->
        SoftwareAlertDialog(onDismissRequest = { removing = null },
            title = { Text("移除选中的 ${ids.size} 条合流记录及归档分支？") },
            text = { Text("保留主线和已执行的操作。可在「已移除」中一起恢复。") },
            confirmButton = { TextButton(onClick = {
                removing = null
                service.runArchiveTask(owner, remove = ids.toList())
                selection.clear()
            }) { Text("移除") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("取消") } })
    }
    val glass = if (android.os.Build.VERSION.SDK_INT >= 33 && !systemReducedMotion() && !dockPowerLimited()) rememberHazeState() else null
    var purge by remember(owner) { mutableStateOf<List<java.util.UUID>?>(null) }
    purge?.let { batches ->
        SoftwareAlertDialog(onDismissRequest = { purge = null }, title = { Text("彻底删除选中的 " + batches.size + " 批分支？") },
            text = { Text("这些分支和合流记录将无法恢复。保留主线。") },
            confirmButton = { TextButton({
                purge = null
                service.runArchiveTask(owner, batches = batches.toList(), purge = true)
                selection.clear()
            }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton({ purge = null }) { Text("取消") } })
    }
    BackHandler { back() }
    CompositionLocalProvider(LocalArchiveSelection provides selection, LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
    Column(Modifier.fillMaxSize().then(if (glass != null) Modifier.hazeSource(glass) else Modifier).safeDrawingPadding()) {
        SearchHeader(searching) { expanded ->
            if (expanded) {
                SearchTopBar {
                    SearchCapsule(query, { query = it }, "搜索档案", ::back, active = searching,
                        submit = { nav.navigate(Screen.MessageSearch(initialQuery = query)) })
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
        val categories = listOf("windows" to "已隐藏窗口", "branches" to "已归档分支",
            "hidden" to "已隐藏消息", "joins" to "合流记录", "removed" to "已移除")
        FolderStrip(categories, section, select)
        if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.error)
        val loading = if (section == "removed") removalRows == null else snapshot == null
        if (job != null && (job.running || job.failed)) {
            Text(if (job.failed) "${job.label}已暂停 · 已完成 ${job.done}/${job.total}，请核对剩余项"
                else "正在${job.label} · 已完成 ${job.done}/${job.total} · 可离开此页",
                color = if (job.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        } else if (loading) Text("正在加载档案…")
        if (busy || loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        val target = route.targetId.takeIf { section == route.section }
        if (section == "removed") {
            val groups = remember(receipts) {
                receipts.mapNotNull { row -> runCatching { java.util.UUID.fromString(requireNotNull(row.detail)) }.getOrNull()
                    ?.let { it to row } }.groupBy({ it.first }, { it.second })
            }
            if (!loading && !busy && groups.isEmpty()) Text("没有待恢复的分支", color = MaterialTheme.colorScheme.onSurfaceVariant)
            SelectionBar(groups.keys.map { "archive.removed.$it" }, busy) { selected ->
                val targets = groups.keys.filter { "archive.removed.$it" in selected }
                TextButton(enabled = !busy && targets.isNotEmpty(), onClick = {
                    service.runArchiveTask(owner, batches = targets)
                    selection.clear()
                }) { Text("恢复") }
                TextButton(enabled = !busy && targets.isNotEmpty(), onClick = { purge = targets }) {
                    Text("彻底删除", color = MaterialTheme.colorScheme.error)
                }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 92.dp)) {
                items(groups.keys.toList(), key = { it.toString() }) { batch ->
                    val rows = groups.getValue(batch)
                    val receipt = rows.first()
                    val whenRemoved = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(receipt.occurredAt))
                    ArchiveRow("archive.removed.$batch", content = {
                        ArchiveHeading("已移除分支 · " + receipt.targetRef.orEmpty().take(8),
                            "$whenRemoved · " + rows.size + " 条", false)
                    }) {
                        ArchiveAction("恢复", !busy) { service.runArchiveTask(owner, batches = listOf(batch)); selection.clear() }
                        ArchiveAction("彻底删除", !busy) { purge = listOf(batch) }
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
                else if (!loading && !busy && ordered.isEmpty()) ArchiveEmpty("没有已隐藏消息", local) { local = false }
                else if (target != null && ordered.none { focused(it.sourceConversationId, it.currentMessage.id) }) Text("此消息已恢复或移除")
                SelectionBar(ordered.map { "archive.hidden." + it.id }, busy) { selected ->
                TextButton(enabled = !busy, onClick = { perform {
                    for (node in ordered.filter { "archive.hidden." + it.id in selected }) {
                        val from = requireNotNull(node.sourceConversationId)
                        val msg = node.currentMessage
                        if (msg.isHiddenFromTimeline) service.restoreHiddenMessage(from, msg.id)
                        for (part in msg.hiddenSegments) service.setBubbleHidden(from, msg.id, part, false)
                    }
                    selection.clear()
                } }) { Text("恢复消息") }
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 92.dp)) {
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
            if (!loading && !busy && records.isEmpty()) ArchiveEmpty(
                when (section) {
                    "joins" -> "还没有合流记录"
                    "branches" -> "还没有归档的分支"
                    else -> "还没有归档的窗口"
                }, local,
            ) { local = false }
            SelectionBar(records.map { "archive.window." + it.id }, busy) { selected ->
                val picked = records.filter { "archive.window." + it.id in selected }
                val reopen = picked.filter { it.join == null }.map { it.id }.toSet()
                val remove = picked.filter { row -> row.join != null && windows.none { it.join?.mainId == row.id } }.map { it.id }
                if (reopen.isNotEmpty()) TextButton(enabled = !busy, onClick = { perform {
                    vm.setTimelineHidden(owner, reopen, false)
                    selection.clear()
                } }) { Text("恢复 " + reopen.size) }
                if (remove.isNotEmpty()) TextButton(enabled = !busy, onClick = { removing = remove }) {
                    Text("移除 " + remove.size, color = MaterialTheme.colorScheme.error)
                }
            }
            key(section, filter) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 92.dp)) {
                    items(records, key = { it.id.toString() }) { row ->
                        val join = row.join
                        val title = row.title.ifBlank { "未命名窗口" }
                        HorizontalDivider()
                        val detail = when {
                            join != null -> "合流 · " + java.text.DateFormat.getDateTimeInstance(
                                java.text.DateFormat.SHORT, java.text.DateFormat.SHORT,
                            ).format(java.util.Date(join.createdAt))
                            row.origin != null -> "已归档分支"
                            else -> "已隐藏窗口"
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
                                    ArchiveAction("移除", !busy) { removing = listOf(row.id) }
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
    selection.tags.singleOrNull()?.let { tag ->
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
    val open = tag in selection.tags
    fun show() = selection.toggle(tag) { current() }
    Column(Modifier.fillMaxWidth().testTag(tag).clip(MaterialTheme.shapes.large)
        .background(if (open) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .45f) else androidx.compose.ui.graphics.Color.Transparent)
        .combinedClickable(onLongClickLabel = "选择并显示操作", onLongClick = { show() },
            onClick = { show() })
        .padding(horizontal = 8.dp, vertical = 10.dp)) { content() }
}

@Composable
private fun ArchiveAction(label: String, enabled: Boolean = true, action: () -> Unit) {
    val icon = when (label) {
        "查看原文", "主线原文" -> HugeIcons.View
        "分支原文" -> HugeIcons.ArrowLeft01
        "另开分支续聊" -> HugeIcons.Add01
        "移除", "彻底删除" -> HugeIcons.Delete01
        else -> HugeIcons.Refresh01
    }
    IconButton(onClick = action, enabled = enabled) { Icon(icon, label) }
}
