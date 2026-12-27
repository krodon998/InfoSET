package me.rerere.rikkahub.ui.pages.reading

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.*
import kotlinx.coroutines.*
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Share03
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion

private enum class ReaderPanel {
    Idle,
    Tools,
    Contents,
    Search,
    Settings,
    Comment,
    Styled,
}

// Record only while the controls are visible. Each rail samples the part directly behind
// it, so moving the page also moves the light beneath the frosted rim.
@Composable
private fun Modifier.readingGlass(
    ink: LeafInk,
    page: GraphicsLayer?,
    origin: Offset,
    radius: Dp,
): Modifier {
    val shape = RoundedCornerShape(radius)
    val dark = ink.paper.luminance() < .36f
    val px = with(LocalDensity.current) { 10.dp.toPx() }
    val frost = remember(px) { BlurEffect(px, px, TileMode.Clamp) }
    val sample = page != null && frost.isSupported()
    val rim =
        Brush.linearGradient(
            listOf(
                Color.White.copy(if (dark) .27f else .96f),
                ink.accent.copy(.14f),
                Color.White.copy(if (dark) .12f else .76f),
                ink.accent.copy(.28f),
            )
        )
    val pigment = if (sample) .755f else .94f
    val tint =
        Brush.verticalGradient(
            listOf(
                lerp(ink.panel, Color.White, if (dark) .035f else .31f).copy(pigment),
                ink.panel.copy(pigment + .03f),
            )
        )
    val glass = clip(shape).border(.75.dp, rim, shape)
    if (!sample) return glass.background(tint)
    var at by remember { mutableStateOf(Offset.Zero) }
    val blur = rememberGraphicsLayer()
    return glass
        .onGloballyPositioned { at = it.positionInRoot() }
        .drawWithContent {
            if (size.minDimension > 0f) {
                blur.renderEffect = frost
                blur.record {
                    drawRect(ink.paper)
                    translate(origin.x - at.x, origin.y - at.y) { drawLayer(page) }
                }
                drawLayer(blur)
                drawRect(tint)
            }
            drawContent()
        }
}

private suspend fun measureLeaves(
    sections: List<ReadingSection>,
    width: Int,
    height: Int,
    title: Int,
    measure: TextMeasurer,
    bodyStyle: TextStyle,
    prefs: ReadingPreferenceEntity,
    fixed: Boolean,
): List<ReaderLeaf> {
    val result = ArrayList<ReaderLeaf>()
    sections.forEachIndexed { index, section ->
        val source = section.text
        if (fixed || source.isEmpty()) {
            result.add(ReaderLeaf(index, 0, source.length))
            return@forEachIndexed
        }
        var cursor = 0
        while (cursor < source.length) {
            if (result.size % 3 == 0) yield()
            var stop = min(cursor + 3400, source.length)
            if (stop < source.length && source[stop].isLowSurrogate()) stop--
            val lines =
                measure.measure(
                    leafText(
                        source.substring(cursor, stop),
                        20f * prefs.fontScale,
                        prefs.lineSpacing,
                        prefs.paragraphSpacing,
                    ),
                    style = bodyStyle,
                    constraints = Constraints(maxWidth = width),
                    skipCache = true,
                )
            val available = height - if (cursor == 0 && !section.title.isNullOrBlank()) title else 0
            var last = 0
            while (last < lines.lineCount - 1 && lines.getLineBottom(last + 1) <= available) last++
            var end = cursor + lines.getLineEnd(last)
            if (end <= cursor) end = cursor + Character.charCount(source.codePointAt(cursor))
            result.add(ReaderLeaf(index, cursor, end))
            cursor = end
        }
    }
    return result
}

@Composable
internal fun ReaderPaper(
    doc: ReadingDocument,
    repository: ReadingRepository,
    style: ReaderStyle,
    partner: String,
    initialSectionId: String?,
    initialOffset: Int?,
    openSettings: () -> Unit,
    back: () -> Unit,
    markOf: (String) -> ReaderMark,
    rememberMark: (String, ReaderMark) -> Unit,
    copy: (String) -> Unit,
    share: (String) -> Unit,
    landing: ChapterLanding = ChapterLanding.Entry,
    openChapter: (String, ChapterLanding) -> Unit = { _, _ -> },
    shareBook: (() -> Unit)? = null,
) {
    val c = style.ink
    val p = style.prefs
    val id = doc.item.readingItemId
    val chapters by remember(repository, doc.item.seriesId) {
        repository.observeBookChapters(doc.item.seriesId)
    }.collectAsState(emptyList())
    val beforeChapter = remember(chapters, id) { chapters.neighborOf(id, -1) }
    val afterChapter = remember(chapters, id) { chapters.neighborOf(id, 1) }
    val serial = !doc.item.seriesId.isNullOrBlank()
    val version = doc.documentVersion
    if (doc.sections.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("这本书还没有正文", color = c.ink)
        }
        return
    }
    val allNotes by
        remember(id, version) { repository.observeAnnotations(id, version) }
            .collectAsState(initial = emptyList())
    val notes =
        remember(allNotes, partner, doc.sections) {
            val visible = allNotes.filter { it.actorId == INFOSET_USER_ACTOR_ID || it.actorId == partner }
            if (visible.isEmpty() || doc.item.sourceKind != "markdown") visible else {
                val sections = doc.sections.associateBy { it.id }
                visible.map { note ->
                    sections[note.sectionId]?.let { note.onOriginalText(it.text) } ?: note
                }
            }
        }
    val marks by
        remember(id, version, partner) { repository.observeMarks(id, version, partner) }
            .collectAsState(initial = emptyList())
    var section by rememberSaveable(id, version) { mutableIntStateOf(-1) }
    var rawOffset by rememberSaveable(id, version) { mutableIntStateOf(0) }
    LaunchedEffect(id, version) {
        if (section >= 0) return@LaunchedEffect
        if (landing != ChapterLanding.Entry) {
            val atEnd = landing == ChapterLanding.End
            section = if (atEnd) doc.sections.lastIndex else 0
            rawOffset = if (atEnd) doc.sections.last().text.length else 0
            return@LaunchedEffect
        }
        val saved = repository.progress(INFOSET_USER_ACTOR_ID, id, version)
        val target = doc.sections.indexOfFirst { it.id == initialSectionId }
        section =
            if (target >= 0) target
            else doc.sections.indexOfFirst { it.id == saved?.sectionId }.coerceAtLeast(0)
        rawOffset =
            (if (target >= 0) initialOffset ?: 0 else saved?.anchorOffset ?: 0).coerceIn(
                0,
                doc.sections[section].text.length,
            )
    }
    if (section < 0) return
    var editingBook by remember(id) { mutableStateOf(false) }
    if (editingBook) BookEditor(doc.item, repository) { editingBook = false }
    var panel by remember(id, version, partner) { mutableStateOf(ReaderPanel.Idle) }
    var selection by remember(id, version, partner) { mutableStateOf<ReaderChoice?>(null) }
    var preview by remember(id, version, partner) { mutableStateOf<ReaderMark?>(null) }
    var thread by remember(id, version, partner) { mutableStateOf<ReadingAnnotationEntity?>(null) }
    val localMarkEdits = remember(id, version, partner) { mutableStateMapOf<String, ReaderMark>() }
    fun currentMark(annotationId: String): ReaderMark = localMarkEdits[annotationId] ?: markOf(annotationId)
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val fixed = doc.item.sourceKind.equals("pdf", true)
    var textLayer by rememberSaveable(id, version) { mutableStateOf(false) }
    val paperPdf = fixed && !textLayer
    val scroll = p.pageMode == "SCROLL"
    val env = Infoset.env
    val quiet =
        env.reducedMotion ||
            env.lowGpu ||
            env.thermalSevere ||
            !env.active ||
            style.turn.value == "无动画"
    fun clear() {
        selection = null
        thread = null
        preview = null
        error = null
        panel = ReaderPanel.Idle
    }
    fun cancel() {
        if (
            panel == ReaderPanel.Settings ||
                panel == ReaderPanel.Contents ||
                panel == ReaderPanel.Search ||
                panel == ReaderPanel.Styled
        )
            panel = ReaderPanel.Tools
        else clear()
    }
    BackHandler(enabled = panel != ReaderPanel.Idle || selection != null) { cancel() }
    fun selectedText(): String? = thread?.quote
        ?: selection?.range?.let { r -> doc.sections[r.section].text.substring(r.start, r.end) }
    fun editExistingMark(mark: ReaderMark) {
        val target = thread ?: return
        val live = notes.find { it.annotationId == target.annotationId } ?: return
        if (live.actorId != INFOSET_USER_ACTOR_ID || live.documentVersion != version || live.readingItemId != id) return
        // This is display-only state, keyed by the original annotation; never create a duplicate.
        rememberMark(live.annotationId, mark)
        localMarkEdits[live.annotationId] = mark
        preview = mark
    }
    fun save(note: String?, mark: ReaderMark?) {
        if (saving) return
        if (thread != null && mark != null) {
            editExistingMark(mark)
            return
        }
        val r = selection?.range
        val target = thread
        val quote = selectedText()
        saving = true
        scope.launch {
            try {
                if (target != null && note != null)
                    repository.reply(INFOSET_USER_ACTOR_ID, target.annotationId, note)
                else if (r != null && quote != null && quote.isNotBlank()) {
                    val saved =
                        repository.addAnnotation(
                            INFOSET_USER_ACTOR_ID,
                            id,
                            version,
                            doc.sections[r.section].id,
                            r.start,
                            r.end,
                            quote,
                            note,
                        )
                    if (mark != null) {
                        rememberMark(saved.annotationId, mark)
                        localMarkEdits[saved.annotationId] = mark
                    }
                }
                clear()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                error = "批注未保存，请重试"
            } finally {
                saving = false
            }
        }
    }

    val measure = rememberTextMeasurer()
    val bodyStyle =
        TextStyle(
            fontFamily = style.family,
            fontSize = (20f * p.fontScale).sp,
            lineHeight = (20f * p.fontScale * p.lineSpacing).sp,
            color = c.ink,
        )
    val titleHeight = with(LocalDensity.current) { (31 * p.fontScale).sp.toDp() + 19.dp }
    val margin = 26.dp
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().background(c.paper)) {
        val density = LocalDensity.current
        val width =
            with(density) {
                (min(maxWidth.value, 810f).dp - margin * 2).roundToPx().coerceAtLeast(1)
            }
        val footer = if (serial) 50.dp else 34.dp
        // Use the safe-drawing top inset, not an extra permanently reserved toolbar row.
        val topInset = 20.dp
        val height = with(density) { (maxHeight - topInset - 6.dp - footer).roundToPx().coerceAtLeast(1) }
        val heading = with(density) { titleHeight.roundToPx() }
        val pages by
            produceState<List<ReaderLeaf>?>(
                null,
                doc,
                width,
                height,
                heading,
                bodyStyle.fontFamily,
                bodyStyle.fontSize,
                bodyStyle.lineHeight,
                p.paragraphSpacing,
                density,
                paperPdf,
            ) {
                value =
                    measureLeaves(
                        doc.sections,
                        width,
                        height,
                        heading,
                        measure,
                        bodyStyle,
                        p,
                        paperPdf,
                    )
            }
        val leaves = pages
        if (leaves == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = c.accent)
            }
            return@BoxWithConstraints
        }
        if (leaves.isEmpty()) return@BoxWithConstraints
        var origin by remember { mutableStateOf(Offset.Zero) }
        val layer = rememberGraphicsLayer()
        val capture = (panel != ReaderPanel.Idle || selection != null) &&
            !env.lowGpu && !env.thermalSevere && !env.reducedMotion
        val sample = if (capture) layer else null
        key(leaves, scroll) {
            val start = remember { leaves.locate(section, rawOffset) }
            val pager = rememberPagerState(initialPage = start) { leaves.size }
            val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
            val current =
                if (scroll) {
                    val visible = list.layoutInfo.visibleItemsInfo
                    if (
                        !list.canScrollForward &&
                            list.canScrollBackward &&
                            visible.lastOrNull()?.index == leaves.lastIndex
                    )
                        leaves.lastIndex
                    else list.firstVisibleItemIndex.coerceIn(leaves.indices)
                } else pager.settledPage.coerceIn(leaves.indices)
            val moving = if (scroll) list.isScrollInProgress else pager.isScrollInProgress
            val originY = origin.y
            val leaf = leaves[current]
            val currentSection = doc.sections[leaf.section]
            val fraction =
                leaf.fraction(
                    doc.sections.size,
                    currentSection.text.length,
                    current == leaves.lastIndex,
                )
            fun jump(page: Int, offset: Int? = null) {
                clear()
                val index = page.coerceIn(leaves.indices)
                val target = leaves[index]
                if (offset != null) {
                    section = target.section
                    rawOffset = offset.coerceIn(target.start, target.end)
                }
                scope.launch {
                    if (scroll) {
                        if (quiet || abs(current - index) > 3) list.scrollToItem(index)
                        else list.animateScrollToItem(index)
                    } else {
                        if (quiet || abs(current - index) > 3) pager.scrollToPage(index)
                        else pager.animateScrollToPage(index, animationSpec = InfosetMotion.share())
                    }
                }
            }
            fun visit(sectionId: String, offset: Int = 0) {
                val at = doc.sections.indexOfFirst { it.id == sectionId }
                if (at >= 0) jump(leaves.locate(at, offset), offset)
            }
            fun tap(f: Float) {
                when {
                    selection != null || panel != ReaderPanel.Idle -> clear()
                    f < .23f && current == 0 && beforeChapter != null ->
                        openChapter(beforeChapter.readingItemId, ChapterLanding.End)
                    f > .77f && current == leaves.lastIndex && afterChapter != null ->
                        openChapter(afterChapter.readingItemId, ChapterLanding.Start)
                    f < .23f && current > 0 -> jump(current - 1)
                    f > .77f && current < leaves.lastIndex -> jump(current + 1)
                    else -> panel = ReaderPanel.Tools
                }
            }
            LaunchedEffect(current, moving, rawOffset) {
                if (moving) {
                    if (selection != null && panel==ReaderPanel.Idle) clear()
                    return@LaunchedEffect
                }
                if (
                    section != leaf.section ||
                        rawOffset !in leaf.start until leaf.end.coerceAtLeast(leaf.start + 1)
                ) {
                    section = leaf.section
                    rawOffset = leaf.start
                }
                repository.saveProgress(
                    INFOSET_USER_ACTOR_ID,
                    id,
                    version,
                    currentSection.id,
                    rawOffset,
                    fraction,
                )
            }
            LaunchedEffect(
                current,
                moving,
                p.autoPageEnabled,
                p.autoPageIntervalMs,
                panel,
                selection,
                env.active,
            ) {
                if (
                    env.active &&
                        p.autoPageEnabled &&
                        !moving &&
                        panel == ReaderPanel.Idle &&
                        selection == null &&
                        current < leaves.lastIndex
                ) {
                    delay(p.autoPageIntervalMs)
                    jump(current + 1)
                }
            }
            val latestTap by rememberUpdatedState<(Float) -> Unit>(::tap)
            val sheet: @Composable (Int, Modifier) -> Unit = { index, modifier ->
                val piece = leaves[index]
                val part = doc.sections[piece.section]
                if (paperPdf) {
                    FixedPage(doc, repository, piece.section, modifier, ::tap) { textLayer = true }
                } else {
                    Column(
                        modifier.padding(horizontal = margin).pointerInput(Unit) {
                            detectTapGestures { latestTap(it.x / size.width.coerceAtLeast(1)) }
                        }
                    ) {
                        if (piece.start == 0 && !part.title.isNullOrBlank()) {
                            Text(
                                part.title.orEmpty(),
                                fontSize = (23 * p.fontScale).sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = style.family,
                                color = c.ink,
                                modifier = Modifier.fillMaxWidth().height(titleHeight),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val styled =
                            remember(
                                part.id,
                                piece,
                                p.fontScale,
                                p.lineSpacing,
                                p.paragraphSpacing,
                            ) {
                                leafText(
                                    part.text.substring(piece.start, piece.end),
                                    20f * p.fontScale,
                                    p.lineSpacing,
                                    p.paragraphSpacing,
                                )
                            }
                        AnnotatableLeaf(
                            part,
                            piece,
                            styled,
                            bodyStyle,
                            notes,
                            ::currentMark,
                            selection,
                            preview,
                            c,
                            select = {
                                panel = ReaderPanel.Idle
                                selection = it
                                thread = null
                                preview = null
                            },
                            show = { annotation, choice ->
                                thread = annotation
                                selection = choice
                                preview = if (annotation.actorId == INFOSET_USER_ACTOR_ID) currentMark(annotation.annotationId) else null
                                panel = ReaderPanel.Idle
                            },
                            tap = ::tap,
                            modifier = Modifier.fillMaxWidth(),
                            existingSelection = thread != null,
                        )
                    }
                }
            }
            val viewport =
                Modifier.align(Alignment.Center)
                    .widthIn(max = 810.dp)
                    .fillMaxSize()
                    .onGloballyPositioned { origin = it.positionInRoot() }
                    .then(
                        if (capture)
                            Modifier.drawWithContent {
                                layer.record { this@drawWithContent.drawContent() }
                                drawLayer(layer)
                            }
                        else Modifier
                    )
                    .semantics {
                        customActions =
                            listOf(
                                CustomAccessibilityAction("阅读工具") {
                                    panel = ReaderPanel.Tools
                                    true
                                }
                            )
                    }
            if (scroll) {
                LazyColumn(
                    viewport.padding(top = topInset, bottom = footer)
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            val topEdge = (12.dp.toPx() / size.height.coerceAtLeast(1f)).coerceAtMost(.4f)
                            val bottomEdge = (26.dp.toPx() / size.height.coerceAtLeast(1f)).coerceAtMost(.4f)
                            drawRect(Brush.verticalGradient(
                                0f to if (list.canScrollBackward) Color.Transparent else Color.Black,
                                topEdge to Color.Black, (1f - bottomEdge) to Color.Black,
                                1f to if (list.canScrollForward) Color.Transparent else Color.Black
                            ), blendMode = BlendMode.DstIn)
                        },
                    state = list,
                    userScrollEnabled = selection==null && panel==ReaderPanel.Idle,
                    verticalArrangement = Arrangement.spacedBy((14 * p.paragraphSpacing).dp),
                ) {
                    itemsIndexed(leaves) { i, _ ->
                        sheet(
                            i,
                            if (paperPdf) Modifier.fillParentMaxSize() else Modifier.fillMaxWidth(),
                        )
                    }
                }
            } else {
                HorizontalPager(
                    state = pager,
                    modifier = viewport,
                    userScrollEnabled = selection == null && panel == ReaderPanel.Idle,
                ) { i ->
                    val depth =
                        if (quiet || style.turn.value != "仿真") Modifier
                        else
                            Modifier.graphicsLayer {
                                val turn =
                                    (i - pager.currentPage - pager.currentPageOffsetFraction)
                                        .coerceIn(-1f, 1f)
                                cameraDistance = 20f * density.density
                                transformOrigin = TransformOrigin(if (turn < 0f) 1f else 0f, .5f)
                                rotationY = turn * 32f
                                alpha = 1f - abs(turn) * .45f
                            }
                    sheet(
                        i,
                        Modifier.fillMaxSize().then(depth).padding(top = topInset, bottom = footer),
                    )
                }
            }
            if (p.progressVisible && panel == ReaderPanel.Idle)
                Text(
                    if (style.meter.value == "百分比") "${(fraction*100).roundToInt()}%"
                    else "${current+1} / ${leaves.size}",
                    Modifier.align(Alignment.BottomStart).padding(start = margin, bottom = 10.dp),
                    fontSize = 12.sp,
                    color = c.quiet,
                )
            if (serial && current == leaves.lastIndex && !moving && panel == ReaderPanel.Idle &&
                selection == null && (!scroll || !list.canScrollForward) &&
                chapters.any { it.readingItemId == id }
            ) {
                TextButton(
                    onClick = {
                        if (afterChapter != null) openChapter(afterChapter.readingItemId, ChapterLanding.Start)
                        else panel = ReaderPanel.Contents
                    },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp)
                        .widthIn(max = maxWidth * .68f).height(48.dp).testTag("reading.chapter.continue"),
                ) {
                    Text(
                        if (afterChapter != null) "下一章 · ${afterChapter.title}" else "本书目录",
                        Modifier.weight(1f, fill = false),
                        color = c.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(6.dp))
                    LeafIcon(if (afterChapter != null) LeafGlyph.Forward else LeafGlyph.Chapters, c.accent, 17.dp)
                }
            }
            val shown = panel != ReaderPanel.Idle && panel != ReaderPanel.Comment
            val duration = if (quiet) 0 else InfosetMotion.MICRO
            AnimatedVisibility(
                shown,
                Modifier.align(Alignment.TopCenter).padding(horizontal = 8.dp),
                enter = fadeIn(tween(duration)) + slideInVertically(tween(duration)) { -it / 2 },
                exit = fadeOut(tween(duration)),
            ) {
                Row(
                    Modifier.widthIn(max = 810.dp)
                        .fillMaxWidth()
                        .readingGlass(c, sample, origin, 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LeafAction(
                        LeafGlyph.Back,
                        if (panel == ReaderPanel.Tools) "返回上一页" else "返回阅读工具",
                        c.ink,
                    ) {
                        if (panel == ReaderPanel.Tools) back() else cancel()
                    }
                    Text(
                        doc.item.title,
                        Modifier.weight(1f),
                        fontSize = 13.sp,
                        color = c.quiet,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    LeafAction(LeafGlyph.Close, "收起阅读工具", c.quiet, action = ::clear)
                }
            }
            val toolbarMax = maxHeight * .62f
            AnimatedVisibility(
                panel != ReaderPanel.Idle && panel != ReaderPanel.Settings && panel != ReaderPanel.Comment,
                Modifier.align(Alignment.BottomCenter).imePadding().padding(8.dp),
                enter = slideInVertically(tween(duration)) { it } + fadeIn(tween(duration)),
                exit = slideOutVertically(tween(duration)) { it } + fadeOut(tween(duration)),
            ) {
                Surface(
                    Modifier.widthIn(max = 750.dp)
                        .fillMaxWidth()
                        .heightIn(max = toolbarMax)
                        .readingGlass(c, sample, origin, 24.dp),
                    shape = RoundedCornerShape(24.dp),
                    color = Color.Transparent,
                    contentColor = c.ink,
                ) {
                    when (panel) {
                        ReaderPanel.Settings -> Unit
                        ReaderPanel.Contents,
                        ReaderPanel.Search ->
                            ReaderContents(
                                doc,
                                c,
                                marks,
                                partner,
                                notes,
                                chapters = chapters,
                                openChapter = { if (it == id) clear() else openChapter(it, ChapterLanding.Start) },
                                search = panel == ReaderPanel.Search,
                                visit = ::visit,
                                openNote = {
                                    thread = it
                                    panel = ReaderPanel.Comment
                                },
                                alternate =
                                    when {
                                        fixed -> {
                                            {
                                                textLayer = !textLayer
                                                clear()
                                            }
                                        }
                                        doc.item.sourceKind.equals("markdown", true) -> {
                                            { panel = ReaderPanel.Styled }
                                        }
                                        else -> null
                                    },
                                alternateLabel =
                                    if (fixed) if (textLayer) "原版式" else "文字层" else "排版预览",
                            )
                        ReaderPanel.Styled -> StyledSection(currentSection, bodyStyle)
                        ReaderPanel.Comment -> Unit
                        ReaderPanel.Tools ->
                            Column(Modifier.verticalScroll(rememberScrollState()).padding(7.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    LeafAction(LeafGlyph.Before, "上一章", c.ink, beforeChapter != null || leaf.section > 0) {
                                        if (beforeChapter != null) openChapter(beforeChapter.readingItemId, ChapterLanding.Start) else
                                        visit(doc.sections[leaf.section - 1].id)
                                    }
                                    var value by
                                        remember(current) { mutableFloatStateOf(current.toFloat()) }
                                    ReaderRail(
                                        value,
                                        { value = it },
                                        Modifier.weight(1f),
                                        0f..leaves.lastIndex.coerceAtLeast(1).toFloat(),
                                        c,
                                        enabled = leaves.size > 1,
                                    ) {
                                        jump(value.roundToInt())
                                    }
                                    LeafAction(
                                        LeafGlyph.After,
                                        "下一章",
                                        c.ink,
                                        afterChapter != null || leaf.section < doc.sections.lastIndex,
                                    ) {
                                        if (afterChapter != null) openChapter(afterChapter.readingItemId, ChapterLanding.Start) else visit(doc.sections[leaf.section + 1].id)
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceAround,
                                ) {
                                    LeafAction(LeafGlyph.Chapters, "目录", c.ink) {
                                        panel = ReaderPanel.Contents
                                    }
                                    LeafAction(LeafGlyph.Search, "搜索书中内容", c.ink) {
                                        panel = ReaderPanel.Search
                                    }
                                    val dark = c.paper.luminance() < .36f
                                    LeafAction(
                                        if (dark) LeafGlyph.Sun else LeafGlyph.Moon,
                                        if (dark) "日间阅读" else "夜间阅读",
                                        c.ink,
                                    ) {
                                        style.update {
                                            it.copy(theme = if (dark) "PAPER" else "NIGHT")
                                        }
                                    }
                                    LeafAction(LeafGlyph.Tune, "阅读设置", c.ink) {
                                        panel = ReaderPanel.Settings
                                    }
                                    if (shareBook != null) {
                                        IconButton(onClick = { clear(); shareBook() }) {
                                            Icon(HugeIcons.Share03, "分享书籍到叙说", tint = c.ink)
                                        }
                                    }
                                }
                            }
                        ReaderPanel.Idle -> Unit
                    }
                }
            }
            val chosen = selection
            if (chosen != null && panel == ReaderPanel.Idle) {
                val cap = with(density) { maxHeight.roundToPx() }
                var barHeight by
                    remember(preview != null) {
                        mutableIntStateOf(
                            with(density) { (if (preview == null) 48.dp else 142.dp).roundToPx() }
                        )
                    }
                ChoiceBar(
                    c,
                    preview,
                    { value ->
                        val existing = thread
                        when {
                            existing == null || value == null -> preview = value
                            preview == null -> preview = currentMark(existing.annotationId)
                            else -> editExistingMark(value)
                        }
                    },
                    copy = {
                        selectedText()?.let(copy)
                        clear()
                    },
                    mark = { save(null, it) },
                    note = {
                        preview = null
                        panel = ReaderPanel.Comment
                    },
                    share = {
                        selectedText()?.let(share)
                        clear()
                    },
                    modifier =
                        Modifier.align(Alignment.TopCenter)
                            .fillMaxWidth(.94f)
                            .offset {
                                val top =
                                    (chosen.top - originY).roundToInt() -
                                        barHeight -
                                        5.dp.roundToPx()
                                val under =
                                    (chosen.bottom - originY).roundToInt() + 5.dp.roundToPx()
                                IntOffset(
                                    0,
                                    (if (top < 0) under else top).coerceIn(
                                        0,
                                        (cap - barHeight).coerceAtLeast(0),
                                    ),
                                )
                            }
                            .onGloballyPositioned { barHeight = it.size.height }
                            .readingGlass(c, sample, origin, 19.dp),
                    canStyle = thread?.actorId?.let { it == INFOSET_USER_ACTOR_ID } ?: true,
                )
            }
            error?.let {
                Text(
                    it,
                    Modifier.align(Alignment.TopCenter).background(c.panel).padding(12.dp),
                    color = c.ink,
                )
            }
        }
        // Keep scroll state, active touch and animations outside the pagination key.
        if (panel == ReaderPanel.Settings || panel == ReaderPanel.Comment) {
            Surface(Modifier.align(Alignment.BottomCenter).imePadding().padding(8.dp)
                .widthIn(max = 750.dp).fillMaxWidth().heightIn(max = maxHeight * .62f)
                .readingGlass(c, sample, origin, 24.dp), shape = RoundedCornerShape(24.dp),
                color = Color.Transparent, contentColor = c.ink) {
                if (panel==ReaderPanel.Comment)
                    MarginNote(c,thread,repository,saving,partner) { save(it,null) }
                else ReaderEditor(style, full = openSettings, book = { editingBook = true })
            }
        }
    }
}

@Composable
private fun ReaderContents(
    doc: ReadingDocument,
    c: LeafInk,
    marks: List<ReadingProgressEntity>,
    partner: String,
    notes: List<ReadingAnnotationEntity>,
    chapters: List<ReadingItemEntity>,
    openChapter: (String) -> Unit,
    search: Boolean,
    visit: (String, Int) -> Unit,
    openNote: (ReadingAnnotationEntity) -> Unit,
    alternate: (() -> Unit)?,
    alternateLabel: String,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val annotations =
        remember(notes, query) {
            if (query.isBlank()) notes
            else
                notes.filter {
                    it.quote.contains(query, true) || it.note?.contains(query, true) == true
                }
        }
    val hits =
        remember(doc, query, search) {
            if (query.isBlank() && !search && !doc.item.seriesId.isNullOrBlank() && doc.sections.size == 1) emptyList()
            else if (query.isBlank()) doc.sections
            else
                doc.sections.filter {
                    it.title?.contains(query, true) == true || it.text.contains(query, true)
                }
        }
    LazyColumn(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        item {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LeafIcon(LeafGlyph.Search, c.quiet, 20.dp)
                BasicTextField(
                    query,
                    { query = it },
                    singleLine = true,
                    modifier =
                        Modifier.weight(1f)
                            .focusRequester(focus)
                            .padding(horizontal = 10.dp, vertical = 12.dp)
                            .semantics { contentDescription = "搜索书中内容" },
                    textStyle = TextStyle(color = c.ink, fontSize = 16.sp),
                    cursorBrush = SolidColor(c.accent),
                    decorationBox = { field ->
                        Box {
                            if (query.isEmpty()) Text("在本书中搜索", color = c.quiet, fontSize = 15.sp)
                            field()
                        }
                    },
                )
                if (query.isNotEmpty()) LeafAction(LeafGlyph.Close, "清空搜索", c.quiet) { query = "" }
            }
            if (search) LaunchedEffect(focus) { focus.requestFocus() }
            HorizontalDivider(color = c.ink.copy(.1f))
            if (query.isBlank())
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    marks
                        .filter { it.actorId in listOf(INFOSET_USER_ACTOR_ID, partner) }
                        .forEach { mark ->
                            TextButton(onClick = { visit(mark.sectionId, mark.anchorOffset) }) {
                                val who = if (mark.actorId == INFOSET_USER_ACTOR_ID) "我" else "Aire"
                                Text("$who  ${(mark.progress*100).roundToInt()}%", color = c.accent)
                            }
                        }
                    if (alternate != null)
                        TextButton(onClick = alternate) { Text(alternateLabel, color = c.accent) }
                }
        }
        if (!search && query.isBlank() && chapters.isNotEmpty()) {
            itemsIndexed(chapters, key = { _, chapter -> chapter.readingItemId }) { index, chapter ->
                Text("第 ${index + 1} 章    ${chapter.title}", color = if (chapter.readingItemId == doc.item.readingItemId) c.accent else c.ink,
                    modifier = Modifier.fillMaxWidth().clickable { openChapter(chapter.readingItemId) }.padding(vertical = 14.dp))
            }
            item { HorizontalDivider(color = c.ink.copy(.16f)) }
        }
        if (hits.isEmpty() && annotations.isEmpty() && (search || query.isNotBlank() || chapters.isEmpty()))
            item { Text("没有匹配的段落", color = c.quiet, modifier = Modifier.padding(vertical = 16.dp)) }
        itemsIndexed(hits) { _, s ->
            Text(
                s.title ?: if (doc.item.seriesId.isNullOrBlank()) "第 ${s.index+1} 章" else "本章第 ${s.index+1} 节",
                color = c.ink,
                modifier =
                    Modifier.fillMaxWidth()
                        .clickable {
                            visit(
                                s.id,
                                if (query.isBlank()) 0
                                else s.text.indexOf(query, ignoreCase = true).coerceAtLeast(0),
                            )
                        }
                        .padding(vertical = 13.dp),
            )
            HorizontalDivider(color = c.ink.copy(.08f))
        }
        if (annotations.isNotEmpty())
            item { Text("评论记录", color = c.accent, modifier = Modifier.padding(vertical = 12.dp)) }
        itemsIndexed(annotations) { _, n ->
            Text(
                n.quote,
                color = c.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier.fillMaxWidth().clickable { openNote(n) }.padding(vertical = 12.dp),
            )
        }
    }
}
