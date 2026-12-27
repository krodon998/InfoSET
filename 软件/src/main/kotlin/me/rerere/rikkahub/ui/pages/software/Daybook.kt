package me.rerere.rikkahub.ui.pages.software

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.nestedscroll.nestedScroll
import me.rerere.hugeicons.stroke.Notification01
import me.rerere.hugeicons.stroke.Share03
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.pages.mailbox.mailGlass
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.theme.CustomColors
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
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import me.rerere.rikkahub.ui.context.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.paperGrain
import me.rerere.rikkahub.ui.pages.software.visual.readerEdges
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
            .clip(CircleShape).background(fill).clickable(remember { MutableInteractionSource() },
                GlassPress(Infoset.env.reducedMotion || Infoset.env.lowGpu, p.accent), onClick = click).padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = Infoset.type.title, color = if (active) p.accent else p.ink)
    }
}

@Composable
internal fun DiaryPage(
    db: AppDatabase = koinInject(),
    initialSharedReference: String? = null,
    onShareDiary: ((String) -> Unit)? = null,
) = SoftwareVisualHost {
    val actor = LocalSettings.current.assistantId
    val context = LocalContext.current
    key(actor, initialSharedReference) {
        DiaryTimeline(remember(actor, db) { DiaryStore(context, actor, db.lifeDao()) },
            initialSharedReference, onShareDiary)
    }
}

private class Writing(val previous: DiaryPageView? = null)

// Positive travel reveals Aire from the left. A single drag can only move
// one panel, so a fast return to the zipper never opens the opposite side.
internal fun diaryDestination(side: DiaryOwner?, position: Float, velocity: Float): DiaryOwner? {
    if (!position.isFinite()) return side
    val projected = position + velocity.coerceIn(-2.5f, 2.5f) * .10f
    return when (side) {
        DiaryOwner.AIRE -> side.takeIf { projected > .83f }
        DiaryOwner.YIN -> side.takeIf { projected < -.83f }
        null -> when {
            projected > .17f -> DiaryOwner.AIRE
            projected < -.17f -> DiaryOwner.YIN
            else -> null
        }
    }
}

@Composable
private fun DiaryTimeline(book: DiaryStore, sharedReference: String?, onShareDiary: ((String) -> Unit)?) {
    val p = Infoset.palette
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ordinary-diary", android.content.Context.MODE_PRIVATE) }
    var dense by remember { mutableStateOf(prefs.getBoolean("dense", false)) }
    var menu by remember { mutableStateOf(false) }
    var bin by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf<DiaryReceipt?>(null) }
    LaunchedEffect(recent) {
        if (recent != null) {
            delay(8_000L)
            recent = null
        }
    }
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
    var verifiedRevision by remember { mutableLongStateOf(-1L) }
    var verifiedReload by remember { mutableIntStateOf(-1) }
    val scope = rememberCoroutineScope()
    val aireList = rememberLazyListState()
    val yinList = rememberLazyListState()
    val searchList = rememberLazyListState()
    val overview = rememberLazyListState()
    val seamState = remember { mutableFloatStateOf(.67f) }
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
    val toaster = LocalToaster.current
    val currentRevision = revision
    val currentReload = reload
    LaunchedEffect(currentRevision, currentReload) {
        // Keep the selected page in place while the refreshed permission is being checked.
        pages = pages.map { if (it.owner == DiaryOwner.AIRE && it.visibility == DiaryVisibility.PRIVATE) it.locked() else it }
        try {
            val fresh = book.pages(DiaryOwner.YIN)
            now = System.currentTimeMillis()
            pages = fresh
            verifiedRevision = currentRevision
            verifiedReload = currentReload
            error = ""
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            pages = emptyList()
            loaded = false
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
    val refreshing = verifiedRevision != currentRevision || verifiedReload != currentReload
    val visible = remember(pages, now, refreshing) {
        pages.map { row ->
            if (row.owner == DiaryOwner.AIRE && row.visibility == DiaryVisibility.PRIVATE &&
                (refreshing || !row.access.active(now))) {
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
                toaster.show("这一页有了变化，正在刷新")
                reload++
            } finally { busy = false }
        }
    }

    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val freezeSearch = Infoset.env.reducedMotion || Infoset.env.thermalSevere
    val nav = LocalNavController.current
    fun purge(record: DiaryReceipt) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                book.purgeShared(record, DiaryOwner.YIN)
                if (recent?.receipt == record.receipt) recent = null
                toaster.show("已彻底删除")
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toaster.show("删除未完成，已重新读取回收站")
                reload++
            } finally { busy = false }
        }
    }
    fun restore(record: DiaryReceipt) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                book.restoreShared(record.id, record.version, DiaryOwner.YIN, record.receipt)
                recent = null
                bin = false
                menu = false
                query = ""
                searching = false
                author = DiaryOwner.YIN
                jumpTo = record.id
                expanded = record.id
                toaster.show("已恢复日记")
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                reload++
                toaster.show("恢复未完成，正在刷新回收站")
            } finally { busy = false }
        }
    }
    // A reference opens only the actual shared page. Do not fall through to a different page
    // or expose a formerly shared entry after it becomes private.
    val selected = if (sharedReference != null) visible.firstOrNull {
        it.id.toString() == sharedReference && it.visibility == DiaryVisibility.SHARED &&
            it.content != null && !refreshing
    } else visible.firstOrNull { it.id == expanded }
    val reading = selected != null
    if (sharedReference != null && selected == null) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
            if (error.isBlank() && (!loaded || refreshing)) CircularProgressIndicator()
            else TextButton(onClick = { nav.popBackStack() }) { Text("日记引用暂不可用，返回") }
            Box(Modifier.align(Alignment.TopStart).padding(16.dp)) { LifeBack { nav.popBackStack() } }
        }
        return
    }
    fun shareCurrent(row: DiaryPageView) {
        val callback = onShareDiary ?: return
        if (busy || refreshing || row.visibility != DiaryVisibility.SHARED || row.content == null) return
        scope.launch {
            try {
                val fresh = book.page(row.id, DiaryOwner.YIN)
                if (fresh.visibility == DiaryVisibility.SHARED && fresh.content != null) {
                    callback(fresh.id.toString())
                } else toaster.show("日记已不可共享")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { toaster.show("日记引用暂不可用"); reload++ }
        }
    }
    val scroll = rememberScrollState()
    fun back() {
        when {
            sharedReference != null -> nav.popBackStack()
            bin -> if (!busy) bin = false
            menu -> menu = false
            searching -> { query = ""; searching = false; expanded = null }
            expanded != null -> expanded = null
            author != null -> author = null
            else -> nav.popBackStack()
        }
    }
    BackHandler(enabled = bin || menu || reading || searching || author != null) { back() }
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
    // Dates and hanging leaves use one position throughout a gesture.
    // Keeping the header mounted lets SearchHeader finish its aperture in either direction.
    val scene = when {
        edit != null -> "paper"
        bin -> "trash"
        menu -> "preferences"
        reading && !searching -> "reader"
        else -> "book"
    }
    AnimatedContent(scene, modifier = Modifier.fillMaxSize().background(p.base), transitionSpec = {
        pageTravel(targetState == "book" || initialState == "paper" || initialState == "trash" ||
            (initialState == "preferences" && targetState != "trash"),
            false, still, dockSwitch = true)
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
    if (surface == "trash") {
        DiaryRecycleBin(book, revision, reload, busy, close = { if (!busy) bin = false }, restore = ::restore, purge = ::purge)
        return@AnimatedContent
    }
    if (surface == "preferences") {
        DaybookPreferences(dense, tilt, { dense = it; prefs.edit().putBoolean("dense", it).apply() },
            { tilt = it; prefs.edit().putBoolean("tilt", it).apply() }, openBin = { bin = true }) { menu = false }
        return@AnimatedContent
    }
    val shelf = surface == "book" && !searching
    var finger by remember { mutableFloatStateOf(Float.NaN) }
    val rest = when (author) { DiaryOwner.AIRE -> 1f; DiaryOwner.YIN -> -1f; null -> 0f }
    val moving by animateFloatAsState(if (finger.isFinite()) finger else rest,
        if (still || finger.isFinite()) snap() else spring(.90f, 345f), label = "天幕拉动")
    val progress = moving.coerceIn(-1f, 1f)
    val liveProgress by rememberUpdatedState(progress)
    val side = when {
        progress > 0f -> DiaryOwner.AIRE
        progress < 0f -> DiaryOwner.YIN
        else -> author
    }
    val fraction = kotlin.math.abs(progress).coerceIn(0f, 1f)
    val cover = shelf && author == null
    // Reset only once the curtain has closed. Returning from a page, settings or
    // search must keep the current spot, and closing must not jump mid-gesture.
    if (shelf && side == null) {
        LaunchedEffect(Unit) {
            aireList.requestScrollToItem(0)
            yinList.requestScrollToItem(0)
        }
    }
    val light = if (side == DiaryOwner.AIRE) p.gold else p.accent
    val glass = Brush.horizontalGradient(listOf(light.copy(.10f), p.base, light.copy(.065f)))
    val turn = if (!shelf) Modifier else Modifier.pointerInput(author, still) {
        val tracker = VelocityTracker()
        detectHorizontalDragGestures(
            onDragStart = { tracker.resetTracking(); finger = liveProgress },
            onDragCancel = { finger = Float.NaN },
            onDragEnd = {
                val next = diaryDestination(author, finger, tracker.calculateVelocity().x / size.width.coerceAtLeast(1))
                if (author != next) openOwner(next)
                finger = Float.NaN
            }
        ) { change, amount ->
            tracker.addPosition(change.uptimeMillis, change.position)
            change.consume()
            finger = (finger + amount / size.width.coerceAtLeast(1)).coerceIn(
                if (rest > 0f) 0f else -1f, if (rest < 0f) 0f else 1f
            )
        }
    }
    Box(Modifier.fillMaxSize().background(p.base).background(glass).clipToBounds()
        .padding(bottom = LocalSoftwareDockInset.current).then(turn)) {
        if (shelf) {
            // Keep the same cloth, stars, fold and zipper mounted through the whole gesture.
            // Each row hangs from the moving seam, without a second opaque page over the fabric.
            DiaryCurtain(visible, today, overview, tilt && !still, still, progress,
                ::openOwner, { edit = Writing() }, seamState)
            if (side != null && fraction > 0f) {
                val pagesForSide = remember(visible, side) { visible.filter { it.owner == side } }
                val left = side == DiaryOwner.AIRE
                val drape = diaryDrape(progress)
                Box(Modifier.fillMaxSize().graphicsLayer {
                    translationX = size.width * drape.shift
                    alpha = drape.leaves
                }.then(if (author == null) Modifier.clearAndSetSemantics {} else Modifier)
                    .fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                    .padding(top = 62.dp)) {
                    Box(Modifier.fillMaxWidth(.97f).fillMaxHeight()
                        .align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(
                            if (left) WindowInsetsSides.Start else WindowInsetsSides.End
                        ))) {
                        HangingDays(pagesForSide, side, if (left) aireList else yinList,
                            jumpTo, still, { jumpTo = null }, reserveUndo = recent != null) { id ->
                            if (author == side) {
                                jumpTo = id
                                expanded = id
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                    }
                }
            }
        }
        if (surface == "reader" && selected != null) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val topInset = with(density) { WindowInsets.safeDrawing.getTop(this).toDp() } + 62.dp
            val bottomInset = with(density) { WindowInsets.safeDrawing.getBottom(this).toDp() }
            // Document fills the scene. Its first and last lines reserve the safe
            // edges as scrollable content, not a fixed title/navigation bar.
            key(selected.id) {
                DiaryLeaf(book, selected, now, dense, still, busy || refreshing, scroll, "", -1,
                    immersiveTop = topInset, immersiveBottom = bottomInset) { change(selected, it) }
            }
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .testTag("diary.reader.controls"),
                verticalAlignment = Alignment.CenterVertically) {
                        LifeBack { back() }
                        Spacer(Modifier.weight(1f))
                        if (sharedReference == null && selected.owner == DiaryOwner.YIN && !selected.imported) {
                            DiaryActions(selected, now, busy || refreshing, still, floating = true,
                                shareToChat = if (onShareDiary != null && selected.visibility == DiaryVisibility.SHARED) {
                                    { shareCurrent(selected) }
                                } else null, edit = {
                                scope.launch {
                                    try { edit = Writing(book.page(selected.id, DiaryOwner.YIN)) }
                                    catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { toaster.show("读取失败，请再试一次") }
                                }
                            }, remove = {
                                if (!busy) {
                                    busy = true
                                    scope.launch {
                                        try {
                                            recent = book.delete(selected.id, selected.version, DiaryOwner.YIN)
                                            pages = pages.filterNot { it.id == selected.id }
                                            expanded = null
                                            jumpTo = null
                                        } catch (e: CancellationException) { throw e }
                                        catch (_: Exception) { toaster.show("删除未完成，正在刷新"); reload++ }
                                        finally { busy = false }
                                    }
                                }
                            })
                        } else if (sharedReference == null && onShareDiary != null &&
                            selected.visibility == DiaryVisibility.SHARED && selected.content != null) {
                            LifeAction(HugeIcons.Share03, "分享日记到叙说") { shareCurrent(selected) }
                        }
            }
        } else Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            val request = visible.firstOrNull { it.owner == DiaryOwner.YIN && it.access.pending }
            SearchHeader(searching, freezeSearch, iconFromEnd = 88.dp) { active ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (active) {
                        SearchCapsule(query, { query = it }, "日期、文字、标签或附件", { back() }, active = searching, clearLabel = "清空搜索")
                    } else {
                        LifeBack { back() }
                        Spacer(Modifier.weight(1f))
                        Row(Modifier.hairlineGlass(CircleShape, p, tint = .71f, elevation = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            if (cover && request != null) {
                                LifePress({
                                    author = DiaryOwner.YIN
                                    jumpTo = request.id
                                    expanded = request.id
                                }) {
                                    Box {
                                        Icon(HugeIcons.Notification01, "Aire 想读你 ${request.day} 的一页",
                                            Modifier.size(21.dp), tint = p.ink)
                                        Box(Modifier.align(Alignment.TopEnd).size(7.dp).background(p.gold, CircleShape))
                                    }
                                }
                            }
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
            if (selected != null && (surface == "reader" || searching)) {
                key(selected.id) {
                    DiaryLeaf(book, selected, now, dense, still, busy || refreshing, scroll, query.trim(), hit?.second ?: -1) {
                        change(selected, it)
                    }
                }
            } else if (searching) {
                if (shown.isEmpty() && loaded) Text("没有找到这一页", Modifier.padding(18.dp), style = Infoset.type.bodySmall)
                else HangingDays(shown, author, searchList, null, still, {}, latestAtBottom = false) {
                    query = ""
                    searching = false
                    author = visible.firstOrNull { row -> row.id == it }?.owner
                    jumpTo = it
                    expanded = it
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
        }
        if (error.isNotBlank()) {
            Text(error, Modifier.align(Alignment.Center).background(p.sheet, CircleShape)
                .clip(CircleShape).clickable { reload++ }.padding(12.dp), color = p.accent)
        }
        if (shelf) recent?.let { record ->
            Row(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp)
                .background(p.base.copy(alpha = 1f), CircleShape)
                .hairlineGlass(CircleShape, p, tint = .82f, elevation = 5.dp).padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("已移入回收站", color = p.ink, style = Infoset.type.bodySmall)
                TextButton(enabled = !busy, onClick = { restore(record) }) { Text("撤销") }
            }
        }
    }
    }
}

@Composable
private fun DiaryActions(row: DiaryPageView, now: Long, busy: Boolean, still: Boolean, floating: Boolean = false,
    shareToChat: (() -> Unit)? = null, edit: () -> Unit, remove: () -> Unit) {
    val context = LocalContext.current
    val p = Infoset.palette
    var open by remember(row.id) { mutableStateOf(false) }
    var confirm by remember(row.id, row.version) { mutableStateOf(false) }
    val shared = row.visibility == DiaryVisibility.SHARED
    if (confirm) SoftwareAlertDialog(onDismissRequest = { confirm = false },
        title = { Text(if (shared) "移到回收站？" else "永久删除这一篇？") },
        text = {
            Text(if (shared) "${row.day} 的这一篇将从双方的日记中隐藏。你可以在日记设置的回收站里恢复正文和附件。"
                else "将从这台设备移除 ${row.day} 的这一篇和其中的附件。私密日记不进回收站。")
        },
        confirmButton = { TextButton(enabled = !busy, onClick = { confirm = false; remove() }) {
            Text(if (shared) "移到回收站" else "永久删除")
        } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
    Box(Modifier.then(if (floating) Modifier.hairlineGlass(CircleShape, p, tint = .80f, elevation = 4.dp) else Modifier)) {
        LifePress({ open = true }) {
            Box(Modifier.semantics { contentDescription = "日记菜单" }) { GlyphIcon(Glyph.Menu, p.ink2, size = 21.dp) }
        }
        val shape = RoundedCornerShape(24.dp)
        DropdownMenu(open, { open = false }, modifier = Modifier.mailGlass(shape).padding(horizontal = 6.dp),
            shape = shape, containerColor = Color.Transparent, shadowElevation = 0.dp) {
            val actions = listOfNotNull(if (row.day == diaryDay(now)) "编辑" else null,
                "分享", if (shared && shareToChat != null) "分享至叙说" else null, "删除")
            actions.forEach { label ->
                val ink = if (label == "删除") p.signal else p.ink
                Row(Modifier.width(120.dp).height(48.dp).clip(RoundedCornerShape(19.dp))
                    .clickable(remember { MutableInteractionSource() }, GlassPress(still, ink), enabled = !busy, role = Role.Button) {
                        open = false
                        when (label) {
                            "编辑" -> edit()
                            "删除" -> confirm = true
                            "分享至叙说" -> shareToChat?.invoke()
                            else -> {
                                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(android.content.Intent.EXTRA_TEXT, row.content?.body)
                                }
                                context.startActivity(android.content.Intent.createChooser(intent, "分享这篇日记的文字"))
                            }
                        }
                    }, horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(when (label) {
                        "编辑" -> HugeIcons.Edit01
                        "分享", "分享至叙说" -> HugeIcons.Share03
                        else -> HugeIcons.Delete01
                    }, null, Modifier.size(18.dp), tint = ink)
                    Text(label, color = ink)
                }
            }
        }
    }
}

@Composable
internal fun LifeBack(click: () -> Unit) {
    RoundBack(onBack = click, alwaysGlass = true)
}

@Composable
private fun DaybookPreferences(dense: Boolean, tilt: Boolean, density: (Boolean) -> Unit,
    motion: (Boolean) -> Unit, openBin: () -> Unit, close: () -> Unit) {
    var transfer by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    if (transfer) VaultMovePanel(diaryOnly = true) { transfer = false }
    if (info) SoftwareAlertDialog(onDismissRequest = { info = false }, title = { Text("日记与分享") },
        text = { Text("写日记时轻点锁切换私密或共享。收到申请后，可以婉拒、开放一小时或一直开放。打开自己的私密页可以随时收回分享。") },
        confirmButton = { TextButton({ info = false }) { Text("知道了") } })
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(title = { Text("日记设置") },
                navigationIcon = { RoundBack(onBack = close) },
                actions = { LifePress({ info = true }) {
                    val ink = LocalContentColor.current
                    Canvas(Modifier.size(21.dp).semantics { contentDescription = "日记与分享说明" }) {
                        drawCircle(ink, size.width * .44f, style = Stroke(1.6.dp.toPx()))
                        drawCircle(ink, 1.15.dp.toPx(), center.copy(y = size.height * .32f))
                        drawLine(ink, center.copy(y = size.height * .49f), center.copy(y = size.height * .70f),
                            1.8.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                } }, scrollBehavior = scroll, colors = CustomColors.topBarColors)
        },
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection).padding(bottom = LocalSoftwareDockInset.current),
        containerColor = CustomColors.topBarColors.containerColor
    ) { inset ->
        LazyColumn(Modifier.fillMaxSize().padding(inset), contentPadding = PaddingValues(16.dp, 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                CardGroup {
                    item(headlineContent = { Text("紧凑排版") },
                        trailingContent = { SetGlassSwitch(dense, density) })
                    item(headlineContent = { Text("倾斜手机看星空") },
                        trailingContent = { SetGlassSwitch(tilt, motion) })
                }
            }
            item {
                CardGroup {
                    item(onClick = openBin, headlineContent = { Text("回收站") },
                        supportingContent = { Text("恢复你删除的共享日记") },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) })
                    item(onClick = { transfer = true }, headlineContent = { Text("数据管理") },
                        supportingContent = { Text("加密备份、导入与恢复") },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) })
                }
            }
        }
    }
}

@Composable
private fun DiaryLeaf(
    book: DiaryStore, row: DiaryPageView, now: Long, dense: Boolean, still: Boolean, busy: Boolean,
    scroll: ScrollState, word: String, match: Int,
    immersiveTop: androidx.compose.ui.unit.Dp = 0.dp,
    immersiveBottom: androidx.compose.ui.unit.Dp = 0.dp,
    change: (DiaryAction) -> Unit
) {
    val p = Infoset.palette
    val mine = row.owner == DiaryOwner.YIN
    val ink = if (mine) p.accent else p.gold
    val paper = RoundedCornerShape(5.dp, 19.dp, 5.dp, 19.dp)
    val reveal = remember { androidx.compose.animation.core.Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { if (!still) reveal.animateTo(1f, tween(360)) }
    val immersive = immersiveTop > 0.dp
    Column(Modifier.fillMaxSize().then(if (immersive)
        Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)) else Modifier)
        .padding(horizontal = 14.dp, vertical = if (immersive) 0.dp else 8.dp).graphicsLayer {
        val t = 1f - reveal.value
        rotationX = -14f * t
        scaleX = 1f - .25f * t
        scaleY = 1f - .48f * t
        alpha = 1f - .68f * t
        cameraDistance = 24f * density
    }.hairlineGlass(paper, p, tint = .82f, elevation = 7.dp).clip(paper)
        .background(p.paper.copy(.93f)).paperGrain(.036f, p.night)
        .then(if (immersive) Modifier.readerEdges(immersiveTop + 12.dp, immersiveBottom + 20.dp)
            else Modifier)
        .testTag("diary.reader.body")
        .verticalScroll(scroll).padding(start = 18.dp, end = 18.dp,
            top = 18.dp + immersiveTop, bottom = 22.dp + immersiveBottom)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            DiaryMoon(row.content != null, ink, still)
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text((if (mine) "隐" else "Aire") + "   ·   " + row.day + "   " + row.created.clockLabel(), style = Infoset.type.label)
                if (row.visibility == DiaryVisibility.PRIVATE) Text(row.sharingLabel(now, mine), style = Infoset.type.label, color = ink)
            }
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
                if (word.isNotBlank() && match in content.body.indices) {
                    layout?.getBoundingBox(match)?.top?.toInt()?.let { scroll.scrollTo(it) }
                }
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
