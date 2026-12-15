package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CutCornerShape
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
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
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject
import java.util.UUID
import kotlin.math.roundToInt

@Composable
internal fun AtomQueueSettings(actor: Assistant, update: (Assistant) -> Unit) {
    val context = LocalContext.current.applicationContext
    val archive = koinInject<ConversationRepository>()
    val service = koinInject<AtomMergeService>()
    val scope = rememberCoroutineScope()
    var tab by remember(actor.id, actor.memoryId) { mutableStateOf("") }
    var page by remember { mutableIntStateOf(0) }
    var selected by remember(actor.id, actor.memoryId, tab) { mutableStateOf<String?>(null) }
    val palette = Infoset.palette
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
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        Row {
            TextButton({ tab = "窗口与审阅" }) { Text("窗口与审阅") }
            TextButton({ tab = "工具授权与记录" }) { Text("工具授权与记录") }
        }
    }
    if (tab.isBlank()) return
    SoftwareAlertDialog(
        onDismissRequest = { if (selected != null) selected = null else tab = "" },
        title = { Text(if (selected != null) "窗口记忆" else if (tab == "窗口与审阅") "最近窗口" else tab) },
        dismissButton = { if (selected != null) TextButton({ selected = null }) { Text("返回窗口") } },
        confirmButton = { TextButton({ tab = "" }) { Text("关闭") } },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (note.isNotBlank()) Text(note, color = MaterialTheme.colorScheme.primary)
                if (tab == "工具授权与记录") {
                    val book by produceState(GrantBook(), busy, tab) {
                        value =
                            withContext(Dispatchers.IO) { ToolGrants.read(context) }
                    }
                    val grants = book.keys.filter { it.actor == actor.id.toString() }
                    if (grants.isEmpty()) Text("这个助手还没有可撤销的工具授权。")
                    grants.forEach { grant ->
                        val target = grant.target
                        Text(
                            "${target.tool} · ${target.action}\n${target.scope} · ${grant.project ?: "无项目"}\n${grant.library}"
                        )
                        TextButton({
                            runAction {
                                ToolGrants.record(context, grant, "撤销")
                                "已撤销"
                            }
                        }, enabled = !busy) {
                            Text(if (grant.session == null) "撤销始终允许" else "撤销会话授权")
                        }
                    }
                    HorizontalDivider()
                    Text("最近的授权与使用", style = MaterialTheme.typography.titleSmall)
                    book.audit.filter {
                        it.startsWith(
                            "${actor.id}|"
                        )
                    }.forEach { Text(it.substringAfter('|'), style = MaterialTheme.typography.bodySmall) }
                } else {
                    key(page, actor.id, actor.memoryId) {
                    val result by produceState<Pair<ConversationPageResult, Map<String, AtomCursor>>?>(
                        null,
                        page,
                        revision
                    ) {
                        value = withContext(Dispatchers.IO) {
                            val list = archive.atomizationWindows(actor.id, page)
                            list to
                                list.items.associate {
                                    it.id.toString() to
                                        AtomQueue.read(context, actor, it.id.toString())
                                }
                        }
                    }
                    val enabled = !busy && actor.enableMemory && actor.atomizationEnabled
                    if (!enabled && !busy) Text("打开记忆和窗口提取后可以开始整理。")
                    result?.let { (list, cursors) ->
                        if (selected == null) {
                            Text(if (list.items.isEmpty()) "这里还没有窗口" else "点进一个窗口，提取或审阅它的记忆。")
                            list.items.forEachIndexed { number, window ->
                                val id = window.id.toString()
                                val cursor = cursors.getValue(id)
                                val shape = CutCornerShape(topEnd = 14.dp, bottomStart = 7.dp)
                                Surface(
                                    onClick = { selected = id },
                                    color = palette.sheet, shape = shape,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.hairlineGlass(shape, palette, .75f, 3.dp).padding(14.dp)) {
                                        Text("✦  " + (page + number + 1).toString().padStart(2, '0') + "    " + window.title.ifBlank { "未命名窗口" },
                                            color = palette.ink, style = MaterialTheme.typography.titleSmall)
                                        Text("${cursor.status}   ·   待审 ${cursor.pending.size}   ·   已读 ${cursor.position} 条",
                                            color = palette.accent, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            Row {
                            TextButton({ page = (page - 10).coerceAtLeast(0) }, enabled = page > 0) { Text("上一页") }
                            TextButton(
                                { list.nextOffset?.let { page = it } },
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
                            HorizontalDivider()
                            Text(window.title.ifBlank { "未命名窗口" }, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${cursor.status} · 处理到第 ${cursor.position} 条 · 跳过 ${cursor.skipped} · 待审 ${cursor.pending.size}"
                            )
                            if (actor.atomizationTrigger != "manual") TextButton({
                                update(actor.copy(atomizationWindow = if (actor.atomizationWindow == id) null else id))
                            }) { Text(if (actor.atomizationWindow == id) "已限定此窗口 · 恢复全部" else "仅自动整理此窗口") }
                            TextButton({
                                change { it.copy(paused = !it.paused, status = if (it.paused) "已恢复" else "已暂停") }
                            }, enabled = !busy) { Text(if (cursor.paused) "恢复此窗口" else "暂停此窗口") }
                            cursor.failures.lastOrNull()?.let { Text(it) }
                            TextButton({
                                runAction {
                                    AtomQueue.enqueue(context, window.id, true)
                                    "已排队"
                                }
                            }, enabled = enabled && !cursor.paused) { Text(if (cursor.status.contains("失败") || cursor.status.contains("重试")) "重试" else "提取此窗口的新消息") }
                            if (cursor.position > 0 && cursor.pending.isEmpty() && cursor.writing.isEmpty()) {
                                TextButton({ change { it.copy(position = 0, anchor = null, status = "待重新提取") } },
                                    enabled = !busy) { Text("从头重读此窗口 · 保留已有记忆") }
                            }
                            if (cursor.writing.isNotEmpty()) {
                                Text("有待恢复的批次，可继续回填。")
                            } else if (cursor.pending.isNotEmpty()) {
                                val choices = cursor.pending.take(200)
                                var checked by remember(id, choices) { mutableStateOf(emptySet<AtomCandidate>()) }
                                val batch = choices.filter { it in checked }
                                TextButton({ checked = if (checked.isEmpty()) choices.filterNot { it.conflict }.toSet() else emptySet() }) {
                                    Text(if (checked.isEmpty()) "勾选无冲突项" else "取消勾选")
                                }
                                val updates = batch.filter { it.action == "update" }.map { it.target }
                                val unique = updates.size == updates.distinct().size
                                if (!unique) Text("同一条记忆有多个更新，请先跳过不保留的版本。")
                                choices.forEach { item ->
                                    val action = when (item.action) {
                                        "create" -> "新增"
                                        "update" -> "更新"
                                        else -> "合并来源"
                                    }
                                    HorizontalDivider()
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(item in checked, { select ->
                                            checked = if (select) checked + item else checked - item
                                        }, enabled = !busy)
                                        Text((if (item.conflict) "冲突 · " else "") + action + " · " + item.fact,
                                            modifier = Modifier.weight(1f))
                                    }
                                    Text(item.tags.joinToString("   ") { "#$it" }, color = palette.accent,
                                        style = MaterialTheme.typography.labelSmall)
                                    item.target?.let { target ->
                                        Text(
                                            "对应记忆 · $target",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                    TextButton(
                                        { change { it.copy(pending = it.pending - item, skipped = it.skipped + 1) } },
                                        enabled = !busy
                                    ) { Text("跳过这条") }
                                }
                                TextButton({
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
                                }, enabled = enabled && unique && batch.isNotEmpty()) { Text("批准这 ${batch.size} 条并一起提交") }
                            }
                            cursor.receipts.asReversed().forEach { receipt ->
                                TextButton({
                                    change {
                                        service.undo(actor.memoryId, receipt, "memory_atom_batch")
                                        it.copy(receipts = it.receipts - receipt, status = "已回滚")
                                    }
                                }, enabled = !busy) { Text("回滚批次 · ${receipt.take(8)}") }
                            }
                        }
                    }
                    }
                }
            }
        }
    )
}
