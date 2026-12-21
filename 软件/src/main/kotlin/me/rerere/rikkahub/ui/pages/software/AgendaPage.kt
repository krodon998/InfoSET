package me.rerere.rikkahub.ui.pages.software

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.CalendarEvent
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.context.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import org.koin.compose.koinInject

@Composable
internal fun AgendaPage(
    db: AppDatabase = koinInject(),
    scheduler: RecoverySchedulerRepository = koinInject(),
    tasks: TaskRepository = koinInject(),
    initialTasks: Boolean = false,
    standalone: Boolean = false
) = SoftwareVisualHost {
    val p = Infoset.palette
    val user = INFOSET_USER_ACTOR_ID
    val actor = LocalSettings.current.assistantId.toString()
    val nav = LocalNavController.current
    var showTasks by rememberSaveable { mutableStateOf(initialTasks || standalone) }
    var dayKey by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val day = LocalDate.parse(dayKey)
    val today by produceState(LocalDate.now()) {
        while (true) {
            value = LocalDate.now()
            kotlinx.coroutines.delay(30000)
        }
    }
    if (showTasks) {
        fun back() {
            if (initialTasks || standalone) nav.popBackStack() else showTasks = false
        }
        BackHandler { back() }
        Column(Modifier.fillMaxSize().background(p.base).safeDrawingPadding().padding(bottom = LocalSoftwareDockInset.current)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundBack({ back() }, "返回")
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("待办", style = Infoset.type.section)
                    Text(if (standalone) "全部任务" else dayKey, style = Infoset.type.label)
                }
                LunarDate(day)
            }
            key(actor) {
                TaskPage(
                    tasks,
                    if (initialTasks) actor else user,
                    if (standalone) "" else dayKey,
                    scheduler,
                    companionId = if (initialTasks) user else actor
                )
            }
        }
        return@SoftwareVisualHost
    }
    val scope = rememberCoroutineScope()
    val dao = db.lifeDao()
    val events by remember(actor) { dao.events(listOf(user, actor)) }.collectAsState(initial = emptyList())
    val mine by remember(user) { tasks.observeOwned(user) }.collectAsState(initial = emptyList())
    val theirs by remember(actor) { tasks.observeOwned(actor) }.collectAsState(initial = emptyList())
    var editor by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<CalendarEvent?>(null) }
    var failed by remember { mutableStateOf(false) }
    var mode by rememberSaveable { mutableIntStateOf(1) }
    var search by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val month = YearMonth.from(day)
    val rows = remember(mine, theirs, actor) { (mine + theirs).filter { it.ownerId == actor || it.ownerId == user } }
    val planning = remember(events, rows, actor) {
        CalendarProjection(events.filter { it.owner == user || it.owner == actor }, rows)
    }
    val list = rememberLazyListState()
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    fun select(date: LocalDate, nextMode: Int = mode) {
        dayKey = date.toString()
        mode = nextMode
    }
    fun move(delta: Long) {
        select(
            when (mode) {
                0 -> day.plusYears(delta)
                1 -> day.plusMonths(delta)
                2 -> day.plusDays(delta * 7)
                else -> day.plusDays(delta)
            }
        )
    }
    val agenda = remember(planning, day, query, mode, search) {
        if (search && query.isNotBlank()) {
            planning.search(query.trim())
        } else if (mode == 3) {
            planning.upcoming(day)
        } else {
            listOf(day to planning.plan(day))
        }
    }
    LaunchedEffect(day, mode, search, query) { list.scrollToItem(0) }
    if (search) {
        BackHandler {
            search = false
            query = ""
        }
    }
    DayCanvas("日历", dayKey, {
        LunarDate(day)
        LifeAction(HugeIcons.Search01, "搜索日历") {
            search = !search
            query = ""
        }
        TextButton(onClick = {
            select(today, 1)
            search = false
            query = ""
        }) { Text("今天") }
    }) {
        if (search) {
            OutlinedTextField(
                query,
                { query = it },
                Modifier.fillMaxWidth(),
                singleLine = true,
                shape = CircleShape,
                placeholder = { Text("搜索日程、待办或日期") }
            )
        } else {
            LifeTabs(listOf("年", "月", "日", "日程"), mode, "calendar.tabs") { mode = it }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 98.dp)) {
                if (!search) {
                    item {
                        val drag = Modifier.pointerInput(mode, day) {
                            var dx = 0f
                            detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
                                if (kotlin.math.abs(dx) > 48.dp.toPx()) move(if (dx < 0) 1L else -1L)
                            }) { change, x ->
                                change.consume()
                                dx += x
                            }
                        }
                        Column(drag.fillMaxWidth()) {
                            Row(
                                Modifier.fillMaxWidth().padding(top = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                LifeAction(HugeIcons.ArrowLeft01, "上一页") { move(-1) }
                                Text(
                                    if (mode == 0) "${day.year} 年" else "${day.year} 年   ${day.monthValue} 月",
                                    Modifier.clickable { mode = if (mode == 0) 1 else 0 }.padding(8.dp),
                                    style = Infoset.type.section
                                )
                                LifeAction(HugeIcons.ArrowRight01, "下一页") { move(1) }
                            }
                            when (mode) {
                                0 -> YearDial(day, today, planning) { select(it, 1) }

                                1 -> AnimatedContent(month, label = "月历横移", transitionSpec = {
                                    val sign = if (targetState > initialState) 1 else -1
                                    val ms = if (still) 0 else 280
                                    slideInHorizontally(tween(ms)) { it * sign } togetherWith slideOutHorizontally(tween(ms)) { -it * sign }
                                }) { page ->
                                    val first = page.atDay(1)
                                    val start = first.minusDays(first.dayOfWeek.value - 1L)
                                    val days = (first.dayOfWeek.value - 1 + page.lengthOfMonth() + 6) / 7 * 7
                                    CalendarGrid(start, days, page, day, today, planning) { select(it) }
                                }

                                2 -> CalendarGrid(day.minusDays(day.dayOfWeek.value - 1L), 7, null, day, today, planning) { select(it) }
                            }
                        }
                    }
                }
                if (mode != 0 || search) {
                    if (failed) item { Text("待办保存失败，请核对列表", color = MaterialTheme.colorScheme.error) }
                    if (agenda.isEmpty()) {
                        item {
                            Text(
                                if (search) "没有匹配的安排" else "从这天起还没有安排",
                                Modifier.padding(vertical = 18.dp),
                                style = Infoset.type.bodySmall
                            )
                        }
                    }
                    agenda.forEach { (date, plan) ->
                        item(key = date.toString()) {
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    search = false
                                    query = ""
                                    select(date, 2)
                                }
                                    .padding(vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${date.monthValue} 月 ${date.dayOfMonth} 日  周${"一二三四五六日"[date.dayOfWeek.value - 1]}",
                                    style = Infoset.type.title,
                                    color = p.ink
                                )
                                HorizontalDivider(Modifier.weight(1f).padding(horizontal = 12.dp), color = p.line)
                                Text(if (date.year != day.year) "${date.year} 年" else "${plan.size} 项", style = Infoset.type.label)
                            }
                            if (plan.size == 0) Text("这一天还没有安排", Modifier.padding(vertical = 12.dp), style = Infoset.type.bodySmall)
                        }
                        items(plan.events, key = { "$date/event/" + it.id }) { e ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(17.dp)).background(p.sheet.copy(.66f))
                                    .clickable {
                                        edit = e
                                        editor = true
                                    }.padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (e.allDay) "全天" else e.localStart().format(DateTimeFormatter.ofPattern("HH:mm")),
                                    Modifier.widthIn(min = 58.dp),
                                    style = Infoset.type.title,
                                    color = p.accent
                                )
                                Box(Modifier.width(3.dp).height(36.dp).background(if (e.owner == user) p.accent else p.gold, CircleShape))
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(e.title, style = Infoset.type.bodyLong)
                                    if (e.details.isNotBlank()) Text(e.details, style = Infoset.type.bodySmall, maxLines = 2)
                                    Text(
                                        listOfNotNull(
                                            if (e.owner == user) "我" else "Aire",
                                            e.originalTimeZoneId.takeIf { it != ZoneId.systemDefault().id },
                                            if (e.repeatDays > 0) "每 ${e.repeatDays} 天" else null,
                                            e.remindMinutes?.let { if (it == 0) "准时提醒" else "提前 $it 分钟" }
                                        ).joinToString(" · "),
                                        style = Infoset.type.label
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        items(plan.tasks, key = { "$date/task/" + it.id }) { t ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = t.completedAt != null, onCheckedChange = { done ->
                                    scope.launch {
                                        runCatching {
                                            if (done) tasks.complete(t.ownerId, t.id) else tasks.reopen(t.ownerId, t.id)
                                            scheduler.reconcile(RecoveryReconcileReason.APP_START)
                                            failed = false
                                        }.onFailure { failed = true }
                                    }
                                })
                                Column(
                                    Modifier.weight(1f).clickable {
                                        dayKey = date.toString()
                                        showTasks = true
                                    }
                                ) {
                                    Text(t.title, style = Infoset.type.body)
                                    val due = t.dueAt?.let {
                                        Instant.ofEpochMilli(it).atZone(ZoneId.of(t.creationZone ?: "UTC"))
                                            .format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
                                    }
                                    Text(listOfNotNull(if (t.ownerId == user) "我" else "Aire", "待办", due?.let { "截止 $it" }).joinToString(" · "), style = Infoset.type.label)
                                }
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                    .hairlineGlass(CircleShape, p, tint = .85f, elevation = 7.dp).clip(CircleShape).padding(5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextButton(onClick = { showTasks = true }) { Text("待办") }
                FilledTonalButton(onClick = {
                    edit = null
                    editor = true
                }) { Text("＋  日程") }
            }
        }
    }
    if (editor) EventSheet(edit, day, edit?.owner ?: user, db, scheduler) { editor = false }
}

@Composable
private fun CalendarGrid(
    start: LocalDate,
    count: Int,
    month: YearMonth?,
    selected: LocalDate,
    today: LocalDate,
    planning: CalendarProjection,
    pick: (LocalDate) -> Unit
) {
    val p = Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    Column {
        Row {
            "一二三四五六日".forEach {
                Text(
                    it.toString(),
                    Modifier.weight(1f).padding(vertical = 6.dp),
                    style = Infoset.type.label,
                    textAlign = TextAlign.Center
                )
            }
        }
        repeat(count / 7) { w ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { d ->
                    val date = start.plusDays((w * 7 + d).toLong())
                    val plan = remember(date, planning) { planning.plan(date) }
                    val current = month == null || YearMonth.from(date) == month
                    val lit by androidx.compose.animation.core.animateFloatAsState(if (date == selected) 1f else 0f, tween(if (still) 0 else 230), label = "选日光晕")
                    Box(
                        Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape).clickable { pick(date) },
                        contentAlignment = Alignment.Center
                    ) {
                        val mine = plan.events.any { it.owner == INFOSET_USER_ACTOR_ID } || plan.tasks.any { it.ownerId == INFOSET_USER_ACTOR_ID }
                        val aire = plan.events.any { it.owner != INFOSET_USER_ACTOR_ID } || plan.tasks.any { it.ownerId != INFOSET_USER_ACTOR_ID }
                        Canvas(Modifier.matchParentSize()) {
                            val r = size.minDimension * .451f
                            if (lit > 0f) {
                                drawCircle(Brush.radialGradient(listOf(p.accent.copy(.23f * lit), p.accent.copy(.04f * lit)), center, r), r)
                                drawArc(p.accent.copy(.84f * lit), -90f, 360f * lit, false, center - Offset(r, r), Size(2 * r, 2 * r), style = Stroke(1.dp.toPx()))
                            }
                            if (date == today) drawCircle(p.accent, 1.7.dp.toPx(), center - Offset(0f, r * .68f))
                            val dot = 1.85.dp.toPx()
                            if (mine) drawCircle(p.accent, dot, center + Offset(if (aire) -dot * 1.7f else 0f, r * .68f))
                            if (aire) drawCircle(p.gold, dot, center + Offset(if (mine) dot * 1.7f else 0f, r * .68f))
                        }
                        Text(
                            date.dayOfMonth.toString(),
                            style = Infoset.type.title,
                            color = when {
                                date == selected || date == today -> p.accent
                                !current -> p.ink3
                                else -> p.ink
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun YearDial(day: LocalDate, today: LocalDate, planning: CalendarProjection, pick: (LocalDate) -> Unit) {
    val p = Infoset.palette
    Column(Modifier.fillMaxWidth()) {
        repeat(4) { r ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(3) { c ->
                    val m = YearMonth.of(day.year, 1 + r * 3 + c)
                    val marked = remember(m, planning) { (1..m.lengthOfMonth()).map { planning.plan(m.atDay(it)).size > 0 } }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
                            .background(if (m == YearMonth.from(day)) p.lineFaint else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { pick(m.atDay(day.dayOfMonth.coerceAtMost(m.lengthOfMonth()))) }
                            .padding(horizontal = 8.dp, vertical = 8.dp)
                    ) {
                        Text("${m.monthValue} 月", style = Infoset.type.title, color = if (m == YearMonth.from(today)) p.accent else p.ink)
                        Canvas(Modifier.fillMaxWidth().aspectRatio(1.3f)) {
                            val lead = m.atDay(1).dayOfWeek.value - 1
                            marked.forEachIndexed { i, has ->
                                val pt = Offset(((i + lead) % 7 + .5f) * size.width / 7f, ((i + lead) / 7 + .5f) * size.height / 6f)
                                val now = today == m.atDay(i + 1)
                                drawCircle(if (now || has) p.accent else p.ink3, if (has || now) 2.5.dp.toPx() else 1.dp.toPx(), pt)
                                if (now) drawCircle(p.accent, 4.dp.toPx(), pt, style = Stroke(.8.dp.toPx()))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EventSheet(
    old: CalendarEvent?,
    day: LocalDate,
    owner: String,
    db: AppDatabase,
    scheduler: RecoverySchedulerRepository,
    close: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val initial = old?.localStart()
    var title by remember { mutableStateOf(old?.title.orEmpty()) }
    var detail by remember { mutableStateOf(old?.details.orEmpty()) }
    var date by remember { mutableStateOf((initial?.toLocalDate() ?: day).toString()) }
    var time by remember { mutableStateOf(initial?.toLocalTime()?.toString()?.take(5) ?: "09:00") }
    var all by remember { mutableStateOf(old?.allDay ?: false) }
    var days by remember { mutableIntStateOf(old?.repeatDays ?: 0) }
    var minutes by remember { mutableStateOf(old?.remindMinutes?.toString().orEmpty()) }
    val zone = initial?.zone ?: ZoneId.systemDefault()
    var confirm by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val request = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    SoftwareAlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(if (confirm) "删除整项日程？" else "日程 · " + zone.id) },
        text = {
            if (confirm) {
                Text(title)
            } else {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("标题") }, singleLine = true)
                    OutlinedTextField(detail, { detail = it }, label = { Text("详情") }, maxLines = 4)
                    val picked = LocalDate.parse(date)
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                    ) {
                        OrbitChip(date, true) {
                            android.app.DatePickerDialog(
                                context,
                                { _, y, m, d -> date = LocalDate.of(y, m + 1, d).toString() },
                                picked.year,
                                picked.monthValue - 1,
                                picked.dayOfMonth
                            ).show()
                        }
                        if (!all) {
                            OrbitChip(time) {
                                val hour = LocalTime.parse(time)
                                android.app.TimePickerDialog(
                                    context,
                                    { _, h, m -> time = LocalTime.of(h, m).toString() },
                                    hour.hour,
                                    hour.minute,
                                    true
                                ).show()
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("全天")
                        Switch(all, { all = it })
                    }
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                        listOf(0, 1, 7).forEach { d ->
                            FilterChip(
                                selected = days == d,
                                onClick = { days = d },
                                label = {
                                    Text(
                                        when (d) {
                                            1 -> "每天"
                                            7 -> "每周"
                                            else -> "不重复"
                                        }
                                    )
                                }
                            )
                        }
                    }
                    OutlinedTextField(minutes, { minutes = it }, singleLine = true, label = { Text("提前分钟 · 0 准时，空为关闭") })
                    if (old != null) TextButton(onClick = { confirm = true }) { Text("删除日程") }
                    if (error) Text("检查日期、时间和提前量")
                }
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { if (confirm) confirm = false else close() }) { Text("取消") } },
        confirmButton = {
            TextButton(enabled = !busy && title.isNotBlank(), onClick = {
                if (!confirm && minutes.isNotBlank() && android.os.Build.VERSION.SDK_INT >= 33) {
                    request.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
                busy = true
                scope.launch {
                    try {
                        if (confirm) {
                            check(db.lifeDao().remove(requireNotNull(old).id, owner) == 1)
                        } else {
                            db.saveEvent(owner, old?.id, title, detail, LocalDate.parse(date).atTime(if (all) LocalTime.MIDNIGHT else LocalTime.parse(time)), zone, all, days, minutes.takeIf { it.isNotBlank() }?.toInt())
                        }
                        scheduler.reconcile(RecoveryReconcileReason.APP_START)
                        close()
                    } catch (_: Exception) {
                        error = true
                        confirm = false
                    } finally {
                        busy = false
                    }
                }
            }) { Text(if (confirm) "确认删除" else "保存") }
        }
    )
}

// Synodic phase from a reference new moon. It is decorative, not an ephemeris.
@Composable
internal fun LunarDate(day: LocalDate) {
    val p = Infoset.palette
    val age = ((day.toEpochDay() - LocalDate.of(2000, 1, 6).toEpochDay()) / 29.530588853)
    val target = (age - kotlin.math.floor(age)).toFloat()
    val turn = remember { androidx.compose.animation.core.Animatable(target) }
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    LaunchedEffect(day, still) {
        val next = target + kotlin.math.round(turn.value - target)
        if (still) turn.snapTo(target) else turn.animateTo(next, tween(360))
    }
    val phase = (turn.value - kotlin.math.floor(turn.value)) * 2.0 * Math.PI
    Canvas(Modifier.size(32.dp)) {
        val r = size.minDimension * .32f
        drawCircle(Brush.radialGradient(listOf(p.accent.copy(.38f), p.accent.copy(0f)), center, r * 1.55f), r * 1.55f)
        drawCircle(p.ink.copy(.13f), r)
        val path = androidx.compose.ui.graphics.Path()
        val side = if (phase < Math.PI) 1f else -1f
        for (i in 0..64) {
            val angle = i * Math.PI / 64
            val x = center.x + side * r * kotlin.math.sin(angle).toFloat()
            val y = center.y - r * kotlin.math.cos(angle).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        for (i in 64 downTo 0) {
            val angle = i * Math.PI / 64
            path.lineTo(
                center.x + side * r * (kotlin.math.sin(angle) * kotlin.math.cos(phase)).toFloat(),
                center.y - r * kotlin.math.cos(angle).toFloat()
            )
        }
        path.close()
        drawPath(path, Brush.linearGradient(listOf(p.accent, p.ink)))
    }
}
