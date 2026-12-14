package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.*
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
    var note by remember(tab) { mutableStateOf("") }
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
            Text("每 ${interval.roundToInt()} 条消息、生成摘要或关闭窗口时，在本机整理你写过的内容。", style = MaterialTheme.typography.bodySmall)
            Slider(
                interval,
                { interval = it },
                valueRange = 1f..100f,
                steps = 98,
                onValueChangeFinished = { update(actor.copy(atomizationInterval = interval.roundToInt())) }
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("自动保存高置信度的新记忆，冲突留给我审阅", Modifier.weight(1f))
                Switch(actor.autoCommitAtoms, { update(actor.copy(autoCommitAtoms = it)) })
            }
        }
        Row {
            TextButton({ tab = "窗口与审阅" }) { Text("窗口与审阅") }
            TextButton({ tab = "工具授权与记录" }) { Text("工具授权与记录") }
        }
    }
    if (tab.isBlank()) return
    SoftwareAlertDialog(
        onDismissRequest = { tab = "" },
        title = { Text(tab) },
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
                    val result by produceState<Pair<ConversationPageResult, Map<String, AtomCursor>>?>(
                        null,
                        page,
                        revision
                    ) {
                        value = withContext(Dispatchers.IO) {
                            val list = archive.getConversationsOfAssistantPage(actor.id, page, 10)
                            list to
                                list.items.associate {
                                    it.id.toString() to
                                        AtomQueue.read(context, actor, it.id.toString())
                                }
                        }
                    }
                    val enabled = !busy && actor.enableMemory && actor.atomizationEnabled
                    if (!enabled && !busy) Text("打开记忆和窗口提取后可以回填。")
                    result?.let { (list, cursors) ->
                        Row {
                            TextButton({ page = (page - 10).coerceAtLeast(0) }, enabled = page > 0) { Text("上一页") }
                            TextButton(
                                { list.nextOffset?.let { page = it } },
                                enabled = list.nextOffset != null
                            ) { Text("下一页") }
                            TextButton({
                                runAction {
                                    list.items.forEach { AtomQueue.enqueue(context, it.id, true) }
                                    "本页已排队"
                                }
                            }, enabled = enabled) { Text("回填本页") }
                        }
                        list.items.forEach { window ->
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
                            cursor.failures.lastOrNull()?.let { Text(it) }
                            TextButton({
                                runAction {
                                    AtomQueue.enqueue(context, window.id, true)
                                    "已排队"
                                }
                            }, enabled = enabled) { Text("继续回填") }
                            if (cursor.writing.isNotEmpty()) {
                                Text("有待恢复的批次，可继续回填。")
                            } else if (cursor.pending.isNotEmpty()) {
                                val batch = cursor.pending.take(200)
                                val updates = batch.filter { it.action == "update" }.map { it.target }
                                val unique = updates.size == updates.distinct().size
                                if (!unique) Text("同一条记忆有多个更新，请先跳过不保留的版本。")
                                batch.forEach { item ->
                                    val action = when (item.action) {
                                        "create" -> "新增"
                                        "update" -> "更新"
                                        else -> "合并来源"
                                    }
                                    Text((if (item.conflict) "冲突 · " else "") + action + " · " + item.statement)
                                    Text(item.source, style = MaterialTheme.typography.labelSmall)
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
                                            pending = it.pending.drop(batch.size)
                                        )
                                        AtomQueue.finish(context, actor, id, ready, archive, service)
                                    }
                                }, enabled = enabled && unique) { Text("批准这 ${batch.size} 条并一起提交") }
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
    )
}
