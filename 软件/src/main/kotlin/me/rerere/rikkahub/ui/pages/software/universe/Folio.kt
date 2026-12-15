package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.fadingScroll

/** The cut edge of a printed leaf. One terminal aligns with the 20 dp catalogue gutter. */
@Composable
internal fun FolioRule(
    modifier: Modifier = Modifier,
    palette: me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette = Infoset.palette
) {
    val p = palette
    Canvas(modifier.fillMaxWidth().height(9.dp).clearAndSetSemantics {}) {
        val hair = .75.dp.toPx()
        val y = center.y
        drawLine(p.line, Offset(0f, y), Offset(size.width, y), hair)
        drawLine(p.accent, Offset(0f, y), Offset(20.dp.toPx(), y), 1.25.dp.toPx())
        drawLine(p.accent, Offset(10.dp.toPx(), 0f), Offset(10.dp.toPx(), size.height), hair)
        val step = 4.dp.toPx()
        repeat(8) { i ->
            val x = size.width - (i + .5f) * step
            drawCircle(p.line2, (1f - i * .09f).dp.toPx(), Offset(x, y - step * .75f))
        }
    }
}

/** Equal length marks denote individual observations. They encode no synthetic weights. */
@Composable
internal fun FolioNote(text: String) {
    val p = Infoset.palette
    val style = Infoset.type.bodySmall
    IText(
        text,
        style,
        Modifier.fillMaxWidth().drawBehind {
            val y = style.lineHeight.toPx() / 2
            drawLine(p.line2, Offset(0f, y), Offset(7.dp.toPx(), y), .75.dp.toPx())
        }.padding(start = 15.dp),
        color = p.ink2,
    )
}

@Composable
internal fun FolioDatum(value: String, modifier: Modifier = Modifier) {
    IText(value, Infoset.type.mono, modifier, color = Infoset.palette.ink2)
}

internal fun Modifier.ledgerEntry(p: InfosetPalette, filled: Boolean = true): Modifier = drawBehind {
    val x = 10.dp.toPx()
    val y = 21.dp.toPx()
    val r = 3.dp.toPx()
    val stroke = .75.dp.toPx()
    drawLine(p.line, Offset(x, 0f), Offset(x, y - r), stroke)
    drawLine(p.line, Offset(x, y + r), Offset(x, size.height), stroke)
    if (filled) {
        drawCircle(p.accent, r, Offset(x, y))
    } else {
        drawCircle(p.ink2, r, Offset(x, y), style = Stroke(1.25.dp.toPx()))
    }
    drawLine(p.lineFaint, Offset(24.dp.toPx(), 0f), Offset(size.width, 0f), stroke)
}.padding(start = 26.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)

@Composable
internal fun LedgerSection(title: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FolioRule()
        IText(title, Infoset.type.title, Modifier.semantics { heading() }, color = Infoset.palette.accent)
        content()
    }
}

/** A common reading order for before/after, local/remote and saved/draft. */
@Composable
internal fun PlatePair(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val p = Infoset.palette
        val edge = Modifier.drawBehind {
            val hair = .75.dp.toPx()
            drawLine(p.line2, Offset.Zero, Offset(0f, size.height), hair)
            drawLine(p.line2, Offset.Zero, Offset(7.dp.toPx(), 0f), hair)
            drawLine(p.line2, Offset(0f, size.height), Offset(7.dp.toPx(), size.height), hair)
        }.padding(start = 12.dp, end = 4.dp, top = 5.dp, bottom = 5.dp)
        val gap = Arrangement.spacedBy(5.dp)
        if (maxWidth < 380.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.fillMaxWidth().then(edge), verticalArrangement = gap) { first() }
                Column(Modifier.fillMaxWidth().then(edge), verticalArrangement = gap) { second() }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).then(edge), verticalArrangement = gap) { first() }
                Column(Modifier.weight(1f).then(edge), verticalArrangement = gap) { second() }
            }
        }
    }
}

@Composable
internal fun FolioAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Color.Unspecified,
) {
    QuietAction(label, onClick, modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp), enabled, color)
}

/** Slide the measured lower edge into view once. The parent owns dismissal and hit testing. */
@Composable
internal fun Modifier.folioDrawer(): Modifier {
    val motion = Infoset.env.atlasMotion
    val reveal = remember { Animatable(if (motion) 0f else 1f) }
    LaunchedEffect(motion) {
        if (motion) {
            reveal.animateTo(1f, tween(InfosetMotion.SHORT, easing = InfosetMotion.Out))
        } else {
            reveal.snapTo(1f)
        }
    }
    return graphicsLayer { translationY = size.height * (1f - reveal.value) }
}

/** Move only the small engraved index. The text stays on its original baseline. */
@Composable
internal fun FolioDisclosure(label: String, open: Boolean, tag: String, toggle: () -> Unit) {
    val p = Infoset.palette
    val angle by animateFloatAsState(
        targetValue = if (open) 90f else 0f,
        animationSpec = if (Infoset.env.atlasMotion) tween(InfosetMotion.MICRO, easing = InfosetMotion.Std) else snap(),
        label = "Folio disclosure",
    )
    QuietAction(
        label,
        toggle,
        Modifier.sizeIn(minHeight = 48.dp, minWidth = 48.dp).testTag(tag)
            .semantics { stateDescription = if (open) "已展开" else "已收起" },
        leading = {
            Canvas(Modifier.size(12.dp).clearAndSetSemantics {}) {
                val tip = center + Offset(2.dp.toPx(), 0f)
                val base = center - Offset(2.dp.toPx(), 0f)
                val end = Offset(0f, 4.dp.toPx())
                rotate(angle) {
                    drawLine(p.accent, base - end, tip, 1.25.dp.toPx())
                    drawLine(p.accent, tip, base + end, 1.25.dp.toPx())
                }
            }
        },
    )
}

/** Keep the platform dialog's focus, dismissal and button flow. Only the text area scrolls. */
@Composable
internal fun FolioDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    val p = Infoset.palette
    AlertDialog(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        containerColor = p.sheet,
        shape = CutCornerShape(topEnd = 12.dp, bottomStart = 4.dp),
        tonalElevation = 0.dp,
        title = {
            Column(Modifier.fillMaxWidth().semantics { heading() }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                title()
                FolioRule()
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().fadingScroll(rememberScrollState())) { text() }
        },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}

@Composable
internal fun FolioField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val ink = if (focused) p.accent else p.ink2
    val focus by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = if (Infoset.env.atlasMotion) tween(InfosetMotion.MICRO, easing = InfosetMotion.Out) else snap(),
        label = "Folio field focus",
    )
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth().sizeIn(minHeight = 48.dp)
            .background(if (focused) p.paper else p.lineFaint.copy(alpha = .04f))
            .drawBehind {
                val y = size.height
                drawLine(p.line, Offset(0f, y), Offset(size.width, y), .75.dp.toPx())
                if (focus > 0f) {
                    drawLine(p.accent, Offset(0f, y), Offset(size.width * focus, y), 1.25.dp.toPx())
                    drawLine(p.accent, Offset(0f, y), Offset(0f, y - 8.dp.toPx() * focus), 1.25.dp.toPx())
                }
            },
        interactionSource = source,
        textStyle = t.body.copy(color = p.ink),
        cursorBrush = SolidColor(p.accent),
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        decorationBox = { input ->
            Column(
                Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IText(label, t.label, color = ink)
                input()
            }
        },
    )
}
