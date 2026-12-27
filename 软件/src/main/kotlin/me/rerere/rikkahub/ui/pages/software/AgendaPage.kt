package me.rerere.rikkahub.ui.pages.software

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import dev.chrisbanes.haze.rememberHazeState
import dev.chrisbanes.haze.hazeSource
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.ui.graphics.graphicsLayer
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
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
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.context.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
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
    val direct = initialTasks || standalone
    val today by produceState(LocalDate.now()) {
        while (true) { value = LocalDate.now(); kotlinx.coroutines.delay(30000) }
    }
    var dayKey by rememberSaveable { mutableStateOf(today.toString()) }
    val day = LocalDate.parse(dayKey)
    val month = YearMonth.from(day)
    var mode by rememberSaveable { mutableIntStateOf(if (direct) 3 else 1) }
    var search by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var trash by rememberSaveable { mutableStateOf(false) }
    if (trash) key(actor) {
        AgendaTrash(db, tasks, scheduler, user, actor) { trash = false }
    }
    var filters by remember { mutableStateOf(false) }
    var focusKey by remember { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf(TaskList.ALL) }
    var byDate by rememberSaveable { mutableStateOf(true) }
    val events by remember(actor) { db.lifeDao().events(listOf(user, actor)) }.collectAsState(initial = emptyList())
    val mine by remember(user) { tasks.observeOwned(user) }.collectAsState(initial = emptyList())
    val theirs by remember(actor) { tasks.observeOwned(actor) }.collectAsState(initial = emptyList())
    val rows = remember(mine, theirs, actor) { (mine + theirs).filter { it.ownerId == actor || it.ownerId == user } }
    val owned = remember(events, actor) { events.filter { it.owner == user || it.owner == actor } }
    val planning = remember(owned, rows) { CalendarProjection(owned, rows) }
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val freezeSearch = Infoset.env.reducedMotion || Infoset.env.thermalSevere
    val glass = rememberHazeState()
    val tabBackdrop = if (still) null else glass
    val list = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    fun back() {
        when {
            search -> { search = false; query = "" }
            filters -> filters = false
            else -> nav.popBackStack()
        }
    }
    BackHandler(enabled = filters || search) { back() }
    fun select(date: LocalDate, nextMode: Int = mode, focus: String? = null) {
        focusKey = focus
        dayKey = date.toString()
        mode = nextMode
        filters = false
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    fun move(delta: Long) {
        select(when (mode) {
            0 -> day.plusYears(delta)
            1 -> day.plusMonths(delta)
            else -> day.plusWeeks(delta)
        })
    }
    val agenda = remember(planning, day, query, mode, search) {
        if (search && query.isNotBlank()) planning.search(query.trim())
        else listOf(day to planning.plan(day))
    }
    LaunchedEffect(day, mode, search, query) { if (mode != 3) list.scrollToItem(0) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().then(if (still) Modifier else Modifier.hazeSource(glass))
            .background(Brush.linearGradient(listOf(p.accent.copy(.17f), p.base, p.base, p.gold.copy(.06f)))))
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp)
            .padding(bottom = LocalSoftwareDockInset.current)) {
            SearchHeader(search, freezeSearch, iconFromEnd = if (mode == 3) 72.dp else 24.dp) { active ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (active) {
                        SearchCapsule(query, { query = it }, "搜索安排或日期", { back() }, active = search,
                            clearLabel = "清空搜索")
                    } else {
                        LifeBack { back() }
                        Column(Modifier.weight(1f).clickable(remember { MutableInteractionSource() }, null,
                            onClickLabel = "回到今天") {
                            select(LocalDate.now(), if (direct) 3 else 1)
                            filter = TaskList.ALL
                        }.padding(start = 7.dp, top = 2.dp, bottom = 2.dp)) {
                            Text(if (direct) "待办" else "日历", style = Infoset.type.section, fontSize = 22.sp, color = p.ink)
                            Text(dayKey, style = Infoset.type.label, color = p.ink2)
                        }
                        LunarDate(day)
                        Spacer(Modifier.width(8.dp))
                        Row(Modifier.hairlineGlass(CircleShape, p, tint = .65f, elevation = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            LifeAction(HugeIcons.Search01, if (direct) "搜索待办" else "搜索日历") {
                                focusKey = null
                                filters = false
                                search = true
                            }
                            if (mode == 3) LifePress({
                                focusKey = null
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                filters = !filters
                            }) {
                                Canvas(Modifier.size(20.dp).semantics { contentDescription = "筛选和排序" }) {
                                    for (i in 0..2) {
                                        val y = size.height * (.22f + .28f*i)
                                        drawLine(if (filter == TaskList.ALL) p.ink else p.accent, Offset(0f, y),
                                            Offset(size.width * (1f - .28f*i), y), 1.5.dp.toPx(), StrokeCap.Round)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (!direct && !search) {
                LifeTabs(listOf("年", "月", "周", "日程"), mode, "calendar.tabs", tabBackdrop, true) {
                    mode = it
                    focusKey = null
                    filters = false
                }
            }
            AnimatedContent(mode == 3, modifier = Modifier.fillMaxWidth().weight(1f),
                transitionSpec = { pageTravel(!targetState, false, still, dockSwitch = true) }, label = "日程展开") { board ->
              Column(Modifier.fillMaxSize()) {
               if (board) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = filters,
                    enter = expandVertically(tween(if (still) 0 else 230), expandFrom = Alignment.Top) +
                        fadeIn(tween(if (still) 0 else 170)),
                    exit = shrinkVertically(tween(if (still) 0 else 190), shrinkTowards = Alignment.Top) +
                        fadeOut(tween(if (still) 0 else 130)),
                ) {
                    Column {
                        LifeTabs(TaskList.entries.map { it.label }, filter.ordinal, "tasks.tabs", tabBackdrop, compact = true) {
                            filter = TaskList.entries[it]
                        }
                        TextButton({ trash = true }, Modifier.align(Alignment.End)) { Text("最近删除") }
                        Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).widthIn(max = 288.dp)) {
                            LifeTabs(listOf("按日期", "按创建时间"), if (byDate) 0 else 1,
                                "tasks.sort", tabBackdrop, compact = true) { byDate = it == 0 }
                        }
                    }
                }
                key(actor) {
                    AgendaBoard(owned, rows, day, today, query.trim(), filter, byDate, still, db, tasks, scheduler,
                        if (initialTasks) actor else user, focusKey) {
                        focusKey = null
                        filter = TaskList.ALL
                        query = ""
                        search = false
                    }
                }
            } else {
                val calendarMode = mode.coerceIn(0, 2)
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list, contentPadding = PaddingValues(bottom = 20.dp)) {
                    if (!search) item {
                        var pull by remember(calendarMode, day) { mutableFloatStateOf(Float.NaN) }
                        val travel by animateFloatAsState(
                            if (pull.isFinite() && !still) pull else 0f,
                            if (still || pull.isFinite()) snap() else spring(.77f, 490f), label = "翻动日历"
                        )
                        val drag = Modifier.pointerInput(calendarMode, day) {
                            detectHorizontalDragGestures(
                                onDragStart = { pull = 0f },
                                onDragCancel = { pull = Float.NaN },
                                onDragEnd = {
                                    val dx = pull
                                    pull = Float.NaN
                                    if (kotlin.math.abs(dx) > 48.dp.toPx()) move(if (dx < 0) 1L else -1L)
                                }
                            ) { change, x ->
                                change.consume()
                                pull = (pull + x).coerceIn(-size.width.toFloat(), size.width.toFloat())
                            }
                        }.graphicsLayer {
                            val ratio = travel / size.width.coerceAtLeast(1f)
                            translationX = travel * .12f
                            rotationY = 6f * ratio
                            cameraDistance = 24f * density
                        }
                        Column(drag.fillMaxWidth().padding(top = 8.dp)
                            .hairlineGlass(RoundedCornerShape(26.dp), p, tint = .12f, elevation = 0.dp)
                            .padding(horizontal = 5.dp, vertical = 7.dp)) {
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween) {
                                LifeAction(HugeIcons.ArrowLeft01, "上一页") { move(-1) }
                                Text(if (mode == 0) day.year.toString() + " 年" else day.year.toString() + " 年   " + day.monthValue + " 月",
                                    Modifier.clip(CircleShape).clickable(remember { MutableInteractionSource() },
                                        GlassPress(still, p.accent)) { mode = if (mode == 0) 1 else 0 }.padding(8.dp), style = Infoset.type.section)
                                LifeAction(HugeIcons.ArrowRight01, "下一页") { move(1) }
                            }
                            val first = when (calendarMode) {
                                0 -> day.withDayOfYear(1)
                                1 -> month.atDay(1)
                                else -> day.minusDays(day.dayOfWeek.value - 1L)
                            }
                            AnimatedContent(calendarMode to first, label = "年月周切换", transitionSpec = {
                                val sign = if (targetState.second > initialState.second) 1 else -1
                                val duration = if (still) 0 else 260
                                slideInHorizontally(tween(duration)) { it * sign } togetherWith
                                    slideOutHorizontally(tween(duration)) { -it * sign }
                            }) { (view, start) ->
                                when (view) {
                                    0 -> YearDial(day.withYear(start.year), today, planning) { select(it, 1) }
                                    1 -> {
                                        val page = YearMonth.from(start)
                                        val lead = start.dayOfWeek.value - 1
                                        CalendarGrid(start.minusDays(lead.toLong()), (lead + page.lengthOfMonth() + 6) / 7 * 7,
                                            page, day, today, planning) { select(it) }
                                    }
                                    else -> CalendarGrid(start, 7, null, day, today, planning) { select(it) }
                                }
                            }
                        }
                    }
                    if (mode != 0 || search) {
                        if (agenda.isEmpty()) item { Text("没有匹配的安排", Modifier.padding(16.dp), style = Infoset.type.bodySmall) }
                        agenda.forEach { (date, plan) ->
                            item(key = date.toString()) {
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                                    .clickable(remember { MutableInteractionSource() }, GlassPress(still, p.accent)) {
                                    search = false; query = ""; filter = TaskList.ALL; select(date, 3)
                                }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(date.monthValue.toString() + " 月 " + date.dayOfMonth + " 日  周" +
                                        "一二三四五六日"[date.dayOfWeek.value - 1], style = Infoset.type.title, color = p.ink)
                                    HorizontalDivider(Modifier.weight(1f).padding(horizontal = 12.dp), color = p.line)
                                    Text(plan.size.toString() + " 项", style = Infoset.type.label)
                                }
                                if (plan.size == 0) Text("这一天还没有安排", Modifier.padding(vertical = 12.dp), style = Infoset.type.bodySmall)
                            }
                            items(plan.cards(date), key = { date.toString() + it.key }) { row ->
                                Box(if (still) Modifier else Modifier.animateItem()) {
                                AgendaPreview(row) {
                                    search = false; query = ""; filter = TaskList.ALL; select(date, 3, row.key)
                                }
                                }
                            }
                        }
                    }
                }
            }
              }
            }
        }
    }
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
                    val isChosen = date == selected
                    val lit by androidx.compose.animation.core.animateFloatAsState(if (isChosen) 1f else 0f, tween(if (still) 0 else 230), label = "选日光晕")
                    Box(
                        Modifier.weight(1f).heightIn(min = 48.dp).graphicsLayer {
                            scaleX = 1f + .065f * lit
                            scaleY = scaleX
                        }.clip(CircleShape).clickable(remember { MutableInteractionSource() },
                            GlassPress(still, p.accent), role = Role.Button) { pick(date) }
                            .semantics { this.selected = isChosen; contentDescription = date.toString() },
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
                            if (lit > 0f) {
                                val angle = (1f - lit) * 3.14159f
                                drawCircle(p.gold.copy(lit), 2.1.dp.toPx(),
                                    center + Offset(kotlin.math.sin(angle) * r, -kotlin.math.cos(angle) * r))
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
                            .clickable(remember { MutableInteractionSource() },
                                GlassPress(Infoset.env.reducedMotion || Infoset.env.lowGpu, p.accent)) { pick(m.atDay(day.dayOfMonth.coerceAtMost(m.lengthOfMonth()))) }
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
