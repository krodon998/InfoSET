package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Brush
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.RecoveryReconcileReason
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import me.rerere.rikkahub.data.repository.TaskList
import me.rerere.rikkahub.data.repository.TaskRepository
import me.rerere.rikkahub.data.repository.isOverdue
import me.rerere.rikkahub.data.repository.taskProgressById
import me.rerere.rikkahub.data.repository.TaskExecutionState
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.fadingScroll
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.data.repository.reviewRoutes
import org.koin.compose.koinInject

@Composable
internal fun TaskPage(
    repository: TaskRepository = koinInject(),
    actor: String = INFOSET_USER_ACTOR_ID,
    initialDay: String = "",
    scheduler: RecoverySchedulerRepository? = null,
    companionId: String? = null
) {
    val p = Infoset.palette
    val actionContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val fixedActionStatuses by me.rerere.rikkahub.data.repository.ScheduledLocalActions.statuses.collectAsStateWithLifecycle()
    val windowSettings by koinInject<me.rerere.rikkahub.data.datastore.SettingsStore>().settingsFlow.collectAsStateWithLifecycle()
    val windowReviews by me.rerere.rikkahub.data.repository.DiscountReviewQueue.rows.collectAsStateWithLifecycle()
    val hasWindowRoute = remember(windowSettings) { windowSettings.reviewRoutes().isNotEmpty() }
    var reviewingTask by rememberSaveable { mutableStateOf<String?>(null) }
    val fixedMcpReceipts by me.rerere.rikkahub.data.repository.ScheduledLocalActions.mcpReadReceipts.collectAsStateWithLifecycle()
    var openedMcpReceipt by rememberSaveable { mutableStateOf<String?>(null) }
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    var details by rememberSaveable { mutableStateOf("") }
    var repeat by rememberSaveable { mutableStateOf("") }
    var alert by rememberSaveable { mutableStateOf("") }
    var sortDue by rememberSaveable { mutableStateOf(true) }
    val tasks by remember(repository, actor, companionId) {
        val own = repository.observeOwned(actor)
        if (companionId == null || companionId == actor) {
            own
        } else {
            own.combine(repository.observeOwned(companionId)) { one, two -> (one + two).sortedByDescending { it.createdAt } }
        }
    }.collectAsStateWithLifecycle(initialValue = null)
    tasks?.firstOrNull { it.id == reviewingTask && it.ownerId == INFOSET_USER_ACTOR_ID }?.let { selectedTask ->
        me.rerere.rikkahub.ui.pages.setting.DiscountTaskReviewDialog(selectedTask, { reviewingTask = null })
    }
    fun owner(id: String) = requireNotNull(tasks?.firstOrNull { it.id == id }).ownerId
    val visibleReceiptKey = openedMcpReceipt?.takeIf { key ->
        tasks.orEmpty().any { it.ownerId + "/" + it.id == key }
    }
    visibleReceiptKey?.let { key ->
        fixedMcpReceipts[key]?.let { view ->
            SoftwareAlertDialog(
                onDismissRequest = { openedMcpReceipt = null },
                title = { Text("定时查询回执") },
                text = {
                    Column(Modifier.fadingScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(view.toolLabel)
                        Text(view.purpose)
                        Text(java.time.Instant.ofEpochMilli(view.receipt.checkedAt).atZone(ZoneId.systemDefault())
                            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
                        Text("回执：" + view.receipt.id)
                        when (view.receipt.result) {
                            "RETURNED" -> androidx.compose.foundation.text.selection.SelectionContainer {
                                Text(view.receipt.preview)
                            }
                            "EMPTY" -> Text("服务返回了空结果。")
                            "NON_TEXT" -> Text("服务返回非文本内容，未保存正文。")
                            else -> Text("服务返回错误，未保留错误正文。")
                        }
                        if (view.receipt.truncated) Text("仅保留有限文本预览；完整结果需有权重新查询。")
                    }
                },
                confirmButton = { TextButton(onClick = { openedMcpReceipt = null }) { Text("关闭") } },
            )
        }
    }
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
            delay(30000)
        }
    }
    var collapsed by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val progress = remember(tasks) { taskProgressById(tasks.orEmpty()) }
    val matching = tasks.orEmpty().filter { selected.includes(it, now) }.let { rows ->
        if (sortDue) rows.sortedBy { it.dueAt ?: Long.MAX_VALUE } else rows
    }
        .sortedBy { it.completedAt != null }
    val matchingIds = matching.mapTo(mutableSetOf()) { it.id }
    val byParent = matching.groupBy { it.parentTaskId }
    val depths = mutableMapOf<String, Int>()
    val visible = buildList<me.rerere.rikkahub.data.db.entity.TaskEntity> {
        val stack = ArrayDeque<Pair<me.rerere.rikkahub.data.db.entity.TaskEntity, Int>>()
        matching.filter { it.parentTaskId !in matchingIds }.asReversed().forEach { stack.addLast(it to 0) }
        while (stack.isNotEmpty()) {
            val (task, depth) = stack.removeLast()
            add(task)
            depths[task.id] = depth
            if (task.id !in
                collapsed
            ) {
                byParent[task.id].orEmpty().asReversed().forEach { stack.addLast(it to depth + 1) }
            }
        }
    }.sortedWith(compareBy<me.rerere.rikkahub.data.db.entity.TaskEntity> { it.completedAt != null }
        .thenByDescending { it.completedAt })
    val firstDone = visible.firstOrNull { it.completedAt != null }?.id
    var childParent by rememberSaveable { mutableStateOf<String?>(null) }
    var childTitle by rememberSaveable { mutableStateOf("") }
    var childId by rememberSaveable { mutableStateOf("") }
    var retireId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val requestPermission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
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
                        repository.create(owner(parent), childId, childTitle, parent)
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
                        repository.retire(owner(id), id, deleting)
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
                    OutlinedTextField(details, { details = it }, label = { Text("详情") })
                    OutlinedTextField(repeat, { repeat = it }, singleLine = true, label = { Text("每隔几天重复 · 留空关闭") })
                    OutlinedTextField(alert, { alert = it }, singleLine = true, label = { Text("提前分钟 · 0 准时，留空关闭") })
                    if (failed) Text("未能保存，请核对日期和时间。")
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && editTitle.isNotBlank(), onClick = {
                    if (alert.isNotBlank() && android.os.Build.VERSION.SDK_INT >= 33) {
                        requestPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                    submit {
                        repository.edit(
                            owner(id),
                            id,
                            editTitle,
                            scheduled.trim().takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
                            deadline.trim().takeIf { it.isNotEmpty() }?.replace(' ', 'T')?.let(LocalDateTime::parse),
                            ZoneId.of(zoneName), details, repeat.ifBlank { "0" }.toInt(),
                            alert.takeIf { it.isNotBlank() }?.toInt(), true
                        )
                        editing = null
                    }
                }) { Text("保存") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { editing = null }) { Text("取消") } }
        )
    }
    val tabBackdrop = if (still) null else rememberHazeState()
    Box(Modifier.fillMaxSize()) {
        if (tabBackdrop != null) {
            Box(Modifier.matchParentSize().hazeSource(tabBackdrop)
                .background(Brush.linearGradient(listOf(p.accent.copy(.17f), p.base, p.base, p.gold.copy(.06f)))))
        }
        FadingColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                LifeTabs(TaskList.entries.map { it.label }, selected.ordinal, "tasks.tabs", tabBackdrop, compact = true) { selected = TaskList.entries[it] }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        title,
                        { title = it },
                        Modifier.weight(1f),
                        enabled = !busy,
                        singleLine = true,
                        shape = CircleShape,
                        placeholder = { Text(if (actor == INFOSET_USER_ACTOR_ID) "添加待办" else "添加 Aire 的待办") }
                    )
                    FilledTonalButton(enabled = !busy && title.isNotBlank(), onClick = {
                        submit {
                            repository.create(actor, draftId, title, scheduled = initialDay.takeIf { it.isNotBlank() }?.let(LocalDate::parse))
                            title = ""
                            draftId = UUID.randomUUID().toString()
                            selected = TaskList.ALL
                        }
                    }) { Text("添加") }
                }
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.widthIn(max = 288.dp)) {
                        LifeTabs(listOf("按截止时间", "按创建时间"), if (sortDue) 0 else 1,
                            "tasks.sort", tabBackdrop, compact = true) { sortDue = it == 0 }
                    }
                }
                Text("未完成  ${matching.count{it.completedAt == null}}   ·   共 ${matching.size}", style = Infoset.type.label)
                if (failed && editing == null) Text("未能确认保存结果，请核对列表。")
            }
            if (visible.isEmpty()) item { Text(if (tasks == null) "读取中…" else "暂无待办") }
            items(visible, key = { it.id }) { task ->
                if (firstDone == task.id) Text("已解决", style = Infoset.type.label, color = p.ink2,
                    modifier = Modifier.padding(vertical = 8.dp))
                val finished = task.completedAt != null
                val tint = if (task.ownerId == INFOSET_USER_ACTOR_ID) p.accent else p.gold
                val lit by androidx.compose.animation.core.animateFloatAsState(
                    if (finished) 1f else 0f,
                    androidx.compose.animation.core.tween(if (still) 0 else 380),
                    label = "完成划线"
                )
                val moved = if (still) Modifier else Modifier.animateItem()
                Column(
                    moved.padding(start = (depths.getValue(task.id).coerceAtMost(4) * 12).dp)
                        .drawBehind {
                            val x = 8.dp.toPx()
                            val y = 23.dp.toPx()
                            drawLine(tint.copy(.25f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                            drawCircle(tint.copy(.11f + .17f * lit), 8.dp.toPx(), Offset(x, y))
                            drawCircle(tint, (3 + lit * 2).dp.toPx(), Offset(x, y))
                        }.padding(start = 24.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Top) {
                        val overdue = task.isOverdue(now)
                        Column(Modifier.weight(1f).padding(top = 9.dp)) {
                            Text(
                                task.title,
                                Modifier.drawWithContent {
                                    drawContent()
                                    if (lit > 0f) drawLine(tint, Offset(0f, center.y), Offset(size.width * lit, center.y), 1.2.dp.toPx(), StrokeCap.Round)
                                },
                                style = Infoset.type.body,
                                color = if (finished) p.ink2 else p.ink
                            )
                            val steps = progress[task.id]
                            val who = if (task.ownerId == INFOSET_USER_ACTOR_ID) "我" else "Aire"
                            val state = when (steps?.state) {
                                TaskExecutionState.DONE -> "已完成"
                                TaskExecutionState.IN_PROGRESS -> "进行中"
                                else -> "待完成"
                            }
                            Text(
                                if (steps?.hasChildren == true) "$who · $state · 子项 ${steps.done}/${steps.total}"
                                else "$who · $state",
                                style = Infoset.type.label,
                                color = tint,
                            )
                            task.details?.takeIf { it.isNotBlank() }?.let { Text(it, style = Infoset.type.bodySmall) }
                            fixedActionStatuses[task.ownerId + "/" + task.id]?.let { status ->
                                Text(status, style = Infoset.type.bodySmall)
                                val receiptKey = task.ownerId + "/" + task.id
                                if (receiptKey in fixedMcpReceipts) {
                                    TextButton(onClick = { openedMcpReceipt = receiptKey }) { Text("查看定时查询回执") }
                                }
                                if ("待执行" in status || "执行待核" in status) {
                                    TextButton(enabled = !busy, onClick = { submit {
                                        me.rerere.rikkahub.data.repository.ScheduledLocalActions.cancel(actionContext, task.ownerId, task.id)
                                    } }) { Text("取消定时动作") }
                                }
                            }
                            task.repeatDays?.takeIf { it > 0 }?.let { Text("每 $it 天", style = Infoset.type.bodySmall) }
                            task.remindMinutes?.let { Text("提前 $it 分钟提醒", style = Infoset.type.bodySmall) }
                            task.scheduledFor?.let { Text("计划 " + it, style = Infoset.type.bodySmall) }
                            task.dueAt?.let {
                                val time = Instant.ofEpochMilli(it).atZone(ZoneId.of(task.creationZone ?: "UTC"))
                                Text((if (overdue) "已逾期 " else "截止 ") + time.toLocalDateTime().toString().replace('T', ' '))
                            }
                        }
                        IconButton(modifier = Modifier.testTag("todo.edit." + task.id), enabled = !busy, onClick = {
                            failed = false
                            editTitle = task.title
                            details = task.details.orEmpty()
                            repeat = task.repeatDays?.takeIf { it > 0 }?.toString().orEmpty()
                            alert = task.remindMinutes?.toString().orEmpty()
                            scheduled = task.scheduledFor.orEmpty()
                            zoneName = task.creationZone ?: ZoneId.systemDefault().id
                            deadline =
                                task.dueAt?.let {
                                    Instant.ofEpochMilli(
                                        it
                                    ).atZone(ZoneId.of(zoneName)).toLocalDateTime().toString().replace('T', ' ')
                                }.orEmpty()
                            editing = task.id
                        }) { Icon(HugeIcons.Edit01, "编辑", Modifier.size(18.dp), tint = p.ink2) }
                        if (task.completedAt != null) {
                            Text("已完成", Modifier.testTag("todo.done." + task.id).padding(vertical = 14.dp), style = Infoset.type.label)
                        } else {
                            TextButton(
                                modifier = Modifier.testTag("todo.complete." + task.id),
                                enabled = !busy,
                                onClick = { submit { repository.complete(task.ownerId, task.id) } }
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
                            ) { Text("•••", Modifier.semantics { contentDescription = "任务操作" }, style = Infoset.type.label) }
                            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                                if (task.ownerId == INFOSET_USER_ACTOR_ID && (hasWindowRoute ||
                                        windowReviews.any { it.owner == task.ownerId && it.task == task.id })) {
                                    DropdownMenuItem(text = { Text("后台分析") }, onClick = {
                                        expanded = false; reviewingTask = task.id
                                    })
                                }
                                DropdownMenuItem(text = { Text("添加子项") }, onClick = {
                                    expanded = false
                                    childTitle = ""
                                    childId = UUID.randomUUID().toString()
                                    childParent = task.id
                                })
                                if (task.completedAt != null) {
                                    DropdownMenuItem(text = { Text("重新打开") }, onClick = {
                                        expanded = false
                                        submit { repository.reopen(task.ownerId, task.id) }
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
}
