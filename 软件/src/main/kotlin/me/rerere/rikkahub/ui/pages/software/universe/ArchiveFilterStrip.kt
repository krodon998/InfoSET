package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveFilter
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.glassSelection
import me.rerere.rikkahub.ui.pages.software.visual.pressSink
import kotlin.math.roundToInt

private val everyday = listOf(ArchiveFilter.ALL, ArchiveFilter.BY_GALAXY, ArchiveFilter.DRIFTING, ArchiveFilter.IMPORTANT)
private val withinGalaxy = listOf(ArchiveFilter.ALL, ArchiveFilter.IMPORTANT, ArchiveFilter.DORMANT, ArchiveFilter.RECENT)
private val additional = listOf(ArchiveFilter.DORMANT, ArchiveFilter.REVIEW_GALAXIES, ArchiveFilter.ARCHIVED_GALAXIES)

@Composable
internal fun ArchiveFilterStrip(selected: ArchiveFilter, scoped: Boolean, select: (ArchiveFilter) -> Unit) {
    val disclosure = rememberSaveable(scoped) { mutableStateOf(!scoped && selected in additional) }
    ArchiveFilterStrip(selected, scoped, disclosure, select)
}

/** The archive owns disclosure outside its virtualized filter item. */
@Composable
internal fun ArchiveFilterStrip(selected: ArchiveFilter, scoped: Boolean,
    disclosure: MutableState<Boolean>, select: (ArchiveFilter) -> Unit) {
    val primary = if (scoped) withinGalaxy else everyday
    val extra = if (scoped) emptyList() else additional
    var expanded by disclosure
    val motion = Infoset.env.atlasMotion
    val p = Infoset.palette
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val turn by animateFloatAsState(
        if (expanded) 90f else -90f,
        if (motion) spring(.78f, 350f) else snap(),
        label = "Filter disclosure"
    )
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        val stacked = maxWidth < 318.dp || Infoset.env.fontScale > 1.25f
        val rows = remember(scoped, stacked, expanded) {
            primary.chunked(if (stacked) 2 else 4) +
                if (expanded) extra.chunked(if (stacked) 2 else 3) else emptyList()
        }
        val toggleRow = if (stacked) 1 else 0
        val bounds = remember(scoped, stacked) { mutableStateMapOf<Int, Rect>() }
        val fingers = remember(rows) { List(rows.size) { mutableFloatStateOf(Float.NaN) } }
        val held = fingers.indexOfFirst { it.floatValue.isFinite() }
        val row = if (held >= 0) held else rows.indexOfFirst { selected in it }
        val index = when {
            held >= 0 -> fingers[held].floatValue
            row >= 0 -> rows[row].indexOf(selected).toFloat()
            else -> 0f
        }
        val area = bounds[row]
        val target = if (row >= 0 && area != null) {
            filterSlot(area, rows[row].size, index, rtl)
        } else {
            null
        }
        // One capsule moves over all measured rows. Layout, semantics and text never move with it.
        val light = if (target != null) {
            animateRectAsState(
                target,
                when {
                    !motion -> snap()
                    held >= 0 -> spring(.9f, 1320f)
                    else -> spring(.80f, 388f)
                },
                label = "Archive filter centre"
            )
        } else {
            null
        }
        val lift = animateFloatAsState(
            if (held >= 0) 1f else 0f,
            if (motion) spring(.8f, 600f) else snap(),
            label = "Filter lift"
        )
        val sheen = remember(p) {
            Brush.linearGradient(listOf(Color.White.copy(alpha = .44f), p.accent.copy(alpha = .34f)))
        }
        Column(
            Modifier.fillMaxWidth().selectableGroup()
                .then(if (motion) Modifier.animateContentSize(spring(.96f, 395f)) else Modifier)
                .drawBehind {
                    val slot = light?.value ?: return@drawBehind
                    val touch = lift.value.coerceIn(0f, 1f)
                    val inset = (5f - touch * 2.8f).dp.toPx()
                    val start = Offset(slot.left + 1.dp.toPx(), slot.top + inset)
                    val dim = Size(slot.width - 2.dp.toPx(), slot.height - 2f * inset)
                    if (dim.minDimension <= 0f) return@drawBehind
                    val r = CornerRadius(dim.minDimension * .5f)
                    drawRoundRect(p.accent.copy(alpha = if (p.night) .18f else .09f), start, dim, r)
                    drawRoundRect(sheen, start, dim, r, style = Stroke(.75.dp.toPx()))
                }
        ) {
            rows.forEachIndexed { i, filters ->
                key(filters) {
                    val toggle = i == toggleRow && extra.isNotEmpty()
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(end = if (toggle) 48.dp else 0.dp)
                            .onPlaced { node ->
                                val at = node.positionInParent()
                                bounds[i] = Rect(at, Size(node.size.width.toFloat(), node.size.height.toFloat()))
                            }
                            .glassSelection(fingers[i], filters.size) { stop ->
                                if (filters[stop] != selected) select(filters[stop])
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (filter in filters) {
                            CatalogueFilter(
                                filter,
                                selected == filter,
                                { if (selected != filter) select(filter) },
                                modifier = Modifier.weight(1f),
                                preview = row == i && filters.getOrNull(index.roundToInt()) == filter,
                            )
                        }
                    }
                }
            }
        }
        val press = remember { MutableInteractionSource() }
        val toggleArea = bounds[toggleRow]
        val label = if (expanded) "收起分类" else "展开更多分类"
        if (extra.isNotEmpty()) Box(
            Modifier.align(Alignment.TopEnd)
                .offset {
                    androidx.compose.ui.unit.IntOffset(
                        0,
                        ((toggleArea?.center?.y ?: 24.dp.toPx()) - 24.dp.toPx()).roundToInt()
                    )
                }
                .size(48.dp).testTag("memory.archive.more")
                .clickable(press, indication = null, role = Role.Button) { expanded = !expanded }
                .semantics {
                    stateDescription = if (expanded) "已展开" else "已收起"
                    contentDescription = if (!expanded && selected in extra) {
                        label + "，当前为" + archiveFilterLabel(selected)
                    } else {
                        label
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(32.dp).pressSink(press), contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.Back, p.accent, Modifier.graphicsLayer { rotationZ = turn }, size = 18.dp)
                if (!expanded && selected in extra) {
                    Box(Modifier.matchParentSize().drawBehind {
                        drawCircle(p.accent, 2.dp.toPx(), Offset(size.width - 3.dp.toPx(), 4.dp.toPx()))
                    })
                }
            }
        }
    }
}

internal fun filterSlot(row: Rect, count: Int, position: Float, rtl: Boolean): Rect {
    val width = row.width / count
    val start = row.left + width * (if (rtl) count - 1 - position else position)
    return Rect(start, row.top, start + width, row.bottom)
}
