package me.rerere.rikkahub.ui.pages.software.universe

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.components.ai.GlassSurface
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.components.ui.setPressFeedback
import me.rerere.rikkahub.ui.pages.software.MemoryDisplayMode
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenonGlyph
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetEnv
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.focusRing
import me.rerere.rikkahub.ui.pages.software.visual.glassSelection
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.thickSheet
import kotlin.math.roundToInt

internal val InfosetEnv.atlasMotion: Boolean
    get() = active && !reducedMotion && !lowGpu && !thermalSevere

@Composable
internal fun Modifier.atlasAction(
    label: String,
    onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    return sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .focusRing(focused)
        .setPressFeedback(source)
        .clickable(source, indication = null, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }
}

@Composable
internal fun UniverseToolbar(
    mode: MemoryDisplayMode,
    changeMode: (MemoryDisplayMode) -> Unit,
    focused: Boolean,
    name: String?,
    onOverview: () -> Unit,
    onInfo: () -> Unit,
    onSearch: () -> Unit,
    searchButton: FocusRequester,
    locating: Boolean = false,
    chrome: @Composable BoxScope.() -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val sky = mode == MemoryDisplayMode.SKY
    if (sky && (focused || locating)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundBack(onOverview, if (locating) "返回记忆详情" else "返回全部星系")
            val label = name ?: "记忆之宇"
            Box(
                Modifier.weight(1f).testTag("memory.galaxy.focused.name")
                    .then(if (name == null) Modifier else Modifier.atlasAction(label, onInfo))
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                IText(label, t.title, color = p.ink, maxLines = 2)
            }
            Box(
                Modifier.focusRequester(searchButton)
                    .testTag("memory.universe.search")
                    .atlasAction("搜索记忆之宇", onSearch),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(Glyph.Search, p.ink, size = 20.dp)
            }
            if (!locating) {
                Box(
                    Modifier.testTag(
                        "memory.mode.archive"
                    ).atlasAction("本星系档案") { changeMode(MemoryDisplayMode.ARCHIVE) },
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(Glyph.Book, p.ink, size = 20.dp)
                }
            }
            if (name != null) {
                Box(
                    Modifier.testTag("memory.galaxy.focused.info").atlasAction("星系信息", onInfo),
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(Glyph.Core, p.accent, size = 21.dp)
                }
            }
        }
        return
    }
    AtlasOverviewBar(mode, changeMode, onSearch, Modifier.focusRequester(searchButton), chrome)
}

/** One floating switch on both surfaces. Keep host Back / Settings and Search clear of the lens. */
@Composable
private fun AtlasOverviewBar(
    mode: MemoryDisplayMode,
    changeMode: (MemoryDisplayMode) -> Unit,
    onSearch: () -> Unit,
    searchModifier: Modifier,
    chrome: @Composable BoxScope.() -> Unit,
) {
    val p = Infoset.palette
    val sky = mode == MemoryDisplayMode.SKY
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 278.dp
        val centered = maxWidth >= 340.dp
        val compact = Infoset.env.fontScale > 1.36f || maxWidth < 294.dp
        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            chrome()
            Box(
                searchModifier.align(Alignment.CenterEnd).padding(end = 60.dp)
                    .testTag(if (sky) "memory.universe.search" else "memory.archive.search.open")
                    .atlasAction(if (sky) "搜索记忆之宇" else "搜索记忆", onSearch),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(Glyph.Search, p.ink, size = 20.dp)
            }
        }
        Box(
            Modifier.fillMaxWidth().padding(
                start = when {
                    stacked -> 12.dp
                    centered -> 108.dp
                    else -> 62.dp
                },
                end = if (stacked) 12.dp else 108.dp,
                top = if (stacked) 56.dp else 4.dp,
                bottom = 4.dp,
            ),
            contentAlignment = Alignment.Center,
        ) {
            AtlasModeTabs(mode, compact, changeMode)
        }
    }
}

internal val LocalAtlasBackdrop = staticCompositionLocalOf<HazeState?> { null }

@Composable
private fun AtlasModeTabs(
    mode: MemoryDisplayMode,
    compact: Boolean,
    changeMode: (MemoryDisplayMode) -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val sky = mode == MemoryDisplayMode.SKY
    val transfer = LocalAtlasTransfer.current
    val preview = remember { mutableFloatStateOf(Float.NaN) }
    val position by animateFloatAsState(
        if (sky) 1f else 0f,
        animationSpec = if (Infoset.env.atlasMotion) tween(InfosetMotion.MICRO, easing = InfosetMotion.Std) else snap(),
        label = "Atlas mode lens",
    )
    val shape = RoundedCornerShape(50)
    val backdrop = LocalAtlasBackdrop.current
    val tabWidth = if (compact) 50.dp else 58.dp
    Box(
        Modifier.testTag("memory.mode.dock").selectableGroup()
            .hairlineGlass(
                shape,
                p,
                tint = if (backdrop != null) {
                    .06f
                } else if (p.night) {
                    .27f
                } else {
                    .64f
                },
                elevation = 4.dp
            )
    ) {
        if (backdrop != null) {
            Box(Modifier.matchParentSize().clip(shape).chatSurfaceGlass(backdrop, p.sheet, shape, GlassSurface.Rail))
            Box(Modifier.matchParentSize().padding(horizontal = 3.dp)) {
                Box(
                    Modifier.offset {
                        val held = preview.floatValue
                        val at = if (held.isFinite()) held else transfer?.let { 1f - it.progress.value } ?: position
                        IntOffset((tabWidth.toPx() * at).roundToInt(), 0)
                    }.fillMaxHeight().width(
                        tabWidth
                    ).padding(vertical = if (preview.floatValue.isFinite()) 2.dp else 4.dp)
                        .clip(shape).chatSurfaceGlass(
                            backdrop,
                            p.sheet,
                            shape,
                            GlassSurface.Lens,
                            lensPressed = preview.floatValue.isFinite() && Infoset.env.atlasMotion,
                        )
                )
            }
        }
        Row(
            Modifier.padding(horizontal = 3.dp)
                .glassSelection(preview, 2) {
                    val next = if (it == 0) MemoryDisplayMode.ARCHIVE else MemoryDisplayMode.SKY
                    if (mode != next) changeMode(next)
                }
                .drawBehind {
                    val held = preview.floatValue
                    val logical = if (held.isFinite()) held else transfer?.let { 1f - it.progress.value } ?: position
                    val fraction = if (layoutDirection == LayoutDirection.Rtl) 1f - logical else logical
                    val inset = if (held.isFinite()) 2.dp.toPx() else 4.dp.toPx()
                    val w = size.width / 2f
                    val origin = Offset(w * fraction, inset)
                    val lens = Size(w, (size.height - 2f * inset).coerceAtLeast(0f))
                    val radius = CornerRadius(lens.height / 2f)
                    drawRoundRect(
                        Brush.verticalGradient(
                            listOf(
                                p.accent.copy(alpha = if (p.night) .30f else .19f),
                                p.accent.copy(alpha = if (p.night) .14f else .08f),
                            )
                        ),
                        origin,
                        lens,
                        radius,
                    )
                    drawRoundRect(
                        Brush.linearGradient(listOf(Color.White.copy(alpha = .50f), p.line, p.lineFaint)),
                        origin,
                        lens,
                        radius,
                        style = Stroke(.75.dp.toPx()),
                    )
                },
        ) {
            for (tab in listOf(MemoryDisplayMode.ARCHIVE, MemoryDisplayMode.SKY)) {
                val active = tab == mode
                val stars = tab == MemoryDisplayMode.SKY
                val label = if (stars) "星图" else "档案"
                val source = remember { MutableInteractionSource() }
                val focused by source.collectIsFocusedAsState()
                val action = if (active) {
                    // Consume taps over the active lens without exposing a redundant switch action.
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture { awaitFirstDown().consume() }
                    }.semantics(mergeDescendants = true) {
                        selected = true
                        role = Role.Tab
                    }
                } else {
                    Modifier.focusRing(focused, shape)
                        .selectable(false, source, indication = null, role = Role.Tab) { changeMode(tab) }
                }
                Box(
                    Modifier.width(tabWidth).heightIn(min = 48.dp)
                        .testTag(if (stars) "memory.mode.sky" else "memory.mode.archive")
                        .then(action),
                    contentAlignment = Alignment.Center,
                ) {
                    val ink = if (active) p.ink else p.ink2
                    if (compact) {
                        Box(Modifier.semantics { contentDescription = label }) {
                            GlyphIcon(if (stars) Glyph.Spiral else Glyph.Book, ink, size = 19.dp)
                        }
                    } else {
                        IText(label, t.action, color = ink, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The search affordance belongs to the fixed toolbar, never a lazy row. */
@Composable
internal fun ArchiveToolbar(
    query: String,
    change: (String) -> Unit,
    count: Int,
    axisRoot: Boolean = true,
    review: Boolean = false,
    onSky: (() -> Unit)? = null,
    chrome: @Composable BoxScope.() -> Unit = {},
) {
    val p = Infoset.palette
    val t = Infoset.type
    var editing by rememberSaveable { mutableStateOf(false) }
    val expanded = editing || query.isNotEmpty()
    fun close() {
        editing = false
        change("")
    }
    BackHandler(enabled = expanded) { close() }
    if (!expanded && onSky != null && !review) {
        AtlasOverviewBar(
            MemoryDisplayMode.ARCHIVE,
            changeMode = { onSky() },
            onSearch = { editing = true },
            searchModifier = Modifier,
            chrome = chrome,
        )
        return
    }
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        if (!expanded) chrome()
        Row(
            Modifier.fillMaxWidth().padding(
                start = if (axisRoot || expanded) 16.dp else 62.dp,
                end = 12.dp,
            ).heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (expanded) {
                val focus = remember { FocusRequester() }
                AtlasSearchField(
                    query,
                    change,
                    "搜索记忆",
                    Modifier.weight(1f).focusRequester(focus).testTag("memory.archive.search")
                )
                LaunchedEffect(Unit) { if (editing && query.isEmpty()) focus.requestFocus() }
                Box(
                    Modifier.testTag("memory.archive.search.close").atlasAction("关闭搜索", ::close),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(Glyph.Back, p.ink, size = 19.dp)
                }
            } else {
                BoxWithConstraints(Modifier.weight(1f).testTag("memory.mode.archive")) {
                    val scale = Infoset.env.fontScale
                    val available = maxWidth
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        IText(if (review) "整理档案" else "记忆档案", t.section.copy(
                            fontSize = if (available >= 103.dp * scale) 23.sp else 17.sp,
                        ), color = p.ink, maxLines = 2)
                        if (available >= 205.dp * scale) {
                            IText(
                                if (review) "Review" else "Archive",
                                t.script.copy(fontSize = 20.sp, lineHeight = 25.sp),
                                color = p.accent,
                                maxLines = 1
                            )
                        }
                        if (available >= 266.dp * scale && !review) {
                            IText("$count 条", t.label, color = p.ink2, maxLines = 1)
                        }
                    }
                }
                Box(
                    Modifier.testTag("memory.archive.search.open").atlasAction("搜索记忆") { editing = true },
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(Glyph.Search, p.ink, size = 20.dp)
                }
            }
        }
    }
}

@Composable
internal fun AtlasSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    glass: Boolean = false,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(15.dp)
    val surface = if (glass) {
        Modifier.background(p.base.copy(alpha = .5f), shape).hairlineGlass(shape, p, tint = .16f, elevation = 3.dp)
    } else {
        Modifier.drawBehind {
            val y = size.height - 1.dp.toPx()
            drawLine(if (focused) p.accent else p.line2, Offset(0f, y), Offset(size.width, y), .75.dp.toPx())
        }
    }
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = t.title.copy(color = p.ink),
        cursorBrush = SolidColor(p.accent),
        interactionSource = source,
        modifier = modifier.fillMaxWidth().then(surface)
            .heightIn(min = 48.dp).semantics { contentDescription = hint },
        decorationBox = { field ->
            Row(
                Modifier.padding(horizontal = if (glass) 12.dp else 1.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlyphIcon(Glyph.Search, if (focused) p.accent else p.ink2, size = 17.dp)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) IText(hint, t.action, color = p.ink2, maxLines = 1)
                    field()
                }
            }
        },
    )
}

@Composable
internal fun UniverseSearchOverlay(
    query: String,
    results: List<UniverseSearchResult>,
    onClose: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSelect: (UniverseSearchResult) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val input = remember { FocusRequester() }
    val animate = Infoset.env.atlasMotion
    val reveal = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) { input.requestFocus() }
    LaunchedEffect(animate) {
        if (animate) reveal.animateTo(1f, tween(InfosetMotion.SHORT, easing = InfosetMotion.Out)) else reveal.snapTo(1f)
    }
    Column(
        modifier.fillMaxWidth().imePadding().padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("memory.universe.search.panel")
            .graphicsLayer {
                alpha = reveal.value
                translationY = -8.dp.toPx() * (1f - reveal.value)
            },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AtlasSearchField(
                query,
                onQueryChange,
                "搜索记忆之宇",
                Modifier.weight(1f).focusRequester(input).testTag("memory.universe.search.input"),
                glass = true,
            )
            QuietAction("关闭", onClose, Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp))
        }
        if (query.isNotBlank()) {
            FadingColumn(
                Modifier.fillMaxWidth().heightIn(max = 360.dp)
                    .thickSheet(RoundedCornerShape(15.dp), p, elevation = 5.dp),
            ) {
                if (results.isEmpty()) {
                    item { IText("没有匹配的星系或记忆", t.label, Modifier.padding(16.dp), color = p.ink2) }
                }
                items(results, key = { it.kind.name + ":" + it.id }) { result ->
                    val galaxy = result.kind == UniverseSearchKind.GALAXY
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .atlasAction(if (galaxy) "定位星系" else "定位记忆") { onSelect(result) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        CatalogueMark(p.accent, chapter = galaxy, modifier = Modifier.padding(top = 1.dp))
                        Column(Modifier.weight(1f)) {
                            IText(result.title, t.title, color = p.ink, maxLines = 2)
                            result.subtitle?.takeIf(String::isNotBlank)?.let {
                                IText(it, t.bodySmall, color = p.ink2, maxLines = 3)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ObservationReadout(
    scene: Scene,
    hidden: Int,
    drifting: Int,
    review: Int,
    recent: Int,
    jankMessage: String?,
    onReview: () -> Unit,
    onRecent: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val footer = if (scene.mode == UniverseSceneMode.OVERVIEW) {
        "${scene.galaxyIds.size} 个星系  ·  漂流 $drifting"
    } else {
        val count = scene.galaxyMemberCounts.firstOrNull() ?: 0
        if (count == 0) "这个星系还没有记忆" else "$count 颗记忆"
    }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            IText(
                footer,
                t.mono,
                Modifier.weight(1f).testTag("memory.universe.footer").semantics {
                    if (hidden > 0 && scene.mode == UniverseSceneMode.OVERVIEW) {
                        contentDescription = "$footer。可用搜索查找星系"
                    }
                },
                color = p.ink2,
            )
            if (review > 0) {
                Row(
                    Modifier.testTag("memory.universe.review.count").atlasAction("待整理星系 $review 个", onReview),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    GlyphIcon(Glyph.Book, p.accent, size = 18.dp)
                    IText(review.toString(), t.mono, color = p.accent)
                }
            }
            if (recent > 0) {
                Row(
                    Modifier.testTag("memory.phenomena.recent").atlasAction("最近天象 $recent 条", onRecent),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    PhenomenonGlyph(UniverseEventKind.COMET)
                    IText(recent.toString(), t.mono, color = p.ink)
                }
            }
        }
        if (jankMessage != null) IText(jankMessage, t.label, Modifier.fillMaxWidth(), color = p.ink2)
    }
}
