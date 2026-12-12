package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveFilter
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette
import me.rerere.rikkahub.ui.pages.software.visual.archivePaper
import me.rerere.rikkahub.ui.pages.software.visual.focusRing
import me.rerere.rikkahub.ui.pages.software.visual.grainBrush
import me.rerere.rikkahub.ui.pages.software.visual.metalRule

internal fun Modifier.cataloguePaper(palette: InfosetPalette): Modifier =
    background(archivePaper(palette).sheet).drawWithCache {
        val grain = grainBrush()
        val blend = if (palette.night) BlendMode.Screen else BlendMode.Multiply
        onDrawBehind { drawRect(grain, alpha = .027f, blendMode = blend) }
    }

/** The same 20 dp gutter holds a chapter nucleus, a membership or an ungrouped point. */
@Composable
internal fun CatalogueMark(
    color: Color,
    modifier: Modifier = Modifier,
    chapter: Boolean = false,
    address: AtlasAddress? = null,
    selected: Boolean = false,
) {
    val p = Infoset.palette
    Canvas(modifier.size(20.dp).atlasMark(address, color).clearAndSetSemantics {}) {
        val stroke = 1.25.dp.toPx()
        when {
            chapter -> {
                drawCircle(color, 6.dp.toPx(), style = Stroke(stroke))
                drawCircle(color, 1.8.dp.toPx())
                drawLine(color, Offset(center.x, 0f), Offset(center.x, 3.dp.toPx()), stroke)
            }
            address?.galaxyId == null -> {
                drawCircle(color, 2.25.dp.toPx())
            }
            address.primary -> drawCircle(color, 3.5.dp.toPx())
            else -> drawCircle(color, 3.5.dp.toPx(), style = Stroke(stroke))
        }
        if (selected) {
            val left = 1.dp.toPx()
            val right = size.width - left
            drawRect(p.accent, style = Stroke(stroke))
            drawLine(p.accent, Offset(left, right), Offset(5.dp.toPx(), right), 2.dp.toPx())
        }
    }
}

@Composable
internal fun CatalogueMasthead(count: Int) {
    val p = Infoset.palette
    val t = Infoset.type
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IText("记忆档案", t.section, color = p.ink)
        Canvas(Modifier.weight(1f).height(14.dp).clearAndSetSemantics {}) {
            metalRule(Offset(0f, center.y), Offset(size.width, center.y), p, .75.dp.toPx())
            // The halftone tapers towards the title. It is a printing texture, never a count.
            val step = 4.dp.toPx()
            val columns = (size.width / step).toInt().coerceAtMost(14)
            for (column in 0 until columns) {
                val radius = (.9f - column * .045f).dp.toPx()
                for (line in -1..1) {
                    val x = size.width - (column + .5f) * step
                    drawCircle(p.accent, radius, Offset(x, center.y + line * step), .52f)
                }
            }
        }
        IText("$count 条", t.mono, color = p.ink2)
    }
}

@Composable
internal fun CatalogueFilter(
    filter: ArchiveFilter,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val p = Infoset.palette
    val source = remember { MutableInteractionSource() }
    val focus by source.collectIsFocusedAsState()
    val line by animateFloatAsState(
        if (selected) 1f else 0f,
        animationSpec = if (Infoset.env.atlasMotion) tween(InfosetMotion.MICRO, easing = InfosetMotion.Std) else snap(),
        label = "Archive filter underline",
    )
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .focusRing(focus)
            .selectable(selected, source, indication = null, role = Role.Tab, onClick = onClick)
            .testTag("memory.archive.filter/${filter.name.lowercase()}")
            .drawBehind {
                if (line > 0f) {
                    val y = size.height - 5.dp.toPx()
                    val span = (size.width / 2f - 5.dp.toPx()) * line
                    drawLine(p.accent, Offset(center.x - span, y), Offset(center.x + span, y), 1.25.dp.toPx())
                }
            }.padding(horizontal = 6.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        IText(archiveFilterLabel(filter), Infoset.type.label, color = if (selected) p.accent else p.ink2)
    }
}
