package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Pause
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.Cancel01
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.ai.tools.*
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.narrationMain
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject
import java.util.UUID
import kotlin.math.roundToInt

@Composable
internal fun AtomQueueSettings(
    actor: Assistant,
    section: String,
    navigate: () -> Unit,
    onOrganize: ((String) -> Unit)? = null,
    update: (Assistant) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val archive = koinInject<ConversationRepository>()
    val mainWindow by produceState<kotlin.uuid.Uuid?>(null, actor.id, archive) {
        value = null
        archive.observeBranchMetadata(actor.id).collect { rows ->
            val trusted = context.readStringPreference("infoset.primaryConversationIdV2.${actor.id}")
                ?.let { runCatching { kotlin.uuid.Uuid.parse(it) }.getOrNull() }
            value = narrationMain(actor.id, trusted, rows)
        }
    }
    val service = koinInject<AtomMergeService>()
    val scope = rememberCoroutineScope()
    val tab = if (section == "grants") "工具授权与记录" else "窗口与审阅"
    var history by rememberSaveable(actor.id, actor.memoryId, section) { mutableStateOf(false) }
    val listScroll = rememberScrollState()
    var page by rememberSaveable(actor.id, actor.memoryId, section) { mutableIntStateOf(0) }
    var selected by rememberSaveable(actor.id, actor.memoryId, tab) { mutableStateOf<String?>(null) }
    val reviewScroll = key(selected) { rememberScrollState() }
    val historyScroll = key(selected) { rememberScrollState() }
    var retry by remember { mutableIntStateOf(0) }
    var loadFailed by remember(page, actor.id, actor.memoryId) { mutableStateOf(false) }
    var note by remember(tab, selected) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val revision by AtomQueue.revision.collectAsState()
    fun runAction(action: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                note = withContext(Dispatchers.IO) { action() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                note = "操作未完成，请核对来源和最新版本后再试。"
            } finally {
                busy = false
            }
        }
    }
    if (section.isEmpty()) Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("从窗口提取记忆", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(
                actor.atomizationEnabled,
                { update(actor.copy(atomizationEnabled = it)) },
                enabled = actor.enableMemory
            )
        }
        if (actor.atomizationEnabled && actor.enableMemory) {
            var interval by remember(
                actor.atomizationInterval
            ) { mutableFloatStateOf(actor.atomizationInterval.toFloat()) }
            val triggers = listOf("interval", "close", "daily", "manual")
            val index = triggers.indexOf(actor.atomizationTrigger).coerceAtLeast(0)
            TextButton({ update(actor.copy(atomizationTrigger = triggers[(index + 1) % triggers.size])) }) {
                Text("触发时机   ·   " + listOf("每 " + interval.roundToInt() + " 条及关闭或生成摘要时",
                    "关闭窗口或生成摘要时", "有更新后约 24 小时", "仅手动")[index] + "   ›")
            }
            if (index == 0) Slider(
                interval, { interval = it }, valueRange = 1f..100f, steps = 98,
                onValueChangeFinished = { update(actor.copy(atomizationInterval = interval.roundToInt())) }
            )
            if (actor.atomizationWindow == null) {
                Text("自动范围 · 全部有新消息的窗口。旧窗口可单独提取。", style = MaterialTheme.typography.bodySmall)
            } else {
                TextButton({ update(actor.copy(atomizationWindow = null)) }) { Text("当前仅整理指定窗口 · 恢复全部") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("自动保存高置信度的新记忆，冲突留给我审阅", Modifier.weight(1f))
                Switch(actor.autoCommitAtoms, { update(actor.copy(autoCommitAtoms = it)) })
            }
        }
        if (actor.atomizationEnabled) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("记忆模型辅助提取")
                    Text("开启后把新增对话发给记忆模型，挑选双方的原话。关闭时只用本机规则。", style = MaterialTheme.typography.bodySmall)
                }
                Switch(actor.atomizationModelEnabled, { update(actor.copy(atomizationModelEnabled = it)) })
            }
            Text("按内容标记偏好、约定和共同经历。助手原话与冲突项需审阅。", style = MaterialTheme.typography.bodySmall)
        }
        FilledTonalButton(navigate, Modifier.align(Alignment.CenterHorizontally)) { Text("窗口与审阅  ›") }
    }
    if (section.isEmpty()) return
    fun back() {
        when {
            history -> history = false
            selected != null -> selected = null
            else -> navigate()
        }
    }
    androidx.activity.compose.BackHandler { back() }
    Surface(Modifier.fillMaxSize().testTag("memory.$section")) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ back() }) { Icon(HugeIcons.ArrowLeft01, "返回") }
                Text(when {
                    history -> "提交记录"
                    selected != null -> "原子记忆工厂"
                    section == "windows" -> "最近窗口"
                    else -> tab
                }, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (selected != null && !history) IconButton({ history = true }) { Icon(HugeIcons.Clock01, "提交记录") }
            }
            val scroll = when {
                history -> historyScroll
                selected != null -> reviewScroll
                else -> listScroll
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val reviewing = selected != null && !history
            Column(Modifier.fillMaxWidth().weight(1f).then(if (reviewing) Modifier else Modifier.verticalScroll(scroll)),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary)
                if (tab == "工具授权与记录") {
                    val ledger = remember(context) { ToolGrants.ledger(context) }
                    val changes by ledger.revision.collectAsState()
                    var readFailed by remember(ledger, changes, retry) { mutableStateOf(false) }
                    val book by produceState<GrantBook?>(null, changes, retry) {
                        value = try {
                            withContext(Dispatchers.IO) { ledger.read() }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            readFailed = true
                            null
                        }
                    }
                    val grants = book?.keys.orEmpty().filter { it.actor == actor.id.toString() }
                    when {
                        readFailed -> TextButton(onClick = { retry++ }) { Text("授权记录暂不可用，点此重试") }
                        book == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        grants.isEmpty() -> Text("这个助手还没有可撤销的工具授权。")
                    }
                    grants.forEach { grant ->
                        val target = grant.target
                        Text(
                            "${target.tool} · ${target.action}\n${target.label}\n" +
                                "项目 · ${grant.project ?: "无项目"}\n记忆库 · ${grant.library}" +
                                (grant.session?.let { "\n会话 · $it" } ?: "")
                        )
                        TextButton({
                            runAction {
                                ledger.recordAll(listOf(grant to "撤销"))
                                "已撤销"
                            }
                        }, enabled = !busy) {
                            Text(if (grant.session == null) "撤销始终允许" else "撤销会话授权")
                        }
                    }
                    HorizontalDivider()
                    Text("最近的授权与使用", style = MaterialTheme.typography.titleSmall)
                    book?.audit.orEmpty().filter {
                        it.startsWith(
                            "${actor.id}|"
                        )
                    }.forEach { Text(it.substringAfter('|'), style = MaterialTheme.typography.bodySmall) }
                } else {
                    key(page, actor.id, actor.memoryId) {
                    val result by produceState<Pair<ConversationPageResult, Map<String, AtomCursor>>?>(
                        null,
                        page,
                        revision, retry
                    ) {
                        loadFailed = false
                        try {
                            value = withContext(Dispatchers.IO) {
                                val list = archive.atomizationWindows(actor.id, page)
                                list to list.items.associate {
                                    it.id.toString() to AtomQueue.read(context, actor, it.id.toString())
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            value = null
                            loadFailed = true
                        }
                    }
                    if (loadFailed) {
                        TextButton({ retry++ }) { Text("窗口读取失败，点击重试") }
                    } else if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val enabled = !busy && actor.enableMemory && actor.atomizationEnabled
                    if (!enabled && !busy) Text("打开记忆和窗口提取后可以开始整理。")
                    result?.let { (list, cursors) ->
                        if (selected == null) {
                            val waiting = cursors.values.sumOf { it.pending.size }
                            Text(
                                if (list.items.isEmpty()) "这里还没有窗口"
                                else "本页 ${list.items.size} 个窗口   ·   待审 $waiting 条",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            list.items.forEachIndexed { number, window ->
                                val id = window.id.toString()
                                val cursor = cursors.getValue(id)
                                val shape = CutCornerShape(topEnd = 14.dp, bottomStart = 7.dp)
                                Surface(
                                    onClick = { selected = id },
                                    color = MaterialTheme.colorScheme.surfaceContainer, shape = shape,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                        Text((page + number + 1).toString().padStart(2, '0') + "    " + (if (window.id == mainWindow) "主时间线" else window.title.ifBlank { actor.name.ifBlank { "Aire" } }),
                                            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall)
                                        Text("${cursor.status}   ·   待审 ${cursor.pending.size}   ·   已读 ${cursor.position} 条",
                                            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            if (page > 0 || list.nextOffset != null) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                            TextButton({ page = (page - 10).coerceAtLeast(0); scope.launch { listScroll.scrollTo(0) } }, enabled = page > 0) { Text("上一页") }
                            TextButton(
                                { list.nextOffset?.let { page = it; scope.launch { listScroll.scrollTo(0) } } },
                                enabled = list.nextOffset != null
                            ) { Text("下一页") }
                            }
                        }
                        if (selected != null && list.items.none { it.id.toString() == selected }) Text("窗口列表有变化，请返回重选。")
                        list.items.filter { it.id.toString() == selected }.forEach { window ->
                            val id = window.id.toString()
                            val cursor = cursors.getValue(id)
                            fun change(block: suspend (AtomCursor) -> AtomCursor) = runAction {
                                AtomQueue.lock.withLock {
                                    check(AtomQueue.read(context, actor, id) == cursor)
                                    AtomQueue.save(context, actor, id, block(cursor))
                                }
                                "已更新"
                            }
                            val colors = MaterialTheme.colorScheme
                            val still = systemReducedMotion()
                            Surface(
                                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
                                color = colors.surfaceContainerHigh.copy(alpha = .76f),
                                border = BorderStroke(1.dp, Brush.linearGradient(listOf(
                                    Color.White.copy(alpha = .38f), colors.outlineVariant.copy(alpha = .42f),
                                    colors.primary.copy(alpha = .16f),
                                ))),
                            ) {
                                Column(Modifier.background(Brush.horizontalGradient(listOf(
                                    colors.primary.copy(alpha = .07f), colors.surface.copy(alpha = .05f)
                                ))).padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text((if (window.id == mainWindow) "主时间线" else window.title.ifBlank { actor.name.ifBlank { "Aire" } }),
                                            Modifier.weight(1f).padding(end = 10.dp), maxLines = 1,
                                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                        Text("待审 ${cursor.pending.size}", color = colors.primary,
                                            style = MaterialTheme.typography.labelLarge)
                                    }
                                    Text("${cursor.status} · 处理到第 ${cursor.position} 条 · 跳过 ${cursor.skipped}",
                                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            var approved by remember(id) { mutableStateOf(emptySet<AtomCandidate>()) }
                            // Unchanged choices survive history navigation. Changed facts need fresh approval.
                            LaunchedEffect(id, cursor.pending) {
                                approved = approved.intersect(cursor.pending.toSet())
                            }
                            if (!history) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically) {
                            if (actor.atomizationModelEnabled) TextButton({
                                change { it.copy(windowLimit = when (it.windowLimit) { 300 -> 50; 50 -> 100; else -> 300 }) }
                            }, enabled = !busy) { Text("每批 ≤ ${cursor.windowLimit}") }
                            if (actor.atomizationTrigger != "manual") TextButton({
                                update(actor.copy(atomizationWindow = if (actor.atomizationWindow == id) null else id))
                            }, enabled = !busy && actor.enableMemory && actor.atomizationEnabled) {
                                Text(when (actor.atomizationWindow) {
                                    id -> "自动 · 本窗"
                                    null -> "自动 · 全部"
                                    else -> "自动 · 其他窗口"
                                })
                            }
                            IconButton({
                                change { it.copy(paused = !it.paused, status = if (it.paused) "已恢复" else "已暂停") }
                            }, enabled = !busy) { Icon(if (cursor.paused) HugeIcons.Play else HugeIcons.Pause, if (cursor.paused) "恢复" else "暂停") }
                            IconButton({
                                runAction {
                                    AtomQueue.enqueue(context, window.id, true)
                                    "已排队"
                                }
                            }, enabled = enabled && !cursor.paused) { Icon(HugeIcons.Refresh01, "提取新消息") }
                            }
                            if (cursor.status == "处理失败") cursor.failures.lastOrNull()?.let {
                                Text("上次提取失败 · " + it.substringAfterLast('·').trim(), color = MaterialTheme.colorScheme.error)
                            }
                            if (cursor.position > 0 && cursor.pending.isEmpty() && cursor.writing.isEmpty()) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    if (onOrganize != null) FilledTonalButton(
                                        onClick = { onOrganize(id) },
                                        modifier = Modifier.testTag("memory.windows.organize"),
                                        enabled = !busy && actor.enableMemory,
                                    ) { Text("整理与打标") }
                                    TextButton({ change { it.copy(position = 0, anchor = null, digest = "", status = "待重新提取") } },
                                        enabled = !busy) { Text("从头重读") }
                                }
                            }
                            if (cursor.writing.isNotEmpty()) {
                                FilledTonalButton({
                                    change { state ->
                                        check(state.batchKey != null)
                                        AtomQueue.finish(context, actor, id, state, archive, service)
                                    }
                                }, enabled = enabled && !cursor.paused) {
                                    Text("继续回填 ${cursor.writing.size} 条")
                                }
                            } else if (cursor.pending.isNotEmpty()) {
                                val lanes = remember(cursor.pending) { cursor.pending.groupBy { it.reviewLane() } }
                                var filter by rememberSaveable(id) { mutableStateOf("") }
                                val lane = AtomLane.entries.firstOrNull { it.name == filter && it in lanes }
                                    ?: AtomLane.entries.first { it in lanes }
                                val choices = lanes.getValue(lane)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                                    AtomLane.entries.forEach { option ->
                                        val count = lanes[option]?.size ?: 0
                                        FilterChip(
                                            selected = option == lane, enabled = count > 0 && !busy,
                                            onClick = { filter = option.name },
                                            label = { Text("${option.label} $count") },
                                        )
                                    }
                                }
                                Text(when (lane) {
                                    AtomLane.KEEP -> "明确的偏好、约定或已有记忆的新来源"
                                    AtomLane.CHECK -> "助手发言、可能的冲突或含义不确定的内容，逐条选择"
                                    AtomLane.QUIET -> "可能是提示词或技术片段，默认不收录，可逐条保留"
                                },
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                val selectedRows = cursor.pending.filter { it in approved }
                                val batch = selectedRows.take(200)
                                val updates = batch.filter { it.action == "update" }.map { it.target }
                                val unique = updates.all { target -> batch.count { it.target == target } == 1 }
                                if (!unique) Text("同一条记忆有多个更新，请先跳过不保留的版本。")
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    TextButton({
                                        approved = if (selectedRows.isEmpty()) cursor.pending.toSet() else emptySet()
                                    }, enabled = !busy) { Text(if (selectedRows.isEmpty()) "全选" else "取消全选") }
                                    TextButton({ approved = choices.toSet() }, enabled = !busy) { Text("只选本类") }
                                    Button({
                                        change {
                                            val fingerprint =
                                                atomDigest(kotlinx.serialization.json.Json.encodeToString(batch))
                                            val ready = it.copy(
                                                writing = batch,
                                                batchKey = "review/$id/$fingerprint",
                                                pending = it.pending - batch.toSet()
                                            )
                                            AtomQueue.finish(context, actor, id, ready, archive, service)
                                        }
                                    }, enabled = enabled && unique && batch.isNotEmpty()) {
                                        Text("提交 ${batch.size} / ${selectedRows.size}")
                                    }
                                }
                                val appeared = remember(id) { mutableSetOf<AtomCandidate>() }
                                androidx.compose.foundation.lazy.LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    state = key(id, lane) { androidx.compose.foundation.lazy.rememberLazyListState() },
                                ) {
                                    items(choices.size) { index ->
                                        val item = choices[index]
                                        val appear = remember(id, item, still) {
                                            androidx.compose.animation.core.MutableTransitionState(
                                                still || item in appeared || index > 7
                                            ).apply { targetState = true }
                                        }
                                        SideEffect { if (index <= 7) appeared.add(item) }
                                        androidx.compose.animation.AnimatedVisibility(
                                            visibleState = appear,
                                            enter = androidx.compose.animation.fadeIn(
                                                androidx.compose.animation.core.tween(220, index.coerceAtMost(7) * 28)
                                            ) + androidx.compose.animation.slideInVertically(
                                                androidx.compose.animation.core.tween(260, index.coerceAtMost(7) * 28)
                                            ) { it / 6 },
                                        ) {
                                            Column {
                                                val action = when (item.action) {
                                                    "create" -> "新增"
                                                    "update" -> "更新"
                                                    else -> "合并来源"
                                                }
                                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .48f))
                                                Row(Modifier.fillMaxWidth().background(
                                                    if (item in approved) colors.primary.copy(alpha = .065f) else Color.Transparent,
                                                    RoundedCornerShape(16.dp),
                                                ), verticalAlignment = Alignment.CenterVertically) {
                                                    Checkbox(item in approved, { select ->
                                                        approved = if (select) approved + item else approved - item
                                                    }, enabled = !busy)
                                                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                                        Text(if (item.conflict) "冲突 · $action" else action,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            color = if (item.conflict) colors.error else colors.primary)
                                                        Text(item.fact, style = MaterialTheme.typography.bodyMedium)
                                                    }
                                                    IconButton({
                                                        change { it.copy(pending = it.pending - item, skipped = it.skipped + 1) }
                                                    }, enabled = !busy) { Icon(HugeIcons.Cancel01, "跳过这条") }
                                                }
                                                var editing by remember(item) { mutableStateOf(false) }
                                                if (editing) {
                                                    InlineAtomTags(item.tags, cancel = { editing = false }) { tags ->
                                                        val updated = item.copy(tags = tags)
                                                        change { state -> state.copy(pending = state.pending.map { if (it == item) updated else it }) }
                                                        editing = false
                                                    }
                                                } else TextButton({ editing = true }, enabled = !busy) {
                                                    Text(item.tags.joinToString("  ") { "#$it" }.ifBlank { "添加标签" } + "  ›")
                                                }
                                                item.target?.let { Text("对应记忆 · $it", style = MaterialTheme.typography.labelSmall) }
                                            }
                                        }
                                    }
                                }
                            }
                            } else {
                            if (cursor.receipts.isEmpty()) Text("还没有提交记录")
                            var rollback by remember(id) { mutableStateOf<String?>(null) }
                            cursor.receipts.asReversed().forEachIndexed { index, receipt ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("批次 ${cursor.receipts.size - index}   ·   ${receipt.take(8)}",
                                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    TextButton({ rollback = receipt }, enabled = !busy) { Text("回滚") }
                                }
                            }
                            rollback?.takeIf { it in cursor.receipts }?.let { receipt ->
                                SoftwareAlertDialog(
                                    onDismissRequest = { rollback = null },
                                    title = { Text("回滚这次提交？") },
                                    text = { Text("将还原批次 ${receipt.take(8)} 对记忆的修改。窗口原话仍会保留。") },
                                    dismissButton = { TextButton({ rollback = null }) { Text("取消") } },
                                    confirmButton = {
                                        TextButton({
                                            rollback = null
                                            change {
                                                service.undo(actor.memoryId, receipt, "memory_atom_batch")
                                                it.copy(receipts = it.receipts - receipt, status = "已回滚")
                                            }
                                        }, enabled = !busy) { Text("确认回滚") }
                                    },
                                )
                            }
                            }
                        }
                    }
                    }
                }
            }
        }
    }
}
