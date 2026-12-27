package me.rerere.rikkahub.ui.pages.software

import androidx.compose.runtime.saveable.rememberSaveable
import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.text.BasicTextField
import me.rerere.rikkahub.ui.components.ui.SetGlassSwitch
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Notification01
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.CalendarEvent
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass

private val tones = listOf(Color(0xffe5c56b), Color(0xff7bbde0), Color(0xff87cda2), Color(0xffe6ac74), Color(0xffdc949f))
private val toneNames = listOf("浅黄", "雾蓝", "薄荷", "杏橙", "淡粉")
private enum class AgendaAction { EDIT, CHILD, ARCHIVE, COLOR, NOTICE, REMOVE, CREATE }

@Composable
internal fun AgendaPreview(row: AgendaRow, visit: () -> Unit) {
    val p = Infoset.palette
    val mine = row.owner == INFOSET_USER_ACTOR_ID
    val ink = if (mine) p.accent else p.gold
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(18.dp))
        .background(tones.getOrElse(row.swatch) { p.accent }.copy(if (p.night) .12f else .21f))
        .clickable(remember { MutableInteractionSource() }, GlassPress(Infoset.env.reducedMotion, ink), onClickLabel = "前往日程") { visit() }.padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(if (row.event?.allDay == true) "全天" else if (row.task != null && row.day != row.due?.toLocalDate()) "进行中" else row.due?.toLocalTime()?.toString()?.take(5) ?: "待办",
            Modifier.widthIn(min = 58.dp), color = ink, style = Infoset.type.title)
        Box(Modifier.width(3.dp).height(31.dp).background(ink, CircleShape))
        Column(Modifier.weight(1f).padding(start = 11.dp)) {
            Text(row.title, style = Infoset.type.body, color = if (row.done) p.ink2 else p.ink,
                textDecoration = if (row.done) TextDecoration.LineThrough else null)
            if (row.details.isNotBlank()) Text(row.details, maxLines = 2, style = Infoset.type.bodySmall)
            val deadline = row.due?.takeIf { row.task != null }?.format(DateTimeFormatter.ofPattern("M 月 d 日 HH:mm 截止"))
            Text(listOfNotNull(if (mine) "隐" else "Aire", deadline).joinToString(" · "), style = Infoset.type.label, color = p.ink2)
        }
        if (row.notice != null) Icon(HugeIcons.Notification01, "有提醒", Modifier.size(17.dp), tint = ink)
    }
}

@Composable
internal fun AgendaBoard(
    events: List<CalendarEvent>, tasks: List<TaskEntity>, day: LocalDate, today: LocalDate, query: String,
    filter: TaskList, byDate: Boolean, still: Boolean, db: AppDatabase, repo: TaskRepository,
    scheduler: RecoverySchedulerRepository, defaultOwner: String,
    focusKey: String? = null, reset: () -> Unit
) {
    val p = Infoset.palette
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val list = rememberLazyListState()
    var action by remember { mutableStateOf<AgendaAction?>(null) }
    var target by remember { mutableStateOf<AgendaRow?>(null) }
    var reveal by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val toaster = LocalToaster.current
    val progress = remember(tasks) { taskProgressById(tasks) }
    val spotlight = remember { Animatable(0f) }
    var collapsed by remember { mutableStateOf(setOf<String>()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) toaster.show("提醒已保存，开启通知权限后才能收到")
        else scope.launch {
            try { scheduler.reconcile(RecoveryReconcileReason.APP_START) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { toaster.show("内容已保存，提醒需要重新排程") }
        }
    }
    val rows = remember(events, tasks, day, query, filter, today, byDate) {
        scheduleCards(events, tasks, day, query, filter, Instant.now(), byDate)
    }
    val children = remember(tasks) { tasks.groupBy { it.parentTaskId } }
    val parentsInView = remember(rows) { rows.mapNotNullTo(hashSetOf()) { it.task?.parentTaskId } }
    // Recurring events persist completed dates, not a completion timestamp.
    // Keep the order of gestures separate from the repository's completion truth.
    var latest by rememberSaveable(day.toString()) { mutableStateOf(arrayListOf<String>()) }
    val tree = remember(rows, collapsed, query, latest) {
        val parents = rows.mapNotNull { it.task?.id }.toSet()
        val groups = rows.filter { it.task != null }.groupBy { it.task?.parentTaskId }
        val pending = ArrayDeque<Pair<AgendaRow, Int>>()
        rows.asReversed().filter { it.task?.parentTaskId !in parents }.forEach { pending.addLast(it to 0) }
        buildList<Pair<AgendaRow, Int>> {
            while (pending.isNotEmpty()) {
                val (row, depth) = pending.removeLast()
                add(row to depth)
                if (row.task != null && (query.isNotBlank() || row.id !in collapsed)) {
                    groups[row.id].orEmpty().asReversed().forEach { pending.addLast(it to depth + 1) }
                }
            }
        }.sortedWith(compareBy<Pair<AgendaRow, Int>> { it.first.done }
            .thenBy { (row, _) -> if (row.done) latest.indexOf(row.key).takeIf { it >= 0 } ?: Int.MAX_VALUE else 0 }
            .thenByDescending { it.first.task?.completedAt ?: 0L })
    }
    val firstDone = tree.firstOrNull { it.first.done }?.first?.key
    // Keep navigation from a preview attached to its source table + id.
    // Completing or editing the row must not send the viewport back to it.
    LaunchedEffect(day, query, filter, byDate, focusKey) {
        reveal = null
        val index = tree.indexOfFirst { it.first.key == focusKey }
        spotlight.snapTo(0f)
        list.scrollToItem(index.coerceAtLeast(0))
        if (index >= 0) {
            spotlight.snapTo(1f)
            kotlinx.coroutines.delay(500)
            spotlight.animateTo(0f, tween(if (still) 0 else 650))
        }
    }
    BackHandler(enabled = reveal != null) { reveal = null }
    fun show(row: AgendaRow?, operation: AgendaAction) {
        if (busy) return
        reveal = null
        target = row
        failed = false
        action = operation
    }
    fun dismiss() { if (!busy) { action = null; failed = false; target = null } }
    fun submit(notifying: Boolean = false, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                block()
                action = null
                target = null
                reveal = null
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (notifying && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                try {
                    scheduler.reconcile(RecoveryReconcileReason.APP_START)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { toaster.show("内容已保存，提醒需要重新排程") }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (action == null) toaster.show("保存失败，请再试一次") else failed = true
            }
            finally { busy = false }
        }
    }
    val current = target
    val which = action
    if (which == AgendaAction.CREATE || which == AgendaAction.EDIT || which == AgendaAction.CHILD) {
        val child = which == AgendaAction.CHILD
        val old = current.takeIf { which == AgendaAction.EDIT }
        val owner = current?.owner ?: defaultOwner
        val draftId = remember(which, current?.key) { UUID.randomUUID().toString() }
        AgendaEditor(old, owner, child, day, busy, failed, ::dismiss,
            extra = if (old == null) null else { op -> show(old, op) }
        ) { title, detail, scheduled, due, zone, allDay, days, isEvent ->
            submit {
                if (isEvent) {
                    db.saveEvent(owner, old?.id, title, detail, requireNotNull(due), zone, allDay, days, old?.event?.remindMinutes)
                } else if (old == null) {
                    repo.create(owner, draftId, title, parentId = current?.id.takeIf { child },
                        scheduled = scheduled, due = due, zone = zone, details = detail, repeatDays = days)
                    if (child && current != null) collapsed = collapsed - current.id
                } else {
                    repo.edit(owner, old.id, title, scheduled, due, zone, detail, days,
                        changeReminder = due == null && old.task?.remindMinutes != null)
                }
                if (old == null) reset()
            }
        }
    } else if (current != null) {
        val row = current
        when (which) {
            AgendaAction.NOTICE -> NoticeWheel(row.notice, row.due ?: (row.day ?: day).atTime(9, 0), row.zone, busy, failed, ::dismiss) { next ->
                submit(next != null) {
                    db.updateAgenda(row.task != null, row.owner, row.id, changeNotice = true, notice = next, zone = row.zone)
                }
            }
            AgendaAction.COLOR -> SoftwareAlertDialog(onDismissRequest = ::dismiss, title = { Text("换个颜色") },
                text = {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        tones.forEachIndexed { i, color ->
                            Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled = !busy) {
                                submit { db.updateAgenda(row.task != null, row.owner, row.id, color = i) }
                            }.semantics { contentDescription = toneNames[i]; selected = i == row.swatch }
                                .padding(5.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                                if (row.swatch == i) Text("✓", color = Color(0xff263045))
                            }
                        }
                    }
                    if (failed) Text("颜色保存失败")
                }, confirmButton = { TextButton(onClick = ::dismiss) { Text("取消") } })
            AgendaAction.REMOVE, AgendaAction.ARCHIVE -> {
                val remove = which == AgendaAction.REMOVE
                val label = if (remove) "删除" else "归档"
                val hasChildren = row.task != null && !children[row.id].isNullOrEmpty()
                SoftwareAlertDialog(onDismissRequest = ::dismiss,
                    title = { Text(if (hasChildren) "请先处理子项" else label + if (row.repeat > 0) "整项重复安排？" else "这条安排？") },
                    text = { Text(if (failed) "操作失败，请检查子项或重新打开" else row.title) },
                    dismissButton = { TextButton(onClick = ::dismiss) { Text("取消") } },
                    confirmButton = {
                        if (!hasChildren) TextButton(enabled = !busy, onClick = {
                            submit {
                                if (row.task != null) repo.retire(row.owner, row.id, remove)
                                else check(db.lifeDao().remove(row.id, row.owner) == 1)
                            }
                        }) { Text(label) }
                    })
            }
            else -> Unit
        }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, contentPadding = PaddingValues(top = 12.dp, bottom = 100.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (tree.isEmpty()) item {
                Text(if (query.isNotEmpty()) "没有匹配的安排" else "这里还没有安排", Modifier.padding(16.dp), style = Infoset.type.body)
            }
            items(tree, key = { it.first.key }) { (row, depth) ->
                val light = if (row.owner == INFOSET_USER_ACTOR_ID) p.accent else p.gold
                Column((if (still) Modifier else Modifier.animateItem())
                    .padding(start = (depth.coerceAtMost(4) * 12).dp)
                    .then(if (row.key == focusKey) Modifier.drawWithContent {
                        drawContent()
                        val alpha = spotlight.value
                        if (alpha > 0f) drawRoundRect(light.copy(.84f * alpha),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(22.dp.toPx()),
                            style = Stroke(2.dp.toPx()))
                    } else Modifier)) {
                    val hasChildren = row.task != null && !children[row.id].isNullOrEmpty()
                    if (row.key == firstDone) Text("已解决", style = Infoset.type.label, color = p.ink2,
                        modifier = Modifier.padding(vertical = 8.dp))
                    val canFold = hasChildren && query.isBlank() && row.id in parentsInView
                    SwipePlan(row, still, busy, reveal == row.key, { reveal = if (it) row.key else null },
                        toggle = {
                            submit {
                                if (row.task != null) {
                                    if (row.done) repo.reopen(row.owner, row.id) else repo.complete(row.owner, row.id)
                                } else db.updateAgenda(false, row.owner, row.id, occurrence = row.day, done = !row.done)
                                latest = ArrayList(latest).apply {
                                    remove(row.key)
                                    if (!row.done) add(0, row.key)
                                }
                            }
                        }, choose = { show(row, it) }, folded = if (canFold) row.id in collapsed else null,
                        progress = row.task?.let { progress[it.id] },
                        fold = { collapsed = if (row.id in collapsed) collapsed - row.id else collapsed + row.id })
                }
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(12.dp).size(56.dp)
            .hairlineGlass(CircleShape, p, tint = .85f, elevation = 8.dp).clip(CircleShape)
            .background(Brush.linearGradient(listOf(p.accent.copy(.85f), p.accent)))
            .clickable(remember { MutableInteractionSource() }, GlassPress(still, p.gold), enabled = !busy) { show(null, AgendaAction.CREATE) }
            .testTag("agenda.add").semantics { contentDescription = "添加待办"; role = Role.Button },
            contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(21.dp)) {
                drawLine(p.base, Offset(center.x, 0f), Offset(center.x, size.height), 2.dp.toPx(), StrokeCap.Round)
                drawLine(p.base, Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun SwipePlan(
    row: AgendaRow, still: Boolean, busy: Boolean, revealed: Boolean, reveal: (Boolean) -> Unit,
    toggle: () -> Unit, choose: (AgendaAction) -> Unit, folded: Boolean?, progress: TaskProgress?, fold: () -> Unit
) {
    val p = Infoset.palette
    val haptic = LocalHapticFeedback.current
    val color = tones.getOrElse(row.swatch) { p.accent }
    val shape = RoundedCornerShape(22.dp)
    val done by animateFloatAsState(if (row.done) 1f else 0f,
        if (still) snap() else tween(265), label = "完成待办")
    val mine = row.owner == INFOSET_USER_ACTOR_ID
    val accent = if (mine) p.accent else p.gold
    val overdue = row.task?.isOverdue(Instant.now()) == true
    val steps = progress?.takeIf { it.hasChildren && it.total > 0 }
    val ratio by animateFloatAsState(steps?.let { it.done.toFloat() / it.total } ?: 0f,
        if (still) snap() else tween(320), label = "子项进度")
    val time = row.due?.let {
        when {
            row.event != null -> it.format(DateTimeFormatter.ofPattern("HH:mm"))
            it.toLocalDate() == row.day -> it.format(DateTimeFormatter.ofPattern("HH:mm")) + " 截止"
            else -> it.format(DateTimeFormatter.ofPattern("MM/dd HH:mm")) + " 截止"
        }
    }
    val meta = listOfNotNull(
        if (mine) "隐" else "Aire",
        steps?.let {
            val status = when (it.state) {
                TaskExecutionState.PENDING -> "待完成"
                TaskExecutionState.IN_PROGRESS -> "进行中"
                TaskExecutionState.DONE -> "已完成"
            }
            "$status ${it.done}/${it.total}"
        },
        row.day?.toString(), if (row.event?.allDay == true) "全天" else time,
        if (overdue) "已逾期" else null,
        row.repeat.takeIf { it > 0 }?.let { "每 " + it + " 天" },
        row.notice?.let {
            (if (it.alarm) "闹钟 " else "提醒 ") + Instant.ofEpochMilli(it.at).atZone(row.zone).format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
        }, row.zone.id.takeIf { it != ZoneId.systemDefault().id }
    ).joinToString(" · ")
    SwipeActionRow(
        shape = shape,
        background = color.copy(if (p.night) .31f else .50f),
        extent = 144.dp,
        still = still,
        busy = busy,
        revealed = revealed,
        reveal = reveal,
        actions = {
            IconButton(onClick = { choose(AgendaAction.COLOR) }, enabled = revealed) {
                Canvas(Modifier.size(23.dp).semantics { contentDescription = "换色" }) {
                    tones.forEachIndexed { i, tint ->
                        drawArc(tint, -90f + i*72f, 67f, false, style = Stroke(4.dp.toPx()))
                    }
                }
            }
            IconButton(onClick = { choose(AgendaAction.NOTICE) }, enabled = revealed) {
                Icon(HugeIcons.Notification01, "设置提醒", tint = p.ink, modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = { choose(AgendaAction.REMOVE) }, enabled = revealed) {
                Canvas(Modifier.size(22.dp).semantics { contentDescription = "删除" }) {
                    val w = size.width
                    val line = 1.65.dp.toPx()
                    drawLine(p.ink, Offset(w*.1f,w*.24f), Offset(w*.9f,w*.24f), line, StrokeCap.Round)
                    drawLine(p.ink, Offset(w*.39f,w*.1f), Offset(w*.61f,w*.1f), line, StrokeCap.Round)
                    drawRoundRect(p.ink, Offset(w*.22f,w*.24f), Size(w*.56f,w*.65f),
                        androidx.compose.ui.geometry.CornerRadius(w*.09f), style = Stroke(line))
                    for (x in listOf(.41f, .59f)) drawLine(p.ink, Offset(w*x,w*.42f), Offset(w*x,w*.73f), line)
                }
            }
        },
    ) { surface ->
        Row(surface.hairlineGlass(shape, p, tint = .68f, elevation = 2.dp).clip(shape).background(p.base)
            .background(Brush.linearGradient(listOf(color.copy((if (p.night) .21f else .30f) * (1f - .55f * done)),
                p.paper.copy(.58f), color.copy(.115f))))
            .clickable(remember { MutableInteractionSource() }, GlassPress(still, accent), enabled = !busy) {
                if (revealed) reveal(false) else choose(AgendaAction.EDIT)
            }.semantics {
                customActions = listOf(CustomAccessibilityAction("换色") { choose(AgendaAction.COLOR); true },
                    CustomAccessibilityAction("设置提醒") { choose(AgendaAction.NOTICE); true },
                    CustomAccessibilityAction("删除") { choose(AgendaAction.REMOVE); true })
            }.padding(vertical = 9.dp, horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                toggle()
            }, enabled = !busy,
                modifier = Modifier.testTag("todo.complete." + row.id).semantics {
                    contentDescription = if (row.done) "重新打开" else "完成"
                }) {
                Canvas(Modifier.size(23.dp)) {
                    drawCircle(if (row.done) accent else p.ink2, size.minDimension * .4f, style = Stroke(1.8.dp.toPx()))
                    if (done > 0f) {
                        val r = size.minDimension * .40f
                        drawCircle(accent.copy(.15f * done), r)
                        drawArc(accent, -90f, done * 360f, false, center - Offset(r, r), Size(2*r, 2*r),
                            style = Stroke(2.dp.toPx()))
                        val v = center + Offset(-r * .14f, r * .26f)
                        drawLine(accent, v, v - Offset(r * .33f, r * .34f) * (done * 2f).coerceAtMost(1f), 1.8.dp.toPx(), StrokeCap.Round)
                        drawLine(accent, v, v + Offset(r * .60f, -r * .64f) * (done * 2f - 1f).coerceAtLeast(0f), 1.8.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
            Column(Modifier.weight(1f).padding(end = 10.dp, top = 3.dp, bottom = 3.dp)) {
                var layout by remember(row.title) { mutableStateOf<TextLayoutResult?>(null) }
                Text(row.title, modifier = Modifier.drawWithContent {
                    drawContent()
                    val lines = layout
                    if (lines != null && done > 0f) {
                        for (i in 0 until lines.lineCount) {
                            val length = (done * lines.lineCount - i).coerceIn(0f, 1f)
                            val y = (lines.getLineTop(i) + lines.getLineBottom(i)) * .5f
                            val left = lines.getLineLeft(i)
                            val width = lines.getLineRight(i) - left
                            if (length > 0f) drawLine(accent.copy(.9f), Offset(left, y), Offset(left + length * width, y),
                                1.35.dp.toPx(), StrokeCap.Round)
                        }
                    }
                }, style = Infoset.type.title, color = if (row.done) p.ink2 else p.ink, onTextLayout = { layout = it })
                if (row.details.isNotBlank()) Text(row.details, style = Infoset.type.bodySmall, maxLines = 3)
                Text(meta, style = Infoset.type.label, color = if (overdue) p.gold else p.ink2)
                if (steps != null) {
                    Canvas(Modifier.padding(top = 7.dp).fillMaxWidth().height(4.dp)) {
                        val left = size.height / 2
                        val right = (size.width - left).coerceAtLeast(left)
                        val head = left + (right - left) * ratio
                        drawLine(accent.copy(.14f), Offset(left, center.y), Offset(right, center.y), size.height, StrokeCap.Round)
                        if (ratio > 0f) {
                            drawLine(accent, Offset(left, center.y), Offset(head, center.y), size.height, StrokeCap.Round)
                            drawCircle(p.paper, size.height * .34f, Offset(head, center.y))
                        }
                    }
                }
            }
            if (folded != null) {
                val turn by animateFloatAsState(if (folded) 0f else 90f, if (still) snap() else tween(200), label = "展开子项")
                LifePress({
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    fold()
                }) {
                    Canvas(Modifier.size(18.dp).graphicsLayer { rotationZ = turn }
                        .semantics { contentDescription = if (folded) "展开子项" else "收起子项" }) {
                        for (sign in listOf(-1f, 1f)) drawLine(p.ink2, center + Offset(-size.width * .15f, size.height * .29f * sign),
                            center + Offset(size.width * .15f, 0f), 1.7.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
        }
    }
}

@Composable
private fun AgendaEditor(
    row: AgendaRow?, owner: String, child: Boolean, day: LocalDate, busy: Boolean, failed: Boolean,
    close: () -> Unit, extra: ((AgendaAction) -> Unit)?,
    save: (String, String, LocalDate?, LocalDateTime?, ZoneId, Boolean, Int, Boolean) -> Unit
) {
    val p = Infoset.palette
    val context = LocalContext.current
    val zone = row?.zone ?: ZoneId.systemDefault()
    var title by remember { mutableStateOf(row?.title.orEmpty()) }
    var description by remember { mutableStateOf(row?.details.orEmpty()) }
    val initial = row?.event?.localStart()?.toLocalDateTime() ?: row?.due
    var date by remember { mutableStateOf(initial?.toLocalDate() ?: row?.day ?: day) }
    var planned by remember { mutableStateOf(row?.task?.scheduledFor?.let(LocalDate::parse) ?: if (row == null) day else null) }
    var hour by remember { mutableStateOf(initial?.toLocalTime() ?: LocalTime.of(9, 0)) }
    var timed by remember { mutableStateOf(initial != null) }
    val event = row?.event != null
    var allDay by remember { mutableStateOf(row?.event?.allDay == true) }
    var days by remember { mutableIntStateOf(row?.repeat ?: 0) }
    fun pickDate(start: LocalDate, onPick: (LocalDate) -> Unit) {
        DatePickerDialog(context, { _, y, m, d -> onPick(LocalDate.of(y, m + 1, d)) },
            start.year, start.monthValue - 1, start.dayOfMonth).show()
    }
    SoftwareAlertDialog(onDismissRequest = close,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(when { child -> "添加子项"; row == null -> "添加待办"; else -> "编辑日程" }, Modifier.weight(1f))
                if (extra != null && !event) {
                    TextButton(onClick = { extra(AgendaAction.ARCHIVE) }, enabled = !busy) { Text("归档") }
                    IconButton(onClick = { extra(AgendaAction.CHILD) }, enabled = !busy,
                        modifier = Modifier.semantics { contentDescription = "添加子项" }) {
                        Canvas(Modifier.size(22.dp)) {
                            val stem = Offset(size.width * .24f, center.y)
                            val low = Offset(stem.x, size.height * .8f)
                            val high = Offset(stem.x, size.height * .2f)
                            val bud = Offset(size.width * .78f, stem.y)
                            drawLine(p.ink, low, high, 1.5.dp.toPx())
                            drawLine(p.ink, stem, bud, 1.5.dp.toPx())
                            for (point in listOf(low, high, bud)) {
                                drawCircle(p.sheet, 3.dp.toPx(), point)
                                drawCircle(p.ink, 3.dp.toPx(), point, style = Stroke(1.5.dp.toPx()))
                            }
                        }
                    }
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text((if (owner == INFOSET_USER_ACTOR_ID) "隐" else "Aire") + "  ·  " + zone.id, style = Infoset.type.label)
                Column(Modifier.fillMaxWidth().hairlineGlass(RoundedCornerShape(20.dp), p, tint = .11f, elevation = 0.dp)
                    .padding(horizontal = 15.dp, vertical = 8.dp)) {
                    AgendaText(title, "标题", 5, busy) { title = it.take(300) }
                    HorizontalDivider(color = p.lineFaint)
                    AgendaText(description, "详情", 6, busy) { description = it.take(20000) }
                }
                if (!event) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        OrbitChip(planned?.let { "计划  " + it } ?: "选计划日") { pickDate(planned ?: day) { planned = it } }
                        if (planned != null) TextButton(onClick = { planned = null }) { Text("清除") }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(if (event) "全天" else "截止时间", color = p.ink)
                    SetGlassSwitch(if (event) allDay else timed, {
                        if (event) allDay = it else {
                            timed = it
                            if (!it) days = 0 else if (initial == null) date = planned ?: day
                        }
                    })
                }
                if (event || timed) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                        OrbitChip(date.toString()) { pickDate(date) { date = it } }
                        if (!event || !allDay) OrbitChip(hour.toString().take(5)) {
                            TimePickerDialog(context, { _, h, m -> hour = LocalTime.of(h, m) }, hour.hour, hour.minute, true).show()
                        }
                    }
                    if (!child && row?.task?.parentTaskId == null) {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
                            listOfNotNull(0, 1, 7, row?.repeat).distinct().forEach { n ->
                                OrbitChip(when (n) { 0 -> "不重复"; 1 -> "每天"; 7 -> "每周"; else -> "每 " + n + " 天" },
                                    n == days) { days = n }
                            }
                        }
                    }
                }
                if (failed) Text("未保存，请核对日期和时间", color = p.accent)
            }
        },
        confirmButton = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (extra != null) TextButton(enabled = !busy, onClick = { extra(AgendaAction.REMOVE) }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = close, enabled = !busy) { Text("取消") }
                TextButton(enabled = !busy && title.isNotBlank(), onClick = {
                val instant = if (event || timed) date.atTime(if (event && allDay) LocalTime.MIDNIGHT else hour) else null
                save(title, description, planned, instant, zone, allDay, if (instant == null) 0 else days, event)
            }) { Text("完成") }
            }
        })
}

@Composable
private fun AgendaText(value: String, label: String, lines: Int, busy: Boolean, update: (String) -> Unit) {
    val p = Infoset.palette
    val style = if (label == "标题") Infoset.type.title else Infoset.type.body
    BasicTextField(value, update, Modifier.fillMaxWidth().heightIn(min = 46.dp)
        .semantics { contentDescription = label }.padding(vertical = 10.dp), enabled = !busy,
        maxLines = lines, textStyle = style.copy(color = p.ink), cursorBrush = SolidColor(p.accent),
        decorationBox = { inner ->
            Box {
                if (value.isEmpty()) Text(label, color = p.ink3, style = style)
                inner()
            }
        })
}
