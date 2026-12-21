package me.rerere.rikkahub.ui.pages.assistant.detail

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
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.MemoryAtomEditDraft
import me.rerere.rikkahub.data.memory.MemoryAtomEditResult
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.AtomMergeService
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.data.repository.StarReview
import me.rerere.rikkahub.data.repository.auditGalaxy
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject

@Composable
private fun MemoryTile(title: String, detail: String, selected: Boolean, tag: String,
    click: () -> Unit, hold: () -> Unit) {
    val p = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val ink = if (selected) p.primary else p.onSurfaceVariant
    Row(Modifier.fillMaxWidth().testTag(tag).clip(shape)
        .background(Brush.linearGradient(listOf(
            if (selected) p.primaryContainer else p.surfaceContainerHigh, p.surfaceContainer)))
        .border(1.dp, ink.copy(alpha = if (selected) .54f else .14f), shape)
        .combinedClickable(onClick = click, onLongClick = hold)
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
    }
}

@Composable
internal fun GalaxyWorkspace(library: String, rows: List<MemoryGalaxy>, atoms: List<MemoryAtom>,
    assistant: Assistant, open: (String) -> Unit) {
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
    Text("轻点查看星星，长按管理星系或交给 Aire 复核。你可以直接调整自己创建的星系，锁定选项控制助手的操作。",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.primary)
    val shown = if (archived) rows.filter { it.status == "ARCHIVED" } else active
    if (shown.isEmpty()) Text(if (archived) "还没有归档星系" else "从新建一个星系开始")
    shown.forEach { g ->
        val policy = when (g.lockLevel) { "FIXED" -> "固定"; "CONFIRM" -> "结构变动需确认"; else -> "开放" }
        val edit = { start(g, if (archived) "恢复" else "管理") }
        MemoryTile(g.name, "${g.atomIds.size} 颗星 · $policy", selected?.id == g.id && action.isNotEmpty(),
            "memory.galaxy." + g.id, { if (archived) edit() else open(g.id) }, edit)
    }
    if (action.isEmpty()) return
    val g = selected
    if (action == "复核" && g != null) {
        GalaxyReviewDialog(g, rows, atoms, assistant) { message ->
            action = ""
            note = message
        }
        return
    }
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
                        FilledTonalButton({ action = "复核" }, Modifier.align(Alignment.CenterHorizontally),
                            enabled = g != null && g.lockLevel != "FIXED" && g.atomIds.isNotEmpty()) {
                            Text("交给 Aire 复核")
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
                if (note.isNotEmpty()) Text(note, color = MaterialTheme.colorScheme.error)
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
        FilterChip(duplicates, { duplicates = !duplicates }, { Text("查重") })
        TextButton({ selected = if (picked.size == rows.size) emptySet() else rows.mapTo(hashSetOf()) { it.id } },
            enabled = rows.isNotEmpty() && !busy) { Text(if (picked.size == rows.size && rows.isNotEmpty()) "取消全选" else "全选") }
    }
    Text("已选 ${picked.size}/${rows.size} · " + if (duplicates) "仅显示文字相同的原子" else "点选原子，长按编辑标签",
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (picked.isNotEmpty()) {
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
    if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary)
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
    val group = selection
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
                    "归类" -> Text("约 ${(group.size + 15) / 16} 批，每批最多 16 颗。每批可能多次调用模型。只补充星系归属，保留现有分类和长期摘要。")
                    "删除" -> Text("从记忆库删除所选原子，保留聊天原文。")
                    "重要" -> Text(if (unpin) "取消所选原子的置顶？" else "置顶所选原子，供记忆决策复核？")
                }
                group.take(4).forEach { Text(it.statement, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall) }
                if (group.size > 4) Text("另有 " + (group.size - 4) + " 条")
                if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.error)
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
                        selected = emptySet()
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

@Composable
private fun GalaxyReviewDialog(source: MemoryGalaxy, rows: List<MemoryGalaxy>, atoms: List<MemoryAtom>,
    assistant: Assistant, exit: (String) -> Unit) {
    val runtime = koinInject<RuntimeModelExecutor>()
    val store = koinInject<SettingsStore>()
    val db = koinInject<AppDatabase>()
    val service = koinInject<MemoryGalaxyService>()
    val repository = koinInject<AtomicMemoryRepository>()
    val edit = koinInject<MemoryAtomEditService>()
    val merge = koinInject<AtomMergeService>()
    val scope = rememberCoroutineScope()
    val library = source.memoryId
    var options by remember { mutableStateOf<List<StarReview>?>(null) }
    var offset by remember(source.id) { mutableIntStateOf(0) }
    var portion by remember(source.id) { mutableIntStateOf(80) }
    val ordered = remember(source.id, source.atomIds, atoms) {
        atoms.filter { it.id in source.atomIds }.sortedWith(compareBy({ it.statement.trim().lowercase() }, { it.id }))
    }
    val page = ordered.drop(offset).take(portion)
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var applying by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val enabled = assistant.enableMemory && assistant.atomizationModelEnabled
    val busy = job != null
    val changes = options.orEmpty()
    fun cancel() {
        if (!applying) {
            job?.cancel()
            exit("")
        }
    }
    SoftwareAlertDialog(onDismissRequest = { cancel() },
        title = { Text("复核「" + source.name + "」") },
        text = {
            Column(Modifier.heightIn(max = 410.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!enabled) Text("请先在原子提取设置中开启记忆和模型处理。")
                else if (options == null && !busy) {
                    Text("每批最多 16 颗，当前范围约 ${(page.size + 15) / 16} 批。模型按批调用，可随时停止。勾选后才改动，跳过固定星系。")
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
                    Text("第 ${if (page.isEmpty()) 0 else offset + 1}–${offset + page.size} 颗，共 ${ordered.size} 颗")
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                if (options != null && !busy && offset + page.size < ordered.size) {
                    TextButton(onClick = {
                        offset += page.size
                        options = null
                        chosen = emptySet()
                        status = ""
                    }) { Text("跳过本组建议，看下一组") }
                }
                if (changes.isNotEmpty()) {
                    TextButton(onClick = { chosen = if (chosen.size == changes.size) emptySet()
                        else changes.mapTo(mutableSetOf()) { it.atom.id } }, enabled = !busy) {
                        Text(if (chosen.size == changes.size) "取消全选" else "全选 · " + changes.size)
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
                                    Text(atom.statement, style = MaterialTheme.typography.bodyMedium)
                                    Text(when {
                                        proposal.move != null -> "移到「" + proposal.move.name + "」，保留其他归属"
                                        proposal.merge != null -> "保留上文及双方来源，合并这条记忆\n" + proposal.merge.statement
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
        dismissButton = { TextButton({ cancel() }, enabled = !applying) { Text(if (busy) "停止" else "关闭") } },
        confirmButton = {
            TextButton(enabled = enabled && !busy && (options == null || chosen.isNotEmpty()), onClick = {
                if (options == null) {
                    status = "正在读取星系"
                    job = scope.launch {
                        try {
                            val result = withContext(Dispatchers.IO) {
                                val scopes = repository.recallScopes(library)
                                auditGalaxy(runtime, store, assistant.id, source, rows, page.filter { it.id !in scopes }) { page, count ->
                                    withContext(Dispatchers.Main) { status = "Aire 正在复核 · 第 $page / $count 批" }
                                }
                            }
                            options = result
                            status = if (result.isEmpty()) "本次没有调整建议" else "请选择要应用的建议"
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { status = "复核未完成，请检查可整理的原子和模型连接。未改动记忆。" }
                        finally { job = null }
                    }
                } else {
                    val picked = changes.filter { it.atom.id in chosen }
                    applying = true
                    status = "正在核对版本并写入"
                    job = scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                val current = requireNotNull(store.awaitLoaded().getAssistantById(assistant.id))
                                check(current.enableMemory && current.memoryId == library)
                                db.withTransaction {
                                    val galaxies = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
                                    for (g in listOf(source) + picked.mapNotNull { it.move }) {
                                        val actual = galaxies.getValue(g.id)
                                        check(actual.revision == g.revision && actual.status == "ACTIVE" &&
                                            actual.lockLevel != "FIXED" && actual.name == g.name)
                                    }
                                    val originals = picked.flatMap { listOfNotNull(it.atom, it.merge) }
                                    val memberships = originals.associate { atom ->
                                        check(repository.getAtom(library, atom.id)?.updatedAt == atom.updatedAt)
                                        val ids = service.memberships(library, atom.id).map { it.galaxyId }
                                        check(source.id in ids && ids.none { galaxies[it]?.lockLevel == "FIXED" })
                                        atom.id to ids.filter { galaxies[it]?.status == "ACTIVE" }
                                    }
                                    for (proposal in picked) {
                                        val atom = proposal.atom
                                        when {
                                            proposal.move != null -> service.setMemberships(library, UniverseActor.User,
                                                atom.id, (memberships.getValue(atom.id) - source.id + proposal.move.id).distinct(),
                                                reason = "已确认的星系复核")
                                            proposal.merge != null -> merge.merge(library, atom.id,
                                                listOf(proposal.merge.id), atom.statement)
                                            else -> {
                                                val draft = MemoryAtomEditDraft.from(atom).copy(tags = requireNotNull(proposal.tags))
                                                check(edit.update(library, atom.id, atom.updatedAt, draft) is MemoryAtomEditResult.Success)
                                            }
                                        }
                                    }
                                    Unit
                                }
                            }
                            exit("已应用 " + picked.size + " 项调整")
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { status = "记忆版本、归属或引用存在冲突，本批未写入。请重新复核。" }
                        finally { job = null; applying = false }
                    }
                }
            }) { Text(if (options == null) "开始复核" else "确认 " + chosen.size + " 项") }
        })
}
