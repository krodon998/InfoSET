package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.components.ui.SetGlassSwitch
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import org.koin.compose.koinInject

@Composable
internal fun WakeNotePanel(owner: String) = key(owner) {
    val tasks = koinInject<TaskRepository>()
    val context = LocalContext.current
    val notes = remember(owner, context) { WakeNotes(context, owner, tasks) }
    val rows by remember(owner) { tasks.observeOwned(owner) }.collectAsState(initial = emptyList())
    val visible = remember(rows) { wakeRows(owner, rows) }
    val revision by WakeNotes.version.collectAsState()
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var error by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    var limit by remember { mutableIntStateOf(10) }
    val scope = rememberCoroutineScope()
    val t = Infoset.type
    val p = Infoset.palette
    LaunchedEffect(revision, rows) {
        try { selected = notes.selected().map { it.id }.toSet() }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { error = "便签读取失败" }
    }
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IText("给醒来的我", t.title, Modifier.weight(1f))
        IText("${selected.size} / 6", t.label)
    }
    if (!expanded) visible.filter { it.id in selected }.take(6).forEach { row ->
        IText("· " + row.title, t.bodySmall, color = p.ink2)
    }
    if (expanded) {
        IText("将选中的公开待办在下一个压缩检查点带进主叙说。撤销、完成、归档或内容变动立即撤下。", t.bodySmall, color = p.ink2)
        if (visible.isEmpty()) IText("还没有可选的待办", t.bodySmall)
        visible.sortedByDescending { it.id in selected }.take(limit).forEach { row ->
            key(row.id) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    IText(row.title, t.bodySmall, Modifier.weight(1f))
                    SetGlassSwitch(row.id in selected, { include ->
                        scope.launch {
                            try { notes.change(row.id, include, row.wakeRef()); error = "" }
                            catch (cancel: CancellationException) { throw cancel }
                            catch (_: Exception) { error = "待办已变动或常亮位置已满" }
                        }
                    }, enabled = row.id in selected || selected.size < 6)
                }
            }
        }
        if (visible.size > limit) TextButton({ limit += 12 }) { IText("更多待办", t.label) }
        if (error.isNotBlank()) IText(error, t.bodySmall)
    }
}
