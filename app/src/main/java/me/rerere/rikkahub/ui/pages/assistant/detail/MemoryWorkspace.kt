package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.MemoryAtomEditDraft
import me.rerere.rikkahub.data.memory.MemoryAtomEditResult
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
import me.rerere.rikkahub.ui.components.ui.SetGlassAction
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.View
import me.rerere.hugeicons.stroke.InformationCircle
import me.rerere.rikkahub.data.repository.AtomMergeService
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.data.repository.StarReview
import me.rerere.rikkahub.data.repository.GalaxyReviews
import me.rerere.rikkahub.data.repository.ReviewChange
import me.rerere.rikkahub.data.repository.ReviewProgress
import me.rerere.rikkahub.data.repository.reviewable
import me.rerere.rikkahub.data.repository.reviewText
import me.rerere.rikkahub.data.repository.restore
import androidx.compose.ui.platform.LocalContext
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject

@Composable
private fun MemoryTile(title: String, detail: String, selected: Boolean, tag: String,
    click: () -> Unit, hold: () -> Unit, ledger: (() -> Unit)? = null) {
    val p = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val ink = if (selected) p.primary else p.onSurfaceVariant
    Row(Modifier.fillMaxWidth().testTag(tag).clip(shape)
        .background(Brush.linearGradient(listOf(
            if (selected) p.primaryContainer else p.surfaceContainerHigh, p.surfaceContainer)))
        .border(1.dp, ink.copy(alpha = if (selected) .54f else .14f), shape)
        .combinedClickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = me.rerere.rikkahub.ui.pages.software.visual.GlassPress(
                me.rerere.rikkahub.ui.pages.software.systemReducedMotion(), ink),
            onClick = click,
            onLongClickLabel = if (tag.startsWith("memory.atom.")) "编辑标签" else "管理星系",
            onLongClick = hold,
        )
        .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(18.dp).border(1.dp, ink, CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(if (selected) 12.dp else 5.dp).background(ink, CircleShape))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = p.onSurface,
                maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.labelSmall, color = ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (ledger != null) IconButton(onClick = ledger) {
            Icon(HugeIcons.View, "查看$title 的星系账本", tint = ink, modifier = Modifier.size(20.dp))
        }
    }
}

// The list only needs counters and the checkpoint tag, never the whole decrypted review.
internal data class ReviewReport(
    val tag: String, val label: String, val summary: String, val pending: Int,
    val done: Boolean, val paused: Boolean, val failed: Boolean,
)

private fun GalaxyReviews.report(p: ReviewProgress) = ReviewReport(
    tag(p), p.label, p.summary, p.notes.size, p.done, p.paused, p.failure.isNotBlank(),
)

internal enum class ReviewQueue { CHECKING, MISSING, WAITING, RETRYING, RUNNING }

internal data class ReviewSignal(val title: String, val active: Boolean = false, val checking: Boolean = false)

internal fun ReviewReport.signal(phase: String?, queue: ReviewQueue): ReviewSignal = when {
    done -> ReviewSignal(label)
    paused -> ReviewSignal(if (failed) "$label · 可重试" else label)
    !phase.isNullOrBlank() -> ReviewSignal("$label · $phase", active = true)
    queue == ReviewQueue.RUNNING -> ReviewSignal("$label · 运行中", active = true)
    queue == ReviewQueue.RETRYING -> ReviewSignal("$label · 等待自动重试", active = true)
    queue == ReviewQueue.WAITING -> ReviewSignal("$label · 排队中", active = true)
    queue == ReviewQueue.CHECKING -> ReviewSignal("$label · 核对进度中", checking = true)
    else -> ReviewSignal("$label · 已中断，可继续")
}

@Composable
private fun reviewSignal(session: GalaxyReviews, report: ReviewReport): ReviewSignal {
    if (report.done || report.paused) return report.signal(null, ReviewQueue.MISSING)
    val app = LocalContext.current.applicationContext
    val activity = GalaxyReviews.activity.collectAsState()
    val phase by remember(report.tag) { derivedStateOf { activity.value[report.tag] } }
    // A finished predecessor and its queued successor can coexist. Match the exact checkpoint.
    val jobs by remember(session) {
        WorkManager.getInstance(app).getWorkInfosByTagFlow(session.name)
            .map { rows -> rows.filterNot { it.state.isFinished } }.distinctUntilChanged()
    }.collectAsState(initial = null)
    val current = jobs?.filter { session.matches(report.tag, it) }
    return report.signal(phase, when {
        current == null -> ReviewQueue.CHECKING
        // The checkpoint is saved just before the successor is enqueued. A matching job or
        // phase cancels this one-shot grace period, without polling or restarting the task.
        current.isEmpty() && phase.isNullOrBlank() -> key(report.tag) {
            produceState(ReviewQueue.CHECKING) {
                delay(1_000)
                value = ReviewQueue.MISSING
            }.value
        }
        current.any { it.state == WorkInfo.State.RUNNING } -> ReviewQueue.RUNNING
        current.any { it.runAttemptCount > 0 } -> ReviewQueue.RETRYING
        else -> ReviewQueue.WAITING
    })
}

@Composable
private fun reviewReport(session: GalaxyReviews, recover: Boolean = true): ReviewReport? {
    val report by produceState<ReviewReport?>(null, session) {
        var opening = true
        session.updates.collect {
            try {
                val snapshot = withContext(Dispatchers.IO) { session.read() }
                value = snapshot?.let { session.report(it) }
                if (recover && opening && snapshot != null && !snapshot.done && !snapshot.paused) {
                    withContext(Dispatchers.IO) { session.recoverIfIdle(snapshot) }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Keep the last readable report and the manual resume action. */ }
            finally { opening = false }
        }
    }
    return report
}

/** Observation from the sky must never enqueue work (including automatic recovery). */
@Composable
internal fun skyReview(actor: kotlin.uuid.Uuid, library: String, id: String): ReviewSignal? {
    val app = LocalContext.current.applicationContext
    return key(actor, library, id) {
        val session = remember { GalaxyReviews(app, actor, library, id) }
        val report = reviewReport(session, recover = false)
        if (report == null || report.done) null else reviewSignal(session, report)
    }
}

@Composable
internal fun observedMemoryFile(library: String, path: String): MemoryFile? = key(library, path) {
    val database = koinInject<AppDatabase>()
    remember(database, library, path) {
        database.memoryDao().observeFile(library, path).map { row ->
            row?.let { MemoryFile(it.path, it.content, it.updatedAt) }
        }
    }.collectAsStateWithLifecycle(initialValue = null).value
}

@Composable
internal fun GalaxyWorkspace(library: String, rows: List<MemoryGalaxy>, assistant: Assistant,
    running: Boolean = false, open: (String, String) -> Unit) {
    val service = koinInject<MemoryGalaxyService>()
    val scope = rememberCoroutineScope()
    val active = rows.filter { it.status == "ACTIVE" }
    var archived by remember(library) { mutableStateOf(false) }
    var selected by remember(library) { mutableStateOf<MemoryGalaxy?>(null) }
    var action by remember(library) { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<MemoryGalaxy?>(null) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val actor = UniverseActor.User
    fun start(galaxy: MemoryGalaxy?, command: String) {
        selected = galaxy
        target = null
        input = galaxy?.name.orEmpty()
        action = command
        note = ""
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly) {
        FilterChip(!archived, { archived = false }, { Text("星系 · " + active.size) })
        FilterChip(archived, { archived = true }, { Text("归档") })
        FilledTonalButton({ start(null, "新建") }, enabled = !busy) { Text("＋ 新建") }
    }
    MemoryNotice(note) { note = "" }
    val db = koinInject<AppDatabase>()
    val visibleCounts by remember(db, library) {
        db.memoryGalaxyDao().observeVisibleMembershipCounts(library).map { rows ->
            rows.associate { it.galaxyId to it.atomCount }
        }
    }.collectAsStateWithLifecycle(initialValue = null)
    val shown = if (archived) rows.filter { it.status == "ARCHIVED" } else active
    if (shown.isEmpty()) Text(if (archived) "还没有归档星系" else "从新建一个星系开始")
    val app = LocalContext.current.applicationContext
    val sessions = shown.associate { row ->
        row.id to key(assistant.id, library, row.id) { remember { GalaxyReviews(app, assistant.id, library, row.id) } }
    }
    val reports = sessions.mapValues { (_, session) -> key(session.name) { reviewReport(session) } }
    val waiting = shown.filter { !archived && (reports[it.id]?.pending ?: 0) > 0 }
    var inbox by remember(library, assistant.id, archived) { mutableStateOf(false) }
    val filtered = inbox && waiting.isNotEmpty()
    if (waiting.isNotEmpty()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            FilterChip(filtered, { inbox = !filtered },
                { Text(if (filtered) "显示全部星系" else "待确认 " + waiting.sumOf { reports[it.id]?.pending ?: 0 } + " 条") },
                Modifier.testTag("memory.review.inbox"))
        }
    }
    (if (filtered) waiting else shown).forEach { g ->
        val policy = when (g.lockLevel) { "FIXED" -> "固定"; "CONFIRM" -> "结构变动需确认"; else -> "开放" }
        val edit = { start(g, if (archived) "恢复" else "管理") }
        val report = reports[g.id]
        val detail = when {
            archived -> "已归档"
            report == null -> policy
            report.pending > 0 -> "待确认 ${report.pending} 条"
            report.done -> "已整理"
            report.failed -> "可重试"
            report.paused -> "已暂停"
            else -> "查看进度"
        }
        MemoryTile(g.name, (visibleCounts?.let { "${it[g.id] ?: 0} 颗星" } ?: "读取星数") + " · $detail", selected?.id == g.id && action.isNotEmpty(),
            "memory.galaxy." + g.id, {
                if (archived) edit() else open(g.id, if (filtered) "pending" else "review")
            }, edit, ledger = if (archived) null else ({ open(g.id, "ledger") }))
    }
    if (action.isEmpty()) return
    val g = selected
    val ready = when (action) {
        "新建", "改名" -> input.isNotBlank() && active.none { it.id != g?.id && it.name.equals(input.trim(), true) }
        "合并" -> target != null
        else -> true
    }
    SoftwareAlertDialog(
        onDismissRequest = { if (!busy) action = "" },
        title = { Text(if (action == "管理") g?.name.orEmpty() else action + "星系") },
        text = {
            Column(Modifier.heightIn(max = 390.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (action) {
                    "管理" -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SetGlassAction(HugeIcons.Refresh01, "交给 Aire 复核", Modifier.weight(1f),
                                enabled = g != null && (reports[g.id] != null ||
                                    !running && g.lockLevel != "FIXED" && g.atomIds.isNotEmpty())) {
                                action = ""
                                g?.let { open(it.id, "review") }
                            }
                            SetGlassAction(HugeIcons.View, "星系账本", Modifier.weight(1f),
                                enabled = g != null) { action = ""; g?.let { open(it.id, "ledger") } }
                        }
                        listOf("改名", "合并", "归档", "开放", "需确认", "固定").chunked(3).forEach { line ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                line.forEach { op -> TextButton({ action = op }, enabled = op != "合并" || active.size > 1) { Text(op) } }
                            }
                        }
                    }
                    "新建", "改名" -> OutlinedTextField(input, { input = it }, label = { Text("星系名称") },
                        singleLine = true, isError = input.isNotBlank() && !ready)
                    "合并" -> {
                        Text("将「${g?.name}」和它的星星并入")
                        active.filterNot { it.id == g?.id }.forEach { dest ->
                            FilterChip(dest.id == target?.id, { target = dest }, { Text(dest.name) })
                        }
                    }
                    "开放" -> Text("允许已获授权的助手直接调整「${g?.name}」的结构与归属。")
                    "需确认" -> Text("「${g?.name}」的合并和归档需要你确认。")
                    "固定" -> Text("将「${g?.name}」固定，由你调整。")
                    "归档" -> Text("收起「${g?.name}」，保留原子记忆。可以在归档页恢复。")
                    else -> Text("恢复「${g?.name}」到星系列表。")
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            if (action != "管理") TextButton(enabled = ready && !busy, onClick = {
                val op = action
                val name = input.trim()
                val dest = target
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            if (op == "新建") service.create(library, actor, name)
                            else {
                                val row = requireNotNull(g)
                                when (op) {
                                    "改名" -> service.rename(library, actor, row.id, name, row.revision)
                                    "合并" -> {
                                        val to = requireNotNull(dest)
                                        service.merge(library, actor, listOf(row.id), to.id,
                                            expectedRevisions = mapOf(row.id to row.revision, to.id to to.revision))
                                    }
                                    "归档" -> service.archive(library, actor, row.id, row.revision)
                                    "恢复" -> service.restore(library, actor, row.id, row.revision)
                                    "开放" -> service.unlock(library, actor, row.id, row.revision)
                                    else -> service.lock(library, actor, row.id, if (op == "固定") "FIXED" else "CONFIRM", row.revision)
                                }
                            }
                        }
                        if (op == "新建" || op == "恢复") archived = false
                        note = "已" + op
                        action = ""
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { note = "未保存，请检查重名或重新选择最新的星系。" }
                    finally { busy = false }
                }
            }) { Text("确认" + action) }
        },
        dismissButton = { TextButton({ action = "" }, enabled = !busy) { Text("取消") } },
    )
}

internal fun filterWorkspaceAtoms(rows: List<MemoryAtom>, galaxies: List<MemoryGalaxy>, filter: String,
    duplicates: Boolean): List<MemoryAtom> {
    val active = galaxies.filter { it.status == "ACTIVE" }
    val assigned = active.flatMapTo(hashSetOf()) { it.atomIds }
    val ids = active.find { it.id == filter }?.atomIds.orEmpty()
    val matches = rows.filter {
        when (filter) {
            "all" -> true
            "drifting" -> it.id !in assigned
            "placed" -> it.id in assigned
            "important" -> it.pinned || (it.importance ?: 0.0) >= .8
            else -> it.id in ids
        }
    }
    if (!duplicates) return matches
    return matches.groupBy { it.statement.trim().lowercase().replace(Regex("\\s+"), " ") }
        .values.filter { it.size > 1 }.flatten()
}

@Composable
internal fun AtomWorkspace(library: String, atoms: List<MemoryAtom>, galaxies: List<MemoryGalaxy>,
    source: String?, initial: String?, enabled: Boolean, running: Boolean,
    classify: (Set<String>) -> Unit, onDecide: () -> Unit) {
    val db = koinInject<AppDatabase>()
    val edit = koinInject<MemoryAtomEditService>()
    val repository = koinInject<AtomicMemoryRepository>()
    val merge = koinInject<AtomMergeService>()
    val service = koinInject<MemoryGalaxyService>()
    val scope = rememberCoroutineScope()
    var filter by remember(library, initial) { mutableStateOf(initial ?: "all") }
    var query by remember(library) { mutableStateOf("") }
    var duplicates by remember(library) { mutableStateOf(false) }
    var selected by remember(library, filter, query, duplicates) { mutableStateOf(emptySet<String>()) }
    var count by remember(filter, query, duplicates) { mutableIntStateOf(12) }
    var action by remember(library) { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<MemoryGalaxy?>(null) }
    var selection by remember(library) { mutableStateOf(emptyList<MemoryAtom>()) }
    val rows = remember(atoms, galaxies, filter, query, source, duplicates) {
        filterWorkspaceAtoms(editableAtoms(atoms, query, source, includeLedger = true), galaxies, filter, duplicates)
    }
    val picked = rows.filter { it.id in selected }
    val ledgerPicked = picked.any { it.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE }
    val choices = listOf("all" to "全部", "placed" to "已分类", "drifting" to "漂流星", "important" to "重要") +
        galaxies.map { it.id to it.name }
    fun start(op: String, items: List<MemoryAtom> = picked) {
        if (items.isEmpty()) return
        selection = items
        target = null
        input = when (op) {
            "合并" -> items.map { it.statement }.distinct().joinToString("；")
            "标签" -> items.singleOrNull()?.tags.orEmpty().joinToString("，")
            else -> ""
        }
        note = ""
        action = op
    }
    OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("memory.tags.search"),
        label = { Text(if (source == null) "按原话或标签查找" else "搜索全部原子 · 当前窗口优先") })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            var open by remember { mutableStateOf(false) }
            TextButton({ open = true }) { Text((choices.find { it.first == filter }?.second ?: "选择星系") + " ▾",
                maxLines = 1, overflow = TextOverflow.Ellipsis) }
            DropdownMenu(open, { open = false }) {
                choices.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { filter = id; open = false }) }
            }
        }
        FilterChip(duplicates, { duplicates = !duplicates }, { Text(if (duplicates) "相同原文 · ${rows.size}" else "查重") })
        TextButton({ selected = if (picked.size == rows.size) emptySet() else rows.mapTo(hashSetOf()) { it.id } },
            enabled = rows.isNotEmpty() && !busy) { Text(if (picked.size == rows.size && rows.isNotEmpty()) "取消全选" else "全选") }
    }
    if (picked.isNotEmpty()) {
        Text("已选 ${picked.size}/${rows.size}", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (ledgerPicked) Text("账本星可打标、置顶和归类。合并或删除原文请到来源账本。", style = MaterialTheme.typography.bodySmall)
        listOf("标签", "归属", "归类", "合并", "重要", "删除").chunked(3).forEach { line ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                line.forEach { op ->
                    TextButton({ start(op) }, enabled = !busy && when (op) {
                        "合并" -> picked.size > 1 && !ledgerPicked
                        "删除" -> !ledgerPicked
                        "归类" -> enabled && !running
                        "归属" -> galaxies.isNotEmpty()
                        else -> true
                    }) { Text(op, color = if (op == "删除") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
                }
            }
        }
    }
    if (running || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    MemoryNotice(note) { note = "" }
    if (rows.isEmpty()) Text(if (duplicates) "当前范围没有相同原文" else "当前范围没有可整理的原子")
    rows.take(count).forEach { atom ->
        val memberships = galaxies.filter { atom.id in it.atomIds }.map { it.name }
        MemoryTile(atom.statement, (memberships.ifEmpty { listOf("漂流星") } + atom.tags.map { "#$it" }).joinToString(" · "),
            atom.id in selected, "memory.atom." + atom.id, {
                selected = if (atom.id in selected) selected - atom.id else selected + atom.id
            }, { start("标签", listOf(atom)) })
    }
    if (rows.size > count) TextButton({ count += 24 }) { Text("显示更多") }
    TextButton(onClick = onDecide) { Text("查看重要记忆与上下文设置 ›") }
    if (action.isEmpty()) return
    var cap by remember(action) { mutableIntStateOf(80) }
    val group = if (action == "归类") selection.take(cap) else selection
    val unpin = group.all { it.pinned }
    val destination = target
    val remove = destination != null && group.all { it.id in destination.atomIds }
    SoftwareAlertDialog(
        onDismissRequest = { if (!busy) action = "" },
        title = { Text(action + " · " + group.size + " 颗星") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (action) {
                    "标签" -> OutlinedTextField(input, { input = it }, label = {
                        Text(if (group.size == 1) "编辑标签，逗号分隔" else "为所选原子追加标签")
                    }, maxLines = 4)
                    "合并" -> {
                        Text("保留第一颗星的身份，合并来源、标签与关联。请核对合并后的原文。")
                        OutlinedTextField(input, { input = it }, maxLines = 8)
                    }
                    "归属" -> {
                        Text("选择一个星系，保留其他归属。")
                        galaxies.forEach { g -> FilterChip(g.id == destination?.id,
                            { target = g }, { Text(g.name + " · " + group.count { it.id in g.atomIds }) }) }
                    }
                    "归类" -> {
                        if (selection.size > 16) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            listOf(16, 80, Int.MAX_VALUE).forEach { limit ->
                                FilterChip(cap == limit, { cap = limit }, { Text(if (limit == Int.MAX_VALUE) "全部" else "$limit 颗") })
                            }
                        }
                        Text("约 ${(group.size + 15) / 16} 批，每批最多 16 颗。每批可能多次调用模型。只补充星系归属，保留现有分类和长期摘要。")
                    }
                    "删除" -> Text("从记忆库删除所选原子，保留聊天原文。")
                    "重要" -> Text(if (unpin) "取消所选原子的置顶？" else "置顶所选原子，供记忆决策复核？")
                }
                group.take(4).forEach { Text(it.statement, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall) }
                if (group.size > 4) Text("另有 " + (group.size - 4) + " 条")
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && when (action) {
                "合并" -> input.isNotBlank()
                "标签" -> group.size == 1 || normalizedAtomTags(input).isNotEmpty()
                "归属" -> destination != null
                "归类" -> enabled && !running
                else -> true
            }, onClick = {
                val op = action
                val ids = group.map { it.id }
                val text = input.trim()
                val tags = normalizedAtomTags(text)
                busy = true
                scope.launch {
                    try {
                        if (op == "归类") classify(ids.toSet()) else withContext(Dispatchers.IO) {
                            db.withTransaction {
                                group.forEach { atom ->
                                    check(repository.getAtom(library, atom.id)?.updatedAt == atom.updatedAt)
                                }
                                when (op) {
                                    "合并" -> merge.merge(library, ids.first(), ids.drop(1), text)
                                    "归属" -> {
                                        val g = requireNotNull(destination)
                                        if (remove) service.unassign(library, UniverseActor.User, ids, g.id, g.revision)
                                        else service.assign(library, UniverseActor.User, ids, g.id, expectedRevision = g.revision)
                                    }
                                    else -> group.forEach { atom ->
                                        val result = if (op == "删除") edit.delete(library, atom.id, atom.updatedAt)
                                        else {
                                            val draft = MemoryAtomEditDraft.from(atom)
                                            edit.update(library, atom.id, atom.updatedAt, when (op) {
                                                "重要" -> draft.copy(pinned = !unpin)
                                                else -> draft.copy(tags = if (group.size == 1) tags else (atom.tags + tags).distinct())
                                            })
                                        }
                                        check(result is MemoryAtomEditResult.Success)
                                    }
                                }
                                Unit
                            }
                        }
                        selected = if (op == "归类") selected - ids.toSet() else emptySet()
                        note = if (op == "归类") "已提交所选原子，完成后归属会同步更新" else "已处理 " + ids.size + " 条"
                        action = ""
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { note = "操作未完成，请核对原子范围、关联或最新版本。" }
                    finally { busy = false }
                }
            }) { Text(if (action == "归属" && remove) "移出星系" else "确认" + action) }
        },
        dismissButton = { TextButton({ action = "" }, enabled = !busy) { Text("取消") } },
    )
}

internal fun ReviewProgress.confirmedNotes(applied: Set<String>, mergeReceipts: Map<String, String>): ReviewProgress {
    check(done || paused)
    val confirmed = notes.filter { it.id in applied }
    check(confirmed.size == applied.size && confirmed.filter { it.merge != null }.map { it.id }.toSet() == mergeReceipts.keys)
    val merges = mergeReceipts.map { (id, receipt) -> ReviewChange(id, "已合并", receipt) }
    return copy(
        notes = notes.filterNot { it.id in applied },
        merged = merged + merges.size,
        receipts = receipts + mergeReceipts.values,
        changes = merges.asReversed() + changes,
    )
}

internal fun ReviewProgress.mergeSummary() =
    "本轮合并 · 成功 $merged · 待确认 ${notes.count { it.merge != null }} · 跳过 $mergeSkipped"

internal val StarReview.differentMentionTimes: Boolean
    get() = merge != null && atom.occurredAt != merge.occurredAt

internal val StarReview.canBulkConfirm: Boolean
    get() = retireReason == null && !differentMentionTimes && mergeKind != "evolution"

private fun StarReview.mentionTimes(): String {
    val format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.MEDIUM)
    fun time(value: Long?) = value?.let { format.format(java.util.Date(it)) } ?: "时间未知"
    return time(atom.occurredAt) + " / " + time(merge?.occurredAt)
}

// The running progress view needs no atom bodies. Pending pairs may refer to moved
// atoms, and undo entries may refer to atoms no longer in this galaxy.
internal fun reviewMemberIds(
    members: Set<String>, loaded: Boolean, progress: ReviewProgress?, history: Boolean,
): Set<String> = when {
    !loaded -> emptySet()
    progress == null -> members
    history -> progress.changes.mapTo(hashSetOf()) { it.atomId }
    !progress.done && !progress.paused -> emptySet()
    else -> buildSet {
        for (note in progress.notes) {
            add(note.id)
            note.merge?.let { add(it) }
        }
    }
}

@Composable
internal fun GalaxyPageFrame(
    title: String, back: () -> Unit,
    controls: @Composable () -> Unit = {},
    info: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    androidx.activity.compose.BackHandler { back() }
    Surface(Modifier.fillMaxSize().testTag("memory.review.page")) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back) { Icon(HugeIcons.ArrowLeft01, "返回") }
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                info?.invoke()
            }
            Column(Modifier.fillMaxWidth().weight(1f), content = content)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) { controls() }
        }
    }
}

@Composable
internal fun GalaxyReviewPage(source: MemoryGalaxy, rows: List<MemoryGalaxy>,
    assistant: Assistant, tab: String, running: Boolean, refresh: () -> Unit, openAtoms: () -> Unit,
    exit: (String) -> Unit) {
    val store = koinInject<SettingsStore>()
    val db = koinInject<AppDatabase>()
    val service = koinInject<MemoryGalaxyService>()
    val repository = koinInject<AtomicMemoryRepository>()
    val archive = koinInject<me.rerere.rikkahub.data.repository.ConversationRepository>()
    val edit = koinInject<MemoryAtomEditService>()
    val merge = koinInject<AtomMergeService>()
    val scope = rememberCoroutineScope()
    val library = source.memoryId
    val app = LocalContext.current.applicationContext
    val home = koinInject<me.rerere.rikkahub.data.repository.DaddyHomeRepository>()
    val session = remember(assistant.id, library, source.id) { GalaxyReviews(app, assistant.id, library, source.id) }
    var loaded by remember(session) { mutableStateOf(false) }
    var readFailed by remember(session) { mutableStateOf(false) }
    var status by remember(session) { mutableStateOf("") }
    MemoryNotice(status) { status = "" }
    var retryRead by remember(session) { mutableIntStateOf(0) }
    val state by produceState<ReviewProgress?>(null, session, retryRead) {
        session.updates.collect {
            try {
                value = withContext(Dispatchers.IO) { session.read() }
                readFailed = false
                loaded = true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { readFailed = true; loaded = false; status = "读取进度失败，原进度已保留" }
        }
    }
    val p = state
    val signal = p?.let { reviewSignal(session, session.report(it)) }
    var allowDelete by androidx.compose.runtime.saveable.rememberSaveable(session.name) { mutableStateOf(true) }
    var fullReview by remember(session) { mutableStateOf(false) }
    var pendingOnly by remember(session) { mutableStateOf(tab == "pending") }
    LaunchedEffect(loaded, state) { if (loaded && state == null) pendingOnly = false }
    var ledger by remember(session) { mutableStateOf(tab == "ledger") }
    var history by remember(session) { mutableStateOf(false) }
    var offset by remember(session) { mutableIntStateOf(0) }
    var portion by remember(session) { mutableIntStateOf(Int.MAX_VALUE) }
    var remainder by remember(session) { mutableStateOf<List<String>?>(null) }
    val required = remember(source.atomIds, loaded, p, history) {
        reviewMemberIds(source.atomIds, loaded, p, history)
    }
    // Reset the result when switching dialogs. Never offer to dismiss "missing" notes
    // while the first scoped read is still in flight.
    val result = if (required.isEmpty()) emptyList() else key(library, required) {
        remember(db, library, required) {
            db.invalidationTracker.createFlow("memory_atom").map {
                withContext(Dispatchers.IO) {
                    db.withTransaction { repository.visibleAtomsById(library, required) }
                }
            }
        }.collectAsStateWithLifecycle(initialValue = null).value
    }
    val atoms = result.orEmpty()
    val byId = remember(atoms) { atoms.associateBy { it.id } }
    val byGalaxy = remember(rows) { rows.associateBy { it.id } }
    val ordered = if (!loaded || p != null) emptyList() else remember(source.atomIds, rows, atoms, remainder) {
        val fixed = rows.filter { it.lockLevel == "FIXED" }.flatMapTo(hashSetOf()) { it.atomIds }
        val available = atoms.filter { it.id in source.atomIds && it.id !in fixed && it.reviewable() }
        remainder?.let { ids ->
            val eligible = available.associateBy { it.id }
            ids.mapNotNull { eligible[it] }
        } ?: available.sortedWith(compareBy({ it.reviewText().lowercase() }, { it.occurredAt }, { it.id }))
    }
    val page = ordered.drop(offset).take(portion)
    var chosen by remember(session) { mutableStateOf(emptySet<String>()) }
    var busy by remember(session) { mutableStateOf(false) }
    val enabled = assistant.enableMemory && assistant.atomizationModelEnabled && source.status == "ACTIVE" &&
        source.lockLevel != "FIXED"
    val changes = remember(p, byId, byGalaxy) { p?.notes.orEmpty().mapNotNull { it.restore(byId, byGalaxy) } }
    val bulk = changes.filter { it.canBulkConfirm }.mapTo(mutableSetOf()) { it.atom.id }
    val picked = changes.filter { it.atom.id in chosen }
    val stable = p != null && (p.done || p.paused)
    val pause = signal?.active == true
    fun launchChange(block: suspend () -> Unit) {
        busy = true
        status = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "请检查可整理的记忆与最新版本。已完成的批次会保留。" }
            finally { busy = false }
        }
    }
    fun close() {
        if (busy) return
        when {
            history -> history = false
            pendingOnly -> { pendingOnly = false; chosen = emptySet() }
            ledger && tab != "ledger" -> ledger = false
            else -> exit("")
        }
    }
    // An active batch has exclusive write access. Take the existing pause checkpoint before presenting edits.
    LaunchedEffect(pendingOnly, p?.run, p?.notes?.size) {
        if (pendingOnly && p != null) {
            if (p.notes.isEmpty()) pendingOnly = false
            else if (!p.done && !p.paused) launchChange {
                withContext(Dispatchers.IO) { session.pause(p.run, true, home) }
            }
        }
    }
    fun skip(ids: Set<String>) {
        if (p == null || ids.isEmpty()) return
        launchChange {
            withContext(Dispatchers.IO) {
                GalaxyReviews.lock.withLock {
                    check(session.read() == p)
                    session.save(p.dismiss(ids))
                }
            }
            chosen = chosen - ids
            status = "已跳过 " + ids.size + " 项，保留原记忆"
        }
    }
    if (ledger) {
        GalaxyPageFrame(source.name + " · 账本", ::close, controls = {
            TextButton({ ledger = false }) { Text("整理进度") }
            FilledTonalButton(refresh, enabled = assistant.enableMemory && assistant.atomizationModelEnabled &&
                source.status == "ACTIVE" && !running && (p == null || stable) && loaded) {
                Text("更新账本")
            }
        }) {
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MemoryResult("星系账本", observedMemoryFile(library, galaxyLedgerPath(source.id)), "memory.galaxy.ledger", true)
                MemoryResult("整库常驻决策", observedMemoryFile(library,
                    me.rerere.rikkahub.data.ai.MEMORY_DECISION_PATH), "memory.review.decision")
            }
        }
        return
    }
    if (history && p != null) {
        GalaxyPageFrame("本轮整理记录", ::close) {
                Column(Modifier.fillMaxSize()) {
                    Text(p.summary)
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(p.changes.size, key = { p.changes[it].receipt }) { index ->
                            val item = p.changes[index]
                            val current = byId[item.atomId]
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(if (item.undo != null) "已撤回 · " + item.action else item.action, color = MaterialTheme.colorScheme.primary)
                                    Text(current?.statement.orEmpty(), maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    Text("回执 " + item.receipt.take(8), style = MaterialTheme.typography.labelSmall)
                                }
                                if (item.canUndo && stable) {
                                    TextButton(enabled = !busy, onClick = {
                                        launchChange {
                                            withContext(Dispatchers.IO) {
                                                GalaxyReviews.lock.withLock {
                                                    check(session.read() == p)
                                                    val actor = requireNotNull(store.awaitLoaded().getAssistantById(assistant.id))
                                                    check(actor.enableMemory && actor.memoryId == library)
                                                    val undo = merge.undo(library, item.receipt, requireNotNull(item.undoAction))
                                                    session.saveAfterEdit(p.withUndo(item, undo), home)
                                                }
                                            }
                                            status = "已恢复原有记忆和归属"
                                        }
                                    }) { Text("撤回") }
                                }
                            }
                        }
                    }
                }
            }
        return
    }
    var showReviewInfo by remember(session) { mutableStateOf(false) }
    if (showReviewInfo) SoftwareAlertDialog(
        onDismissRequest = { showReviewInfo = false },
        title = { Text("关于星系整理") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("整理原子：逐批检查原话，合并重复记录，调整归属、标签和表述。")
                Text("整理账本：重读有长期价值的原子，核对变动与来源。")
                Text("更新决策：汇总各星系的账本，选出后续记忆与聊天所需内容。")
                Text("本轮只比较当批可整理原子；入库时已经合并的来源不计入本轮。需核对日期、主体和否定表述，不能确定时不自动合并。")
                Text("合并保留一颗星及双方来源。删除只移除记忆，保留聊天原文；关闭自动删除后须逐条确认，可从整理记录撤回。")
                Text("星系星数为当前未移除的成员数；整理批次另排除固定星系成员、不可整理或已处理的记忆。")
            }
        },
        confirmButton = { TextButton({ showReviewInfo = false }) { Text("关闭") } },
    )
    GalaxyPageFrame(if (pendingOnly) "待确认 · " + source.name else source.name, ::close,
        info = {
            IconButton(onClick = { showReviewInfo = true }, modifier = Modifier.testTag("memory.review.info")) {
                Icon(HugeIcons.InformationCircle, "关于星系整理")
            }
        },
        content = {
            val scroll = if (pendingOnly) Modifier else Modifier.verticalScroll(rememberScrollState())
            Column(Modifier.fillMaxSize().then(scroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (readFailed) {
                    TextButton({ retryRead++ }) { Text("进度读取失败，点此重试") }
                }
                if (!pendingOnly) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SetGlassAction(HugeIcons.View, "查看原子", Modifier.weight(1f), enabled = !busy) { openAtoms() }
                        SetGlassAction(HugeIcons.Refresh01, "星系账本", Modifier.weight(1f), enabled = !busy) { ledger = true }
                    }
                    GalaxyReviewSteps(p)
                }
                if (!enabled) Text(when {
                    !assistant.enableMemory -> "在基础与共享里开启记忆。"
                    !assistant.atomizationModelEnabled -> "在原子提取的窗口列表里开启模型处理。"
                    source.lockLevel == "FIXED" -> "星系已固定，长按星系可以调整。"
                    else -> "星系已归档。"
                })
                if (p == null && loaded) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = offset > 0, onClick = { offset = (offset - portion).coerceAtLeast(0) }) { Text("上一组") }
                        TextButton(onClick = {
                            portion = when (portion) { 80 -> 16; 16 -> Int.MAX_VALUE; else -> 80 }
                            offset = 0
                        }) { Text(if (portion == Int.MAX_VALUE) "全星系" else "每组 $portion 颗") }
                        TextButton(enabled = offset + page.size < ordered.size,
                            onClick = { offset += page.size }) { Text("下一组") }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("本轮允许自动删除无效记忆", Modifier.weight(1f))
                        me.rerere.rikkahub.ui.components.ui.SetGlassSwitch(allowDelete, { allowDelete = it }, enabled = !busy)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("重新复核已整理的星", Modifier.weight(1f))
                        me.rerere.rikkahub.ui.components.ui.SetGlassSwitch(fullReview, { fullReview = it }, enabled = !busy)
                    }
                    Text("选中 ${page.size} 颗 · " + if (fullReview) "全部复核" else "只复核变更和关联星")
                }
                if (p != null && !pendingOnly) {
                    // When the review hands off to the ledger, the label and bar must use its cursor.
                    if (!p.readyForDecision) LinearProgressIndicator(progress = {
                        if (p.bindingLedger) p.ledgerCursor.toFloat() / p.ledgerIds.size.coerceAtLeast(1)
                        else p.completed.toFloat() / p.total.coerceAtLeast(1)
                    }, modifier = Modifier.fillMaxWidth())
                    Text(signal?.title ?: p.label, Modifier.testTag("memory.review.status"),
                        style = MaterialTheme.typography.titleSmall)
                    val explanation = signal?.title.orEmpty().reviewWaitReason()
                    if (explanation != null) Text(explanation, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (p.notes.isEmpty()) Text(p.summary, color = MaterialTheme.colorScheme.primary)
                    else TextButton({
                        pendingOnly = true
                    }, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("memory.review.pending")) {
                        Text(p.summary + if (stable) "  ›" else " · 暂停并处理  ›")
                    }
                    Text(p.mergeSummary(), Modifier.testTag("memory.review.merges"),
                        style = MaterialTheme.typography.labelMedium)
                    if (p.completed > 0 && p.merged == 0 && p.notes.none { it.merge != null } && p.mergeSkipped == 0 && p.failure.isBlank())
                        Text("已处理的批次暂无合并建议", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (p.failure.isNotEmpty()) Surface(
                        Modifier.fillMaxWidth().testTag("memory.review.failure"),
                        shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Text(p.failure, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                    if (p.changes.isNotEmpty()) TextButton(onClick = { history = true; status = "" }) {
                        Text(if (stable) "查看整理记录与撤回" else "查看整理记录 · 暂停后可撤回")
                    }
                    if (stable && result != null && p.notes.size > changes.size) Text("有 ${p.notes.size - changes.size} 条已变化，已跳过")
                    if (stable) TextButton(enabled = !busy, onClick = {
                        launchChange {
                            withContext(Dispatchers.IO) {
                                GalaxyReviews.lock.withLock {
                                    if (!p.done) home.revoke(me.rerere.rikkahub.data.repository.DaddyCapability.MEMORY_WRITE,
                                        "GALAXY_REVIEW", p.run)
                                    session.clear(p.run, source.atomIds)
                                }
                            }
                            if (p.done && p.nextIds.isNotEmpty()) {
                                remainder = p.nextIds
                                offset = 0
                                portion = p.portion
                                chosen = emptySet()
                            } else exit("已结束本轮，已写入的整理结果保留")
                        }
                    }) { Text(when {
                            p.done && p.nextIds.isNotEmpty() -> if (p.notes.isEmpty()) "下一组" else "略过剩余建议，下一组"
                            p.notes.isEmpty() -> "结束本轮"
                            else -> "结束本轮并清除待确认项"
                        }) }
                }
                if (busy || result == null || !loaded && !readFailed) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (pendingOnly && p != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(when {
                            !stable -> "暂停整理中"
                            result == null -> "读取待确认项"
                            else -> "待确认 " + changes.size + " 条"
                        })
                        TextButton({ pendingOnly = false; chosen = emptySet() }) { Text("整理进度") }
                    }
                    if (stable && result != null && changes.size < p.notes.size) {
                        TextButton({ skip(p.notes.mapTo(hashSetOf()) { it.id } - changes.map { it.atom.id }.toSet()) },
                            enabled = !busy) { Text("清除已失效建议 · " + (p.notes.size - changes.size)) }
                    }
                }
                if (stable && changes.isNotEmpty() && pendingOnly) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        if (bulk.isNotEmpty()) TextButton(onClick = { chosen = if (chosen.containsAll(bulk)) emptySet() else bulk },
                            enabled = !busy) { Text(when {
                                chosen.containsAll(bulk) -> "清空"
                                changes.any { it.differentMentionTimes } -> "全选常规项"
                                else -> "全选非删除项"
                            }) }
                        if (chosen.isNotEmpty()) TextButton({ skip(chosen) }, enabled = !busy) { Text("跳过所选") }
                    }
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(changes.size, key = { changes[it].atom.id }) { i ->
                            val proposal = changes[i]
                            val atom = proposal.atom
                            val id = atom.id
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .combinedClickable(enabled = !busy, onClick = {
                                    chosen = if (id in chosen) chosen - id else chosen + id
                                }).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(id in chosen, onCheckedChange = null)
                                Column(Modifier.padding(start = 10.dp)) {
                                    if (proposal.differentMentionTimes) {
                                        Text("提及时间不同，请单独核对", style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary)
                                        Text(remember(proposal) { proposal.mentionTimes() },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(atom.statement, style = MaterialTheme.typography.bodyMedium)
                                    atom.sourceExcerpt?.takeIf { it.isNotBlank() && it != atom.statement }?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(when {
                                        proposal.retireReason != null -> "建议删除 · " + proposal.retireReason
                                        proposal.rewrite != null -> "建议改为 · " + proposal.rewrite
                                        proposal.move != null -> "移到「" + proposal.move.name + "」，保留其他归属"
                                        proposal.merge != null && proposal.mergeSummary != null ->
                                            "建议统合 · " + proposal.mergeSummary + "\n保留原话与来源 · " + proposal.merge.statement
                                        proposal.merge != null -> "保留双方原文与来源，合并这条记忆\n" + proposal.merge.statement
                                        else -> "将「" + atom.tags.joinToString("、") + "」改成「" +
                                            proposal.tags.orEmpty().joinToString("、") + "」"
                                    }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        controls = {
            if (pause) TextButton({ close() }, enabled = !busy) { Text("后台继续") }
            val applying = stable && picked.isNotEmpty()
            val count = picked.count { it.retireReason != null }
            FilledTonalButton(enabled = loaded && result != null && !busy && signal?.checking != true && (pause || enabled && when {
                p == null -> !running && page.isNotEmpty()
                p.done -> applying
                else -> true
            }), onClick = {
                if (p == null) launchChange {
                    withContext(Dispatchers.IO) {
                        session.start(source, page, offset, portion, ordered.drop(offset + page.size).map { it.id },
                            repository.recallScopes(library).keys, home, allowDelete, full = fullReview, catalog = rows,
                            promptVersion = assistant.promptBook.values["AUDIT"]?.let { me.rerere.rikkahub.data.ai.memoryStamp(it) }.orEmpty(),
                            evidence = repository.ledgerSourceEdges(library))
                    }
                } else if (!applying) launchChange {
                    pendingOnly = false
                    withContext(Dispatchers.IO) { session.pause(p.run, pause, home) }
                } else launchChange {
                    withContext(Dispatchers.IO) {
                        GalaxyReviews.lock.withLock {
                            val live = requireNotNull(session.read())
                            check(live == p && (live.done || live.paused))
                            val current = requireNotNull(store.awaitLoaded().getAssistantById(assistant.id))
                            check(current.enableMemory && current.memoryId == library)
                            val archivedWindows = store.awaitLoaded().assistants.filter { it.memoryId == library }
                                .flatMap { archive.observeBranchMetadata(it.id).first()
                                    .mapNotNull { row -> row.join?.archiveId?.toString() } }.toSet()
                            val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archivedWindows)
                            val updated = db.withTransaction {
                                val mergeReceipts = linkedMapOf<String, String>()
                                val galaxies = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
                                for (g in listOf(source) + picked.mapNotNull { it.move }) {
                                    val actual = galaxies.getValue(g.id)
                                    check(actual.revision == g.revision && actual.status == "ACTIVE" &&
                                        actual.lockLevel != "FIXED" && actual.name == g.name)
                                }
                                val scopes = repository.recallScopes(library)
                                val archived = repository.excludedSources(library, guard)
                                val originals = picked.flatMap { listOfNotNull(it.atom, it.merge) }
                                val memberships = originals.associate { atom ->
                                    check(atom.id !in scopes && atom.id !in archived && !guard.maintenanceRestricted(atom) &&
                                        repository.getAtom(library, atom.id)?.updatedAt == atom.updatedAt)
                                    val ids = service.memberships(library, atom.id).map { it.galaxyId }
                                    check(source.id in ids && ids.none { galaxies[it]?.lockLevel == "FIXED" })
                                    val initial = live.stamps[atom.id]
                                    check(initial == null || initial == me.rerere.rikkahub.data.repository.reviewIdentity(
                                        atom, source.id, ids, repository.sourcesOf(library, atom.id).toSet()).stamp) {
                                        "来源或归属已变化，请重新整理"
                                    }
                                    atom.id to ids.filter { galaxies[it]?.status == "ACTIVE" }
                                }
                                for (proposal in picked) {
                                    val atom = proposal.atom
                                    when {
                                        proposal.retireReason != null -> check(edit.delete(library,
                                            atom.id, atom.updatedAt) is MemoryAtomEditResult.Success)
                                        proposal.rewrite != null -> check(edit.update(library, atom.id,
                                            atom.updatedAt, MemoryAtomEditDraft.from(atom).copy(statement = proposal.rewrite))
                                            is MemoryAtomEditResult.Success)
                                        proposal.move != null -> service.setMemberships(library, UniverseActor.User,
                                            atom.id, (memberships.getValue(atom.id) - source.id + proposal.move.id).distinct(),
                                            reason = "已确认的星系复核")
                                        proposal.merge != null -> {
                                            val statement = proposal.mergeSummary?.let {
                                                checkNotNull(me.rerere.rikkahub.data.repository.synthesisText(
                                                    atom, proposal.merge, it, proposal.mergeKind))
                                            } ?: listOf(atom.statement, proposal.merge.statement).distinct().joinToString("\n")
                                            mergeReceipts[atom.id] = merge.merge(library, atom.id,
                                                listOf(proposal.merge.id), statement)
                                        }
                                        else -> {
                                            val draft = MemoryAtomEditDraft.from(atom).copy(tags = requireNotNull(proposal.tags))
                                            check(edit.update(library, atom.id, atom.updatedAt, draft) is MemoryAtomEditResult.Success)
                                        }
                                    }
                                }
                                live.confirmedNotes(picked.mapTo(hashSetOf()) { it.atom.id }, mergeReceipts)
                            }
                            session.saveAfterEdit(updated, home)
                        }
                    }
                    chosen = emptySet()
                    status = "已应用 " + picked.size + " 项调整"
                }
            }) { Text(when {
                p == null -> "开始整理"
                applying && count > 0 -> "确认 ${picked.size} 项，含删除 $count 条"
                applying -> "确认 ${picked.size} 项"
                p.done -> "整理完成"
                pause -> "暂停"
                signal?.checking == true -> "核对进度中"
                p.failure.isNotBlank() -> "继续重试"
                else -> "继续整理"
            }) }
        })
}

internal fun String.reviewWaitReason(): String? = when {
    contains("等待同库任务") -> "另一项整理正在用这份记忆库，轮到这里时会自动继续。"
    contains("等待自动重试") -> "这一批还没完成。已保存进度，稍后从这里重试。"
    contains("已中断") -> "后台任务已停止，点继续整理可从上次保存处接着做。"
    else -> null
}

@Composable
private fun GalaxyReviewSteps(progress: ReviewProgress?) {
    val colors = MaterialTheme.colorScheme
    val current = progress?.stageIndex ?: 0
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = colors.surfaceContainer) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                listOf("整理原子", "整理账本", "更新决策").forEachIndexed { i, label ->
                    Text(if (i < current) "✓ $label" else "${i + 1}  $label",
                        color = if (i == current) colors.primary else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
internal fun MemoryNotice(message: String, consumed: () -> Unit) {
    if (message.isBlank()) return
    val toaster = me.rerere.rikkahub.ui.context.LocalToaster.current
    LaunchedEffect(message) {
        toaster.show(message)
        consumed()
    }
}

@Composable
internal fun MemoryResult(label: String, file: MemoryFile?, tag: String, expanded: Boolean = false) {
    var open by remember(tag) { mutableStateOf(expanded) }
    val body = remember(file) { file?.body.orEmpty().trim() }
    Surface(Modifier.fillMaxWidth().testTag(tag), shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (!expanded && body.isNotBlank()) TextButton({ open = !open }) {
                    Text(if (open) "收起" else "查看全部")
                }
            }
            file?.let {
                Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,
                    java.text.DateFormat.SHORT).format(java.util.Date(it.updatedAt)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(body.ifBlank { "待生成" }, style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
