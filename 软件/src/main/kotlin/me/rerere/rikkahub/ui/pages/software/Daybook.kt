package me.rerere.rikkahub.ui.pages.software

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.interaction.MutableInteractionSource
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import me.rerere.rikkahub.ui.components.ui.SetGlassSwitch
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.ArrowLeft01
import androidx.compose.foundation.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.*
import dev.chrisbanes.haze.HazeState
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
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
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.vault.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import me.rerere.rikkahub.ui.context.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.paperGrain
import org.koin.compose.koinInject

@Composable
internal fun LifeTabs(labels: List<String>, selected: Int, tag: String, glass: HazeState? = null, compact: Boolean = false, select: (Int) -> Unit) {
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
        backdrop = glass,
        modifier = Modifier.fillMaxWidth(),
        tag = tag,
        onRelease = change
    ) {
        labels.forEachIndexed { i, label ->
            val focus = travel.finger.floatValue.let { if (it.isFinite()) kotlin.math.round(it).toInt() else selected }
            Box(
                Modifier.weight(1f).clip(CircleShape).selectable(selected == i, role = Role.Tab, onClick = { change(i) })
                    .heightIn(min = if (compact) 36.dp else 46.dp).padding(horizontal = 3.dp, vertical = if (compact) 4.dp else 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    style = if (compact) Infoset.type.bodySmall else Infoset.type.title,
                    color = if (focus == i) p.accent else p.ink2,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

@Composable
internal fun LifeAction(icon: ImageVector, label: String, click: () -> Unit) {
    LifePress(click) { Icon(icon, label, Modifier.size(21.dp), tint = Infoset.palette.ink) }
}

@Composable
internal fun LifePress(click: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape)
        .clickable(remember { MutableInteractionSource() }, GlassPress(Infoset.env.reducedMotion || Infoset.env.lowGpu,
            Infoset.palette.accent), role = Role.Button, onClick = click), contentAlignment = Alignment.Center) { content() }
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
    var tilt by remember { mutableStateOf(prefs.getBoolean("tilt", true)) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var author by remember { mutableStateOf<DiaryOwner?>(null) }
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
    val searchList = rememberLazyListState()
    val overview = rememberLazyListState()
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
        visible.filter { author == null || it.owner == author }.groupingBy { it.day }.eachCount()
    }
    val shown = remember(visible, query, author) {
        visible.filter { (author == null || it.owner == author) && it.matches(query.trim()) }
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

    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val nav = LocalNavController.current
    val selected = visible.firstOrNull { it.id == expanded }
    val reading = selected != null
    val scroll = rememberScrollState()
    fun back() {
        when {
            menu -> menu = false
            searching -> { query = ""; searching = false; expanded = null }
            expanded != null -> expanded = null
            author != null -> author = null
            else -> nav.popBackStack()
        }
    }
    BackHandler(enabled = menu || reading || searching || author != null) { back() }
    fun openOwner(side: DiaryOwner?, first: UUID? = null) {
        expanded = null
        jumpTo = first
        author = side
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    LaunchedEffect(hit, shown, searching) {
        if (searching) {
            expanded = hit?.let { shown[it.first].id }
            if (hit == null && query.isBlank()) searchList.scrollToItem(0)
        }
    }
    LaunchedEffect(expanded) { scroll.scrollTo(0) }
    val scene = when {
        edit != null -> "paper"
        menu -> "preferences"
        searching || reading -> "reader"
        else -> author?.name ?: "curtain"
    }
    val direction = author == DiaryOwner.AIRE
    AnimatedContent(scene, modifier = Modifier.fillMaxSize().background(p.base), transitionSpec = {
        val backToCover = targetState == "curtain"
        val back = initialState == "preferences" || initialState == "paper" ||
            (initialState == "reader" && targetState !in setOf("preferences", "paper")) || backToCover
        val mirrored = (backToCover && initialState == "AIRE") || (initialState == "curtain" && direction)
        pageTravel(back, mirrored, still, dockSwitch = true)
    }, label = "日记悦动") { surface ->
    val writing = remember(surface) { edit }
    if (surface == "paper" && writing != null) {
        DiaryEditor(book, writing.previous, { edit = null }) { id ->
            edit = null
            query = ""
            searching = false
            author = DiaryOwner.YIN
            expanded = id
            jumpTo = id
        }
        return@AnimatedContent
    }
    if (surface == "preferences") {
        DaybookPreferences(dense, tilt, { dense = it; prefs.edit().putBoolean("dense", it).apply() },
            { tilt = it; prefs.edit().putBoolean("tilt", it).apply() }) { menu = false }
        return@AnimatedContent
    }
    val cover = surface == "curtain"
    val side = when (surface) {
        "AIRE" -> DiaryOwner.AIRE
        "YIN" -> DiaryOwner.YIN
        else -> author
    }
    val light = if (side == DiaryOwner.AIRE) p.gold else p.accent
    Box(Modifier.fillMaxSize().background(p.base)
        .background(Brush.horizontalGradient(listOf(light.copy(.09f), p.base, light.copy(.06f))))
        .padding(bottom = LocalSoftwareDockInset.current)) {
        if (cover) {
            DiaryCurtain(visible, today, overview, tilt && !still, still, ::openOwner) {
                edit = Writing()
            }
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            SearchHeader(searching, still) { active ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (active) {
                        SearchCapsule(query, { query = it }, "日期、文字、标签或附件", { back() }, active = searching)
                    } else {
                        LifeBack { back() }
                        Spacer(Modifier.weight(1f))
                        Row(Modifier.hairlineGlass(CircleShape, p, tint = .71f, elevation = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            LifeAction(HugeIcons.Search01, "搜索日记") { expanded = null; searching = true }
                            LifeAction(HugeIcons.Settings03, "日记设置") { menu = true }
                        }
                    }
                }
            }
            if (searching && dates.isNotEmpty()) {
                LazyRow(contentPadding = PaddingValues(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(dates.keys.toList(), key = { it }) { day ->
                        OrbitChip(day + "  ·  " + dates[day], day == query) { query = if (query == day) "" else day }
                    }
                }
            }
            if (searching && hit != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { cursor = (cursor + hits.size - 1) % hits.size }) { Text("上一处") }
                    Text("${cursor + 1} / ${hits.size}", style = Infoset.type.label)
                    TextButton(onClick = { cursor = (cursor + 1) % hits.size }) { Text("下一处") }
                }
            }
            if (error.isNotEmpty()) {
                Text(error, Modifier.align(Alignment.CenterHorizontally).background(p.sheet, CircleShape)
                    .clickable { reload++ }.padding(12.dp), color = p.accent)
            }
            val request = visible.firstOrNull { it.owner == DiaryOwner.YIN && it.access.pending }
            if (cover && request != null) {
                TextButton(onClick = {
                    author = DiaryOwner.YIN
                    expanded = request.id
                }, modifier = Modifier.align(Alignment.CenterHorizontally).background(p.sheet, CircleShape)) {
                    Text("Aire 想读你 ${request.day} 的一页")
                }
            }
            if (selected != null && surface == "reader") {
                key(selected.id) {
                    DiaryLeaf(book, selected, now, dense, still, busy, scroll, query.trim(), hit?.second ?: -1,
                        { change(selected, it) }, remove = {
                            if (!busy) {
                                busy = true
                                scope.launch {
                                    try {
                                        book.delete(selected.id, selected.version, DiaryOwner.YIN)
                                        expanded = null
                                        jumpTo = null
                                    } catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { error = "删除未完成，点这里核对这一页" }
                                    finally { busy = false }
                                }
                            }
                        }) {
                        scope.launch {
                            try {
                                edit = Writing(book.page(selected.id, DiaryOwner.YIN))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                error = "读取失败，点这里重试"
                            }
                        }
                    }
                }
            } else if (!cover) {
                if (searching && shown.isEmpty() && loaded) Text("没有找到这一页", Modifier.padding(18.dp), style = Infoset.type.bodySmall)
                else key(side, searching) {
                    val rows = if (surface == "reader") shown else visible.filter { it.owner == side }
                    HangingDays(rows, side, if (surface == "reader") searchList else list, jumpTo, still, { jumpTo = null }, { openOwner(null) }) {
                        jumpTo = it
                        expanded = it
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            }
        }
    }
    }
}

@Composable
internal fun LifeBack(click: () -> Unit) {
    Box(Modifier.hairlineGlass(CircleShape, Infoset.palette, tint = .72f, elevation = 4.dp),
        contentAlignment = Alignment.Center) {
        LifeAction(HugeIcons.ArrowLeft01, "返回", click)
    }
}

@Composable
private fun DaybookPreferences(dense: Boolean, tilt: Boolean, density: (Boolean) -> Unit,
    motion: (Boolean) -> Unit, close: () -> Unit) {
    val p = Infoset.palette
    var transfer by remember { mutableStateOf(false) }
    if (transfer) VaultMovePanel(diaryOnly = true) { transfer = false }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(p.accent.copy(.12f), p.base, p.base)))
        .safeDrawingPadding().padding(horizontal = 18.dp).padding(bottom = LocalSoftwareDockInset.current)
        .verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            LifeBack(close)
            Text("日记设置", Modifier.padding(start = 12.dp), style = Infoset.type.section, color = p.ink)
        }
        Text("阅读与天幕", Modifier.padding(14.dp), style = Infoset.type.label, color = p.ink2)
        val shape = RoundedCornerShape(22.dp)
        val glass = Modifier.clip(shape).background(Brush.linearGradient(listOf(p.paper.copy(.68f), p.accent.copy(.065f))))
            .border(1.dp, p.lineFaint, shape)
        Column(glass) {
            listOf("紧凑排版" to dense, "倾斜手机看星空" to tilt).forEachIndexed { i, pair ->
                val toggle = if (i == 0) density else motion
                Row(Modifier.fillMaxWidth().clickable { toggle(!pair.second) }.padding(16.dp, 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(pair.first, Modifier.weight(1f), style = Infoset.type.body)
                    SetGlassSwitch(pair.second, toggle)
                }
                if (i == 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = p.lineFaint)
            }
        }
        Text("数据", Modifier.padding(14.dp), style = Infoset.type.label, color = p.ink2)
        Row(Modifier.fillMaxWidth().then(glass).clickable { transfer = true }.padding(17.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("加密备份与迁入", style = Infoset.type.title)
                Text("两人的日记、附件与分享记录", style = Infoset.type.bodySmall, color = p.ink2)
            }
            Text("›", fontSize = 26.sp, color = p.ink2)
        }
    }
}

@Composable
private fun DiaryLeaf(
    book: DiaryStore, row: DiaryPageView, now: Long, dense: Boolean, still: Boolean, busy: Boolean,
    scroll: ScrollState, word: String, match: Int, change: (DiaryAction) -> Unit, remove: () -> Unit, edit: () -> Unit
) {
    val p = Infoset.palette
    val mine = row.owner == DiaryOwner.YIN
    val ink = if (mine) p.accent else p.gold
    val context = LocalContext.current
    var confirm by remember(row.id, row.version) { mutableStateOf(false) }
    if (confirm && mine && !row.imported) {
        AlertDialog(onDismissRequest = { confirm = false }, title = { Text("删除这一篇？") },
            text = { Text("将从这台设备移除 " + row.day + " 的这一篇和其中的附件。") },
            confirmButton = { TextButton(enabled = !busy, onClick = { confirm = false; remove() }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
    }
    val paper = RoundedCornerShape(5.dp, 24.dp, 8.dp, 24.dp)
    val reveal = remember { androidx.compose.animation.core.Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { if (!still) reveal.animateTo(1f, tween(360)) }
    Column(Modifier.fillMaxSize().padding(14.dp, 8.dp).graphicsLayer {
        val t = 1f - reveal.value
        rotationX = -14f * t
        scaleX = 1f - .25f * t
        scaleY = 1f - .48f * t
        alpha = 1f - .68f * t
        cameraDistance = 24f * density
    }.hairlineGlass(paper, p, tint = .82f, elevation = 7.dp).clip(paper)
        .background(p.paper.copy(.93f)).paperGrain(.036f, p.night)
        .verticalScroll(scroll).padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DiaryMoon(row.content != null, ink, still)
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text((if (mine) "隐" else "Aire") + "   ·   " + row.day + "   " + row.created.clockLabel(), style = Infoset.type.label)
                if (row.visibility == DiaryVisibility.PRIVATE) Text(row.sharingLabel(now, mine), style = Infoset.type.label, color = ink)
            }
            if (mine && row.day == diaryDay(now) && !row.imported) LifeAction(HugeIcons.Edit01, "编辑这一篇", edit)
        }
        if (mine && !row.imported) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !busy, onClick = {
                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_TEXT, row.content?.body)
                }
                context.startActivity(android.content.Intent.createChooser(intent, "分享这篇日记的文字"))
            }) { Text("分享文字") }
            LifeAction(HugeIcons.Delete01, "删除这篇日记") { if (!busy) confirm = true }
        }
        val content = row.content
        if (content == null) {
            Spacer(Modifier.height(52.dp))
            DiaryEye(row.access.pending, still, busy) {
                change(if (row.access.pending) DiaryAction.WITHDRAW else DiaryAction.REQUEST)
            }
        } else {
            if (content.title.isNotBlank()) Text(content.title, Modifier.padding(top = 15.dp), style = Infoset.type.section)
            var layout by remember(content.body, dense) { mutableStateOf<TextLayoutResult?>(null) }
            LaunchedEffect(match, layout, word) {
                val y = if (match in content.body.indices) layout?.getBoundingBox(match)?.top?.toInt() else 0
                if (y != null) scroll.scrollTo(y)
            }
            val rich = remember(content.body, word, match, ink) {
                buildAnnotatedString {
                    append(content.body)
                    if (word.isNotEmpty()) {
                        var at = content.body.indexOf(word, ignoreCase = true)
                        while (at >= 0) {
                            addStyle(SpanStyle(background = ink.copy(if (match == at) .46f else .16f)), at, at + word.length)
                            at = content.body.indexOf(word, at + word.length, true)
                        }
                    }
                }
            }
            Text(rich, Modifier.padding(top = 18.dp), color = p.ink, style = if (dense) Infoset.type.body else Infoset.type.bodyLong,
                onTextLayout = { layout = it })
            if (content.tags.isNotEmpty()) Text(content.tags.joinToString("   ") { "#$it" }, Modifier.padding(top = 16.dp),
                style = Infoset.type.label, color = ink)
            if (row.imported) Text(content.source, Modifier.padding(top = 8.dp), style = Infoset.type.label)
            if (content.files.isNotEmpty()) DiaryAttachments(book, row, true)
        }
        if (row.visibility == DiaryVisibility.PRIVATE) DiarySharing(row, now, busy, change)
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
