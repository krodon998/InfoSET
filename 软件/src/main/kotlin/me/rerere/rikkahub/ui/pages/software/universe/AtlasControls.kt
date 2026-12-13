package me.rerere.rikkahub.ui.pages.software.universe

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.components.ui.setPressFeedback
import me.rerere.rikkahub.ui.pages.software.MemoryDisplayMode
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenonGlyph
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetEnv
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.focusRing
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.thickSheet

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
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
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
    Column(Modifier.fillMaxWidth()) {
        // The host owns the outer 12 + 48 dp on each side. Reserve those slots even at the axis root.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 294.dp || Infoset.env.fontScale > 1.5f
            val centered = maxWidth >= 352.dp && Infoset.env.fontScale <= 1.15f
            Box(Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                chrome()
                if (sky) {
                    Box(
                        Modifier.align(Alignment.CenterEnd).padding(end = 60.dp)
                            .focusRequester(searchButton)
                            .testTag("memory.universe.search")
                            .atlasAction("搜索记忆之宇", onSearch),
                        contentAlignment = Alignment.Center,
                    ) {
                        GlyphIcon(Glyph.Search, p.ink, size = 20.dp)
                    }
                }
            }
            Box(
                Modifier.fillMaxWidth()
                    .padding(
                        start = if (stacked) {
                            12.dp
                        } else if (centered && sky) {
                            108.dp
                        } else {
                            62.dp
                        },
                        end = if (stacked) {
                            12.dp
                        } else if (sky) {
                            108.dp
                        } else {
                            62.dp
                        },
                        top = if (stacked) 56.dp else 4.dp,
                        bottom = 4.dp,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                AtlasModeTabs(mode, changeMode)
            }
        }
    }
}

@Composable
private fun AtlasModeTabs(mode: MemoryDisplayMode, changeMode: (MemoryDisplayMode) -> Unit) {
    val p = Infoset.palette
    val t = Infoset.type
    val sky = mode == MemoryDisplayMode.SKY
    val position by animateFloatAsState(
        if (sky) 1f else 0f,
        animationSpec = if (Infoset.env.atlasMotion) tween(InfosetMotion.MICRO, easing = InfosetMotion.Std) else snap(),
        label = "Atlas mode rule",
    )
    Row(
        Modifier.selectableGroup().drawBehind {
            val x = size.width * (.25f + position * .5f)
            val y = size.height - 6.dp.toPx()
            val half = 13.dp.toPx()
            drawLine(p.line, Offset(0f, y), Offset(size.width, y), .75.dp.toPx())
            drawLine(p.accent, Offset(x - half, y), Offset(x + half, y), 1.25.dp.toPx())
            drawCircle(p.accent, 2.dp.toPx(), Offset(x, y))
        },
    ) {
        for (tab in listOf(MemoryDisplayMode.ARCHIVE, MemoryDisplayMode.SKY)) {
            val selected = tab == mode
            val source = remember { MutableInteractionSource() }
            val focused by source.collectIsFocusedAsState()
            Box(
                Modifier.sizeIn(minWidth = 54.dp, minHeight = 48.dp)
                    .testTag(if (tab == MemoryDisplayMode.SKY) "memory.mode.sky" else "memory.mode.archive")
                    .focusRing(focused)
                    .setPressFeedback(source)
                    .selectable(selected, source, indication = null, role = Role.Tab) {
                        if (!selected) changeMode(tab)
                    }
                    .padding(horizontal = 7.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                IText(
                    if (tab == MemoryDisplayMode.SKY) "星图" else "档案",
                    t.action,
                    color = if (selected) p.accent else p.ink2,
                )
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
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        if (!expanded) chrome()
        Row(
            Modifier.fillMaxWidth().padding(
                start = if (axisRoot || expanded) 16.dp else 62.dp,
                end = if (review || expanded || onSky == null) 12.dp else 60.dp,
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
                        if (available >= 158.dp * scale && !review) {
                            IText("$count 条", t.label, color = p.ink2, maxLines = 1)
                        }
                    }
                }
                if (onSky != null && !review) {
                    Box(
                        Modifier.testTag("memory.mode.sky").atlasAction("星图", onSky),
                        contentAlignment = Alignment.Center
                    ) {
                        GlyphIcon(Glyph.Spiral, p.accent, size = 21.dp)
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
            LazyColumn(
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
        buildString {
            append("${scene.galaxyIds.size} 个星系  ·  漂流 $drifting")
            if (hidden > 0) append("  ·  $hidden 个名称已收起")
        }
    } else {
        val count = scene.galaxyMemberCounts.firstOrNull() ?: 0
        if (count == 0) "这个星系还没有记忆" else "$count 颗记忆"
    }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            IText(footer, t.mono, Modifier.weight(1f).testTag("memory.universe.footer"), color = p.ink2)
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
