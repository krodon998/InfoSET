package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.DreamEdit
import me.rerere.rikkahub.data.repository.DreamMaintenance
import me.rerere.rikkahub.ui.components.ui.SetGlassSwitch
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Clock01

@Composable
internal fun DreamReceipts(library: String, actor: Assistant, atoms: List<MemoryAtom>, showHistory: Boolean = true) {
    val service = koinInject<DreamMaintenance>()
    val entries by remember(library) { service.receipts(library) }.collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var allowed by remember(library) { mutableStateOf<Boolean?>(null) }
    var open by remember(library) { mutableStateOf(false) }
    var busy by remember(library) { mutableStateOf(false) }
    var status by remember(library) { mutableStateOf("") }
    LaunchedEffect(library, actor.id) { allowed = withContext(Dispatchers.IO) { service.allowed(library, actor.id) } }
    fun runWrite(change: suspend () -> Unit, after: () -> Unit) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { change() }
                after()
            } catch (e: CancellationException) { throw e }
            catch (e: me.rerere.rikkahub.data.repository.DreamUndoUnavailable) { status = e.explanation }
            catch (_: Exception) { status = "记录、授权或来源已变化，保留现状。" }
            finally { busy = false }
        }
    }
    me.rerere.rikkahub.ui.components.ui.CardGroup {
      formItem {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("允许主动整理记忆")
        }
        SetGlassSwitch(allowed == true, { enabled ->
            runWrite({ service.setEnabled(library, enabled) }, { allowed = enabled; status = "" })
        }, enabled = allowed != null && !busy)
    }
      }
      formItem {
    listOf("rewrite" to "修订表述", "merge" to "合并原子",
        "move" to "调整归属", "retag" to "整理标签", "retire" to "删除无效记忆",
        "provenance" to "整理来源", "assign" to "归类").forEach { (operation, label) ->
        key(library, operation) {
            var enabled by remember { mutableStateOf(service.operationEnabled(library, operation)) }
            var expiry by remember { mutableStateOf(service.operationExpiry(library, operation)) }
            var choosing by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label)
                    expiry?.let { Text("至 " + android.text.format.DateFormat.format("MM-dd HH:mm", it),
                        style = MaterialTheme.typography.labelSmall) }
                }
                TextButton({ choosing = true }, enabled = allowed == true && !busy) { Text("期限") }
                SetGlassSwitch(allowed == true && enabled, { on ->
                    runWrite({ service.setOperation(library, operation, on) },
                        { enabled = on; expiry = null })
                }, enabled = allowed == true && !busy)
                DropdownMenu(choosing, { choosing = false }) {
                    listOf("持续启用" to null, "一小时" to 3600000L, "一天" to 86400000L).forEach { (title, duration) ->
                        DropdownMenuItem(text = { Text(title) }, onClick = {
                            choosing = false
                            val end = duration?.let { System.currentTimeMillis() + it }
                            runWrite({ service.setOperation(library, operation, true, end) },
                                { enabled = true; expiry = end })
                        })
                    }
                }
            }
        }
    }
      }
    }
    MemoryNotice(status) { status = "" }
    if (!showHistory) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        Text(entries.size.toString(), style = MaterialTheme.typography.labelSmall)
        IconButton(onClick = { open = true; status = "" }) {
            Icon(HugeIcons.Clock01, "整理记录与撤回 · " + entries.size)
        }
    }
    if (!open) return
    val source = remember(atoms) { atoms.associateBy { it.id } }
    SoftwareAlertDialog(onDismissRequest = { open = false },
        title = { Text("最近的整理") },
        text = {
            Column(Modifier.heightIn(max = 420.dp)) {
                if (entries.isEmpty()) Text("有实际改动时，回执会留在这里。")
                LazyColumn {
                    items(entries, key = { it.id }) { event ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                val label = DreamEdit.entries.firstOrNull { it.name == event.action }?.label ?: "整理"
                                Text(label + " · " + android.text.format.DateUtils.getRelativeTimeSpanString(event.occurredAt))
                                val text = event.targetRef?.let { source[it]?.statement }.orEmpty()
                                if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Text("回执 " + event.detail.orEmpty().take(8), style = MaterialTheme.typography.labelSmall)
                            }
                            if (event.result == "UNDONE") Text("已撤回")
                            else TextButton(onClick = {
                                runWrite({ service.undo(library, actor.id, event) }, { status = "已恢复原有记忆和归属" })
                            }, enabled = !busy) { Text("撤回") }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton({ open = false }) { Text("完成") } })
}
