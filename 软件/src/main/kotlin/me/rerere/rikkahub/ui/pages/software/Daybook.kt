package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.*
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Edit03
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.vault.*
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.style.TextOverflow
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import me.rerere.rikkahub.ui.context.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.paperGrain
import org.koin.compose.koinInject

@Composable
internal fun LifeTabs(labels: List<String>, selected: Int, tag: String, select: (Int) -> Unit) {
    val p = Infoset.palette
    val travel = rememberLensTravel(selected, Infoset.env.reducedMotion || Infoset.env.lowGpu)
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val change: (Int) -> Unit = { i ->
        if (i != selected) {
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            select(i)
        }
    }
    GlassTabTrack(
        count = labels.size,
        travel = travel,
        palette = p,
        backdrop = null,
        modifier = Modifier.fillMaxWidth(),
        tag = tag,
        onRelease = change
    ) {
        labels.forEachIndexed { i, label ->
            val focus = travel.finger.floatValue.let { if (it.isFinite()) kotlin.math.round(it).toInt() else selected }
            Box(
                Modifier.weight(1f).clip(CircleShape).selectable(selected == i, role = Role.Tab, onClick = { change(i) })
                    .heightIn(min = 46.dp).padding(horizontal = 3.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    style = Infoset.type.title,
                    color = if (focus == i) p.accent else p.ink2,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

@Composable
internal fun LifeAction(icon: ImageVector, label: String, click: () -> Unit) {
    IconButton(onClick = click) { Icon(icon, label, Modifier.size(21.dp), tint = Infoset.palette.ink) }
}

private fun Modifier.stitch(ink: Color, thread: Color, open: Boolean, left: Boolean) = drawBehind {
    val x = 11.dp.toPx()
    val pitch = 7.dp.toPx()
    val gap = if (open) 3.dp.toPx() else 1.dp.toPx()
    for (side in listOf(-1, 1)) {
        val edge = x + side * gap
        drawLine(ink.copy(.24f), Offset(edge, 0f), Offset(edge, size.height), .8.dp.toPx())
        var y = if (side == 1) pitch * .5f else 0f
        while (y < size.height) {
            drawLine(ink.copy(.32f), Offset(edge, y), Offset(edge + side * 3.dp.toPx(), y), 1.dp.toPx())
            y += pitch
        }
    }
    val c = Offset(x + (if (left) -gap else gap), 20.dp.toPx())
    drawCircle(thread.copy(.14f), 8.dp.toPx(), c)
    drawCircle(thread, 4.dp.toPx(), c)
    drawCircle(Color.White.copy(.9f), 1.5.dp.toPx(), c - Offset(1.dp.toPx(), 1.dp.toPx()))
}

@Composable
internal fun OrbitChip(text: String, active: Boolean = false, click: () -> Unit) {
    val p = Infoset.palette
    val fill by androidx.compose.animation.animateColorAsState(
        if (active) p.accent.copy(.23f) else p.sheet.copy(.55f),
        animationSpec = androidx.compose.animation.core.tween(if (Infoset.env.reducedMotion) 0 else 190),
        label = "月轨"
    )
    Box(
        Modifier.heightIn(min = 42.dp).hairlineGlass(CircleShape, p, elevation = 2.dp)
            .clip(CircleShape).background(fill).clickable(onClick = click).padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = Infoset.type.title, color = if (active) p.accent else p.ink)
    }
}

@Composable
internal fun DayCanvas(title: String, subtitle: String, action: @Composable () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    val p = Infoset.palette
    val nav = LocalNavController.current
    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(p.accent.copy(.12f), p.base, p.base)))
            .safeDrawingPadding().imePadding().padding(horizontal = 18.dp).padding(bottom = LocalSoftwareDockInset.current)
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundBack({ nav.popBackStack() }, "返回")
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, style = Infoset.type.section)
                Text(subtitle, style = Infoset.type.label)
            }
            action()
        }
        body()
    }
}

@Composable
internal fun DiaryPage(db: AppDatabase = koinInject()) = SoftwareVisualHost {
    val actor = LocalSettings.current.assistantId
    val context = LocalContext.current
    key(actor) { DiaryTimeline(remember(actor, db) { DiaryStore(context, actor, db.lifeDao()) }) }
}

private class Writing(val previous: DiaryPageView? = null)

@Composable
private fun DiaryTimeline(book: DiaryStore) {
    val p = Infoset.palette
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ordinary-diary", android.content.Context.MODE_PRIVATE) }
    var dense by remember { mutableStateOf(prefs.getBoolean("dense", false)) }
    var menu by remember { mutableStateOf(false) }
    var transfer by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var author by remember { mutableIntStateOf(0) }
    var edit by remember { mutableStateOf<Writing?>(null) }
    var jumpTo by remember { mutableStateOf<UUID?>(null) }
    var expanded by remember { mutableStateOf<UUID?>(null) }
    var pages by remember { mutableStateOf<List<DiaryPageView>>(emptyList()) }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    val revision by DeviceJournal.changes.collectAsState()
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) reload++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val today = diaryDay(now)
    LaunchedEffect(revision, reload) {
        // Remove stale grants before doing any disk work, including on return from background.
        pages = pages.filterNot { it.owner == DiaryOwner.AIRE && it.visibility == DiaryVisibility.PRIVATE && it.content != null }
        try {
            pages = book.pages(DiaryOwner.YIN)
            error = ""
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            pages = emptyList()
            error = "读取失败，原件已保留。点这里重试"
        }
    }
    LaunchedEffect(pages) {
        while (true) {
            now = System.currentTimeMillis()
            val end = pages.mapNotNull { it.access.until }.filter { it > now }.minOrNull()
            delay(minOf(30_000L, (end ?: Long.MAX_VALUE) - now).coerceAtLeast(1L))
        }
    }
    val visible = remember(pages, now) {
        pages.map { row ->
            if (row.owner == DiaryOwner.AIRE && row.visibility == DiaryVisibility.PRIVATE && !row.access.active(now)) {
                row.locked()
            } else row
        }
    }
    val dates = remember(visible, author) {
        visible.filter { author == 0 || (it.owner == DiaryOwner.YIN) == (author == 1) }
            .groupingBy { it.day }.eachCount()
    }
    val shown = remember(visible, query, author) {
        visible.filter {
            (author == 0 || (it.owner == DiaryOwner.YIN) == (author == 1)) && it.matches(query.trim())
        }
    }
    val hits = remember(shown, query) {
        val word = query.trim()
        buildList<Pair<Int, Int>> {
            if (word.isNotEmpty()) shown.forEachIndexed { i, row ->
                val body = row.content?.body.orEmpty()
                var at = body.indexOf(word, ignoreCase = true)
                if (at < 0) add(i to -1)
                while (at >= 0) {
                    add(i to at)
                    at = body.indexOf(word, at + word.length, true)
                }
            }
        }
    }
    var cursor by remember(hits) { mutableIntStateOf(0) }
    val hit = hits.getOrNull(cursor)
    LaunchedEffect(query, author) { list.scrollToItem(0) }
    LaunchedEffect(jumpTo, shown) {
        val id = jumpTo ?: return@LaunchedEffect
        val i = shown.indexOfFirst { it.id == id }
        if (i >= 0) {
            list.scrollToItem(i)
            jumpTo = null
        }
    }
    LaunchedEffect(hit, shown) {
        if (hit != null) {
            expanded = shown[hit.first].id
            list.scrollToItem(hit.first)
        }
    }
    fun change(row: DiaryPageView, move: DiaryAction) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                book.change(row.id, row.version, DiaryOwner.YIN, move)
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "这一页有了变化，点这里重新读取"
            } finally { busy = false }
        }
    }
    if (transfer) VaultMovePanel(diaryOnly = true) { transfer = false }
    DayCanvas("日记", today.replace("-", " · "), {
        LifeAction(HugeIcons.Search01, "搜索日记") {
            searching = !searching
            menu = false
            query = ""
        }
        LifeAction(HugeIcons.Settings03, "日记设置") { menu = !menu }
    }) {
        LifeTabs(listOf("合页", "我的日记", "Aire 的日记"), author, "diary.tabs") { author = it }
        androidx.compose.animation.AnimatedVisibility(menu) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                OrbitChip("紧凑排版", dense) {
                    dense = !dense
                    prefs.edit().putBoolean("dense", dense).apply()
                }
                OrbitChip("加密备份与迁入") { menu = false; transfer = true }
            }
        }
        androidx.compose.animation.AnimatedVisibility(searching) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(top = 10.dp),
                singleLine = true, placeholder = { Text("日期、文字、#标签或附件名") }, shape = CircleShape)
        }
        if (searching && dates.isNotEmpty()) {
            LazyRow(Modifier.fillMaxWidth().padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                items(dates.keys.toList(), key = { it }) { day ->
                    OrbitChip(day + "  ·  " + dates[day], day == query) { query = if (query == day) "" else day }
                }
            }
        }
        if (hit != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { cursor = (cursor + hits.size - 1) % hits.size }) { Text("上一处") }
                Text("${cursor + 1} / ${hits.size}", style = Infoset.type.label)
                TextButton(onClick = { cursor = (cursor + 1) % hits.size }) { Text("下一处") }
            }
        }
        if (error.isNotEmpty()) Text(error, Modifier.clickable { reload++ }.padding(12.dp), color = p.accent)
        val request = visible.firstOrNull { it.owner == DiaryOwner.YIN && it.access.pending }
        if (request != null) {
            TextButton(onClick = {
                query = ""
                author = 0
                expanded = request.id
                jumpTo = request.id
            }) { Text("Aire 想读你 ${request.day} 的一页") }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = 100.dp)) {
                if (shown.isEmpty() && error.isEmpty()) item {
                    Text(when {
                        !loaded -> "正在翻开…"
                        query.isBlank() -> "今天的纸页还是空的"
                        else -> "没有找到这一页"
                    }, Modifier.padding(24.dp), style = Infoset.type.bodySmall)
                }
                itemsIndexed(shown, key = { _, row -> row.id.toString() }) { i, row ->
                    val mine = row.owner == DiaryOwner.YIN
                    val ink = if (mine) p.accent else p.gold
                    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
                    val open = expanded == row.id
                    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    Column(if (still || row.visibility == DiaryVisibility.PRIVATE) Modifier else Modifier.animateItem()) {
                        if (shown.getOrNull(i - 1)?.day != row.day) {
                            val date = LocalDate.parse(row.day)
                            Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("%02d".format(date.dayOfMonth), style = Infoset.type.section)
                                Text("${date.year} 年 ${date.monthValue} 月   周${"一二三四五六日"[date.dayOfWeek.value - 1]}",
                                    Modifier.padding(horizontal = 10.dp), style = Infoset.type.label)
                                HorizontalDivider(Modifier.weight(1f), color = p.line)
                                if (row.day == today) Text("  今天", style = Infoset.type.label, color = p.accent)
                            }
                        }
                        val shape = RoundedCornerShape(6.dp, 23.dp, 23.dp, 23.dp)
                        Box(Modifier.fillMaxWidth().stitch(p.ink3, ink, open, mine).padding(start = 29.dp, bottom = 10.dp)) {
                            Column(Modifier.fillMaxWidth().hairlineGlass(shape, p, tint = if (open) .80f else .45f, elevation = 2.dp)
                                .clip(shape).paperGrain(.028f, p.night)
                                .clickable(interactionSource = press, indication = GlassPress(still, ink)) {
                                    expanded = if (open) null else row.id
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }.animateContentSize(tween(if (still) 0 else 280)).padding(horizontal = 15.dp, vertical = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    DiaryMoon(row.content != null, ink, still)
                                    Text((if (mine) "我" else "Aire") + "   ·   " + row.created.clockLabel(),
                                        Modifier.weight(1f).padding(start = 8.dp), style = Infoset.type.label, color = p.ink2)
                                    if (row.visibility == DiaryVisibility.PRIVATE) Text(
                                        row.sharingLabel(now, mine), style = Infoset.type.label, color = ink)
                                    if (mine && row.day == today && !row.imported) {
                                        LifeAction(HugeIcons.Edit01, "编辑这一段") {
                                            scope.launch {
                                                try {
                                                    edit = Writing(book.page(row.id, DiaryOwner.YIN))
                                                } catch (e: CancellationException) {
                                                    throw e
                                                } catch (_: Exception) {
                                                    error = "读取失败，点这里重试"
                                                }
                                            }
                                        }
                                    }
                                }
                                val content = row.content
                                if (content == null) {
                                    Text(if (row.access.pending) "等 Aire 回应" else "Aire 合上了这一页",
                                        Modifier.padding(top = 10.dp), style = Infoset.type.body, color = p.ink2)
                                } else {
                                    if (content.title.isNotBlank()) Text(content.title, Modifier.padding(top = 9.dp), style = Infoset.type.title)
                                    var layout by remember(content.body, dense) { mutableStateOf<TextLayoutResult?>(null) }
                                    LaunchedEffect(hit, layout, open) {
                                        if (open && hit != null && hit.first == i && hit.second in content.body.indices) {
                                            val y = layout?.getBoundingBox(hit.second)?.top ?: return@LaunchedEffect
                                            list.scrollToItem(i, y.toInt())
                                        }
                                    }
                                    val word = query.trim()
                                    val rich = remember(content.body, word, hit, ink, i) {
                                        buildAnnotatedString {
                                            append(content.body)
                                            if (word.isNotEmpty()) {
                                                var at = content.body.indexOf(word, ignoreCase = true)
                                                while (at >= 0) {
                                                    addStyle(SpanStyle(background = ink.copy(if (hit?.first == i && hit.second == at) .46f else .16f)), at, at + word.length)
                                                    at = content.body.indexOf(word, at + word.length, true)
                                                }
                                            }
                                        }
                                    }
                                    Text(rich, Modifier.padding(top = 9.dp), color = p.ink,
                                        style = if (dense) Infoset.type.body else Infoset.type.bodyLong,
                                        maxLines = if (open) Int.MAX_VALUE else if (dense) 3 else 6,
                                        overflow = TextOverflow.Ellipsis, onTextLayout = { layout = it })
                                    if (content.tags.isNotEmpty()) {
                                        Text(content.tags.joinToString("   ") { "#$it" }, Modifier.padding(top = 8.dp),
                                            style = Infoset.type.label, color = ink)
                                    }
                                    if (open && row.imported) Text(content.source, Modifier.padding(top = 8.dp), style = Infoset.type.label)
                                    if (content.files.isNotEmpty()) DiaryAttachments(book, row, open)
                                }
                                if (row.visibility == DiaryVisibility.PRIVATE && (open || row.content == null || row.access.pending)) {
                                    DiarySharing(row, now, busy) { change(row, it) }
                                }
                            }
                        }
                    }
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp)
                .hairlineGlass(CircleShape, p, tint = .82f, elevation = 8.dp).clip(CircleShape)
                .clickable { edit = Writing() }.padding(horizontal = 20.dp, vertical = 13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(HugeIcons.Edit03, null, Modifier.size(18.dp), tint = p.accent)
                    Text("写今天", style = Infoset.type.title, color = p.accent)
                }
            }
        }
    }
    edit?.let { writing ->
        DiaryEditor(book, writing.previous, { edit = null }) { id ->
            edit = null
            query = ""
            author = 0
            expanded = id
            jumpTo = id
        }
    }
}

@Composable
private fun DiaryMoon(open: Boolean, ink: Color, still: Boolean) {
    val light by animateFloatAsState(if (open) 1f else .18f, tween(if (still) 0 else 420), label = "月相")
    Canvas(Modifier.size(25.dp)) {
        val r = size.minDimension * .31f
        drawCircle(ink.copy(.15f), r)
        drawArc(ink.copy(.56f), -27f, 295f, false, Offset(0f, size.height * .24f),
            Size(size.width, size.height * .52f), style = Stroke(.8.dp.toPx()))
        drawCircle(ink, r, center, style = Stroke(.85.dp.toPx()))
        val origin = center
        val illuminated = androidx.compose.ui.graphics.Path().apply {
            moveTo(origin.x, origin.y - r)
            cubicTo(origin.x + 1.33f*r, origin.y-r, origin.x + 1.33f*r, origin.y+r, origin.x, origin.y+r)
            val limb = origin.x + 1.33f*r*(1 - 2*light)
            cubicTo(limb, origin.y+r, limb, origin.y-r, origin.x, origin.y-r)
        }
        drawPath(illuminated, Brush.linearGradient(listOf(ink.copy(.4f), ink)))
        drawCircle(ink, 1.4.dp.toPx(), Offset(size.width * .9f, size.height * .35f))
    }
}
