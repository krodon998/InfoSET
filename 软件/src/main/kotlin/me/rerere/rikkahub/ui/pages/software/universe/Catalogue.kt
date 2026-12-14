package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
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
import me.rerere.rikkahub.ui.pages.software.visual.grainTile
import me.rerere.rikkahub.ui.pages.software.visual.metalRule
import me.rerere.rikkahub.ui.pages.software.visual.pressSink
import kotlin.math.roundToInt

// Keep the paper blend and metal gradient on small software canvases. The window
// only draws cached images, even on a cold Archive entry with SwiftShader.
private fun CacheDrawScope.printLayer(width: Int, height: Int, draw: DrawScope.() -> Unit): ImageBitmap {
    val image = ImageBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1))
    val bounds = Size(image.width.toFloat(), image.height.toFloat())
    CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(image), bounds, draw)
    return image
}

internal fun Modifier.cataloguePaper(palette: InfosetPalette): Modifier = drawWithCache {
    val grain = grainTile()
    val tile = printLayer(grain.width, grain.height) {
        drawRect(archivePaper(palette).sheet)
        drawImage(grain, alpha = .027f, blendMode = if (palette.night) BlendMode.Screen else BlendMode.Multiply)
    }
    onDrawBehind {
        clipRect {
            var y = 0
            while (y < size.height) {
                var x = 0
                while (x < size.width) {
                    drawImage(tile, Offset(x.toFloat(), y.toFloat()))
                    x += tile.width
                }
                y += tile.height
            }
        }
    }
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
        Spacer(
            Modifier.weight(1f).height(14.dp).clearAndSetSemantics {}.drawWithCache {
                val rule = printLayer(size.width.roundToInt(), size.height.roundToInt()) { drawCatalogueRule(p) }
                onDrawBehind { drawImage(rule) }
            },
        )
        IText("$count 条", t.mono, color = p.ink2)
    }
}

private fun DrawScope.drawCatalogueRule(p: InfosetPalette) {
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

@Composable
internal fun CatalogueFilter(
    filter: ArchiveFilter,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    preview: Boolean = selected,
) {
    val p = Infoset.palette
    val source = remember { MutableInteractionSource() }
    val focus by source.collectIsFocusedAsState()
    val fill by animateFloatAsState(
        if (preview) 1f else 0f,
        animationSpec = if (Infoset.env.atlasMotion) tween(InfosetMotion.MICRO, easing = InfosetMotion.Std) else snap(),
        label = "Archive filter selection",
    )
    Box(
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .selectable(selected, source, indication = null, role = Role.Tab, onClick = onClick)
            .testTag("memory.archive.filter/${filter.name.lowercase()}")
            // Reserve the full 48 dp target. Focus, press and selection share the inset capsule.
            .padding(vertical = 5.dp)
            .pressSink(source).focusRing(focus, RoundedCornerShape(50))
            .drawBehind {
                if (fill > 0f) {
                    val height = size.height
                    val edge = CornerRadius(height * .5f)
                    val bounds = Size(size.width, height)
                    val pos = Offset.Zero
                    drawRoundRect(p.accent.copy(alpha = if (p.night) .18f else .09f), pos, bounds, edge, alpha = fill)
                    drawRoundRect(
                        p.accent.copy(alpha = .22f),
                        pos,
                        bounds,
                        edge,
                        alpha = fill,
                        style = Stroke(.75.dp.toPx())
                    )
                }
            }.padding(horizontal = 3.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        IText(archiveFilterLabel(filter), Infoset.type.label, color = if (preview) p.accent else p.ink2)
    }
}
