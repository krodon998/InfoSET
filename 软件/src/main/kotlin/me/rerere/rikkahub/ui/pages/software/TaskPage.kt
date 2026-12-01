package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import me.rerere.rikkahub.data.repository.TaskList
import me.rerere.rikkahub.data.repository.isOverdue
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.TaskRepository
import org.koin.compose.koinInject

@Composable
internal fun TaskPage(repository: TaskRepository = koinInject()) {
    val actor = INFOSET_USER_ACTOR_ID
    val tasks by remember(repository) { repository.observeOwned(actor) }.collectAsStateWithLifecycle(initialValue = null)
    var title by rememberSaveable { mutableStateOf("") }
    var draftId by rememberSaveable { mutableStateOf(UUID.randomUUID().toString()) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(TaskList.ALL) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var editTitle by rememberSaveable { mutableStateOf("") }
    var scheduled by rememberSaveable { mutableStateOf("") }
    var deadline by rememberSaveable { mutableStateOf("") }
    var zoneName by rememberSaveable { mutableStateOf("UTC") }
    val now by produceState(initialValue = Instant.now()) {
        while (true) {
            value = Instant.now()
            delay(1000)
        }
    }
    val visible = tasks.orEmpty().filter { selected.includes(it, now) }
    val scope = rememberCoroutineScope()
    fun submit(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    editing?.let { id ->
        AlertDialog(onDismissRequest = { if (!busy) editing = null }, title = { Text("编辑待办") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("时间按 " + zoneName)
                    OutlinedTextField(editTitle, { editTitle = it }, singleLine = true, label = { Text("任务名称") })
                    OutlinedTextField(scheduled, { scheduled = it }, singleLine = true, label = { Text("计划日期 YYYY-MM-DD") })
                    OutlinedTextField(deadline, { deadline = it }, singleLine = true, label = { Text("截止 YYYY-MM-DD HH:mm") })
                    if (failed) Text("未能保存，请核对日期和时间。")
                }
            }, confirmButton = { TextButton(enabled = !busy && editTitle.isNotBlank(), onClick = {
                submit {
                    repository.edit(actor, id, editTitle, scheduled.trim().takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
                        deadline.trim().takeIf { it.isNotEmpty() }?.replace(' ', 'T')?.let(LocalDateTime::parse), ZoneId.of(zoneName))
                    editing = null
                }
            }) { Text("保存") } }, dismissButton = { TextButton(enabled = !busy, onClick = { editing = null }) { Text("取消") } })
    }
    LazyColumn(Modifier.fillMaxSize().safeDrawingPadding(), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("待办", style = MaterialTheme.typography.headlineMedium)
            OutlinedTextField(title, { title = it }, enabled = !busy, singleLine = true, label = { Text("任务名称") })
            Button(enabled = !busy && title.isNotBlank(), onClick = {
                submit {
                    repository.create(actor, draftId, title)
                    title = ""
                    draftId = UUID.randomUUID().toString()
                }
            }) { Text("创建待办") }
            Row {
                TaskList.entries.forEach { list ->
                    FilterChip(modifier = Modifier.testTag("todo.list." + list.name), selected = selected == list, onClick = { selected = list }, label = { Text(list.label) })
                }
            }
            if (failed && editing == null) Text("未能确认保存结果，请核对列表。")
        }
        if (visible.isEmpty()) item { Text(if (tasks == null) "读取中…" else "暂无待办") }
        items(visible, key = { it.id }) { task ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val overdue = task.isOverdue(now)
                Column(Modifier.weight(1f)) {
                    Text(task.title, color = if (overdue && selected == TaskList.PLANNED) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                    task.scheduledFor?.let { Text("计划 " + it) }
                    task.dueAt?.let {
                        val time = Instant.ofEpochMilli(it).atZone(ZoneId.of(task.creationZone))
                        Text((if (overdue) "已逾期 " else "截止 ") + time.toLocalDateTime().toString().replace('T', ' '))
                    }
                }
                TextButton(modifier = Modifier.testTag("todo.edit." + task.id), enabled = !busy, onClick = {
                    failed = false
                    editTitle = task.title
                    scheduled = task.scheduledFor.orEmpty()
                    zoneName = task.creationZone ?: ZoneId.systemDefault().id
                    deadline = task.dueAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.of(zoneName)).toLocalDateTime().toString().replace('T', ' ') }.orEmpty()
                    editing = task.id
                }) { Text("编辑") }
                if (task.completedAt != null) Text("已完成", Modifier.testTag("todo.done." + task.id))
                else TextButton(modifier = Modifier.testTag("todo.complete." + task.id), enabled = !busy, onClick = { submit { repository.complete(actor, task.id) } }) {
                    Text("完成")
                }
            }
        }
    }
}
