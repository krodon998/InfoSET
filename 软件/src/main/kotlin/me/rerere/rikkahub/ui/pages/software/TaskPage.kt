package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.*
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import me.rerere.rikkahub.data.repository.RecoveryReconcileReason
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.TaskList
import me.rerere.rikkahub.data.repository.TaskRepository
import me.rerere.rikkahub.data.repository.isOverdue
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.fadingScroll
import org.koin.compose.koinInject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

@Composable
internal fun TaskPage(repository: TaskRepository = koinInject(), actor:String=INFOSET_USER_ACTOR_ID,
    initialDay:String="", scheduler:RecoverySchedulerRepository?=null) {
    var details by rememberSaveable { mutableStateOf("") }
    var repeat by rememberSaveable { mutableStateOf("") }
    var alert by rememberSaveable { mutableStateOf("") }
    var sortDue by rememberSaveable { mutableStateOf(true) }
    val tasks by remember(
        repository
    ) { repository.observeOwned(actor) }.collectAsStateWithLifecycle(initialValue = null)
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
    var collapsed by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val matching = tasks.orEmpty().filter { selected.includes(it, now) }.let { rows ->
        if(sortDue) rows.sortedBy { it.dueAt ?: Long.MAX_VALUE } else rows
    }
    val matchingIds = matching.mapTo(mutableSetOf()) { it.id }
    val byParent = matching.groupBy { it.parentTaskId }
    val depths = mutableMapOf<String, Int>()
    val visible = buildList {
        val stack = ArrayDeque<Pair<me.rerere.rikkahub.data.db.entity.TaskEntity, Int>>()
        matching.filter { it.parentTaskId !in matchingIds }.asReversed().forEach { stack.addLast(it to 0) }
        while (stack.isNotEmpty()) {
            val (task, depth) = stack.removeLast()
            add(task)
            depths[task.id] = depth
            if (task.id !in
                collapsed) {
                byParent[task.id].orEmpty().asReversed().forEach { stack.addLast(it to depth + 1) }
            }
        }
    }
    var childParent by rememberSaveable { mutableStateOf<String?>(null) }
    var childTitle by rememberSaveable { mutableStateOf("") }
    var childId by rememberSaveable { mutableStateOf("") }
    var retireId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val requestPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    val scope = rememberCoroutineScope()
    fun submit(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                action()
                scheduler?.reconcile(RecoveryReconcileReason.APP_START)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }
    childParent?.let { parent ->
        SoftwareAlertDialog(
            onDismissRequest = { if (!busy) childParent = null },
            title = { Text("添加子项") },
            text = { OutlinedTextField(childTitle, { childTitle = it }, singleLine = true, label = { Text("子项名称") }) },
            confirmButton = {
                TextButton(enabled = !busy && childTitle.isNotBlank(), onClick = {
                    submit {
                        repository.create(actor, childId, childTitle, parent)
                        collapsed = ArrayList(collapsed - parent)
                        childParent = null
                    }
                }) { Text("创建") }
            },
            dismissButton = { TextButton(onClick = { childParent = null }) { Text("取消") } }
        )
    }
    retireId?.let { id ->
        val action = if (deleting) "删除" else "归档"
        SoftwareAlertDialog(
            onDismissRequest = { if (!busy) retireId = null },
            title = { Text("确认" + action + "这项待办？") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    submit {
                        repository.retire(actor, id, deleting)
                        retireId = null
                    }
                }) { Text(action) }
            },
            dismissButton = { TextButton(onClick = { retireId = null }) { Text("取消") } }
        )
    }
    editing?.let { id ->
        SoftwareAlertDialog(
            onDismissRequest = { if (!busy) editing = null },
            title = { Text("编辑待办") },
            text = {
                Column(Modifier.fadingScroll(rememberScrollState())) {
                    Text("时间按 " + zoneName)
                    OutlinedTextField(editTitle, { editTitle = it }, singleLine = true, label = { Text("任务名称") })
                    OutlinedTextField(
                        scheduled,
                        { scheduled = it },
                        singleLine = true,
                        label = { Text("计划日期 YYYY-MM-DD") }
                    )
                    OutlinedTextField(
                        deadline,
                        { deadline = it },
                        singleLine = true,
                        label = { Text("截止 YYYY-MM-DD HH:mm") }
                    )
                    OutlinedTextField(details,{details=it},label={Text("详情")})
                    OutlinedTextField(repeat,{repeat=it},singleLine=true,label={Text("每隔几天重复 · 留空关闭")})
                    OutlinedTextField(alert,{alert=it},singleLine=true,label={Text("提前分钟 · 0 准时，留空关闭")})
                    if (failed) Text("未能保存，请核对日期和时间。")
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && editTitle.isNotBlank(), onClick = {
                    if (alert.isNotBlank() && android.os.Build.VERSION.SDK_INT>=33)
                        requestPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    submit {
                        repository.edit(
                            actor,
                            id,
                            editTitle,
                            scheduled.trim().takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
                            deadline.trim().takeIf { it.isNotEmpty() }?.replace(' ', 'T')?.let(LocalDateTime::parse),
                            ZoneId.of(zoneName), details, repeat.ifBlank { "0" }.toInt(),
                            alert.takeIf { it.isNotBlank() }?.toInt(),true
                        )
                        editing = null
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { editing = null }) { Text("取消") } }
        )
    }
    FadingColumn(
        Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Text(if(actor==INFOSET_USER_ACTOR_ID) "待办" else "Aire 的待办", Modifier.weight(1f), style=MaterialTheme.typography.headlineSmall)
                TextButton(onClick={sortDue=!sortDue}) {Text(if(sortDue) "按截止时间" else "按创建时间")}
            }
            OutlinedTextField(title, { title = it }, enabled = !busy, singleLine = true, label = { Text("任务名称") })
            Button(enabled = !busy && title.isNotBlank(), onClick = {
                submit {
                    repository.create(actor, draftId, title,scheduled=initialDay.takeIf { it.isNotBlank() }?.let(LocalDate::parse))
                    title = ""
                    draftId = UUID.randomUUID().toString()
                }
            }) { Text("创建待办") }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TaskList.entries.forEach { list ->
                    FilterChip(modifier = Modifier.testTag(
                        "todo.list." + list.name
                    ), selected = selected == list, onClick = {
                        selected =
                            list
                    }, label = { Text(list.label) })
                }
            }
            if (failed && editing == null) Text("未能确认保存结果，请核对列表。")
        }
        if (visible.isEmpty()) item { Text(if (tasks == null) "读取中…" else "暂无待办") }
        items(visible, key = { it.id }) { task ->
            Column(Modifier.padding(start = (depths.getValue(task.id).coerceAtMost(4) * 10).dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val overdue = task.isOverdue(now)
                    Column(Modifier.weight(1f)) {
                        Text(task.title, color = if (overdue &&
                            selected == TaskList.PLANNED) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        })
                        task.details?.takeIf { it.isNotBlank() }?.let { Text(it) }
                        task.repeatDays?.takeIf { it>0 }?.let { Text("每 $it 天") }
                        task.remindMinutes?.let { Text("提前 $it 分钟提醒") }
                        task.scheduledFor?.let { Text("计划 " + it) }
                        task.dueAt?.let {
                            val time = Instant.ofEpochMilli(it).atZone(ZoneId.of(task.creationZone))
                            Text((if (overdue) "已逾期 " else "截止 ") + time.toLocalDateTime().toString().replace('T', ' '))
                        }
                    }
                    TextButton(modifier = Modifier.testTag("todo.edit." + task.id), enabled = !busy, onClick = {
                        failed = false
                        editTitle = task.title
                        details=task.details.orEmpty()
                        repeat=task.repeatDays?.takeIf { it>0 }?.toString().orEmpty()
                        alert=task.remindMinutes?.toString().orEmpty()
                        scheduled = task.scheduledFor.orEmpty()
                        zoneName = task.creationZone ?: ZoneId.systemDefault().id
                        deadline =
                            task.dueAt?.let {
                                Instant.ofEpochMilli(
                                    it
                                ).atZone(ZoneId.of(zoneName)).toLocalDateTime().toString().replace('T', ' ')
                            }.orEmpty()
                        editing = task.id
                    }) { Text("编辑") }
                    if (task.completedAt != null) {
                        Text("已完成", Modifier.testTag("todo.done." + task.id))
                    } else {
                        TextButton(
                            modifier = Modifier.testTag("todo.complete." + task.id),
                            enabled = !busy,
                            onClick = { submit { repository.complete(actor, task.id) } }
                        ) {
                            Text("完成")
                        }
                    }
                }
                var expanded by remember { mutableStateOf(false) }
                Row {
                    if (!byParent[task.id].isNullOrEmpty()) {
                        TextButton(onClick = {
                            collapsed =
                                ArrayList(if (task.id in collapsed) collapsed - task.id else collapsed + task.id)
                        }) { Text(if (task.id in collapsed) "展开子项" else "折叠子项") }
                    }
                    Box {
                        TextButton(
                            modifier = Modifier.testTag("todo.actions." + task.id),
                            onClick = { expanded = true }
                        ) { Text("任务操作") }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            DropdownMenuItem(text = { Text("添加子项") }, onClick = {
                                expanded = false
                                childTitle = ""
                                childId = UUID.randomUUID().toString()
                                childParent =
                                    task.id
                            })
                            if (task.completedAt != null) {
                                DropdownMenuItem(text = { Text("重新打开") }, onClick = {
                                    expanded = false
                                    submit { repository.reopen(actor, task.id) }
                                })
                            }
                            val leaf = tasks.orEmpty().none { it.parentTaskId == task.id }
                            listOf(false, true).forEach { delete ->
                                DropdownMenuItem(text = {
                                    Text(
                                        if (delete) "删除" else "归档"
                                    )
                                }, enabled = leaf, onClick = {
                                    expanded = false
                                    deleting = delete
                                    retireId = task.id
                                })
                            }
                        }
                    }
                }
            }
        }
    }
}
