package me.rerere.rikkahub.ui.components.ai

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.chrisbanes.haze.HazeState
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun cursorInk(night: Boolean): Color = if (night) Color(0xff87b2ff) else Color(0xff406ef5)

/** Wait for horizontal intent. A tap, long press, IME composition and vertical scroll stay native. */
internal fun wantsCursorGlass(dx: Float, dy: Float, slop: Float, elapsed: Long, timeout: Long): Boolean =
    elapsed in 0 until timeout && abs(dx) > slop && abs(dx) > abs(dy) * 1.35f

/** Preserve the far end of an existing selection while its near end follows the finger. */
internal fun cursorAnchor(start: Int, end: Int, down: Int): Int? {
    if (start == end || down !in minOf(start, end)..maxOf(start, end)) return null
    return if (abs(down - start) < abs(down - end)) end else start
}

/** Native selection handles live in their own popup. Track which end actually moved. */
internal fun movingCursorEnd(
    oldStart: Int, oldEnd: Int, start: Int, end: Int, rapid: Boolean,
): Int? = when {
    start == oldStart && end == oldEnd -> null
    start == end -> if (rapid && oldStart == oldEnd) end else null
    oldStart == oldEnd -> end
    start == oldStart -> end
    end == oldEnd -> start
    else -> null
}

internal fun Modifier.cursorSlide(
    state: TextFieldState,
    focused: Boolean,
    layout: () -> TextLayoutResult?,
    scroll: () -> Int,
    show: (Boolean) -> Unit,
): Modifier = pointerInput(state, focused) {
    if (!focused) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.type != PointerType.Touch || state.composition != null ||
            state.text.isEmpty() || down.isConsumed) return@awaitEachGesture
        val text = state.text.toString()
        val initial = state.selection
        val anchor = if (initial.collapsed) null else {
            val result = layout() ?: return@awaitEachGesture
            if (result.layoutInput.text.text != text) return@awaitEachGesture
            cursorAnchor(initial.start, initial.end, result.getOffsetForPosition(
                down.position + Offset(0f, scroll().toFloat())
            )) ?: return@awaitEachGesture
        }
        var expected = initial
        var dragging = false
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pointer = event.changes.singleOrNull() ?: break
                if (pointer.id != down.id || pointer.isConsumed || state.composition != null ||
                    state.selection != expected || state.text.toString() != text) break
                if (!pointer.pressed) {
                    if (dragging) pointer.consume()
                    break
                }
                val delta = pointer.position - down.position
                if (!dragging) {
                    if (delta.getDistance() <= viewConfiguration.touchSlop) continue
                    if (!wantsCursorGlass(delta.x, delta.y, viewConfiguration.touchSlop,
                            pointer.uptimeMillis - down.uptimeMillis, viewConfiguration.longPressTimeoutMillis)) break
                }
                val result = layout() ?: break
                if (result.layoutInput.text.text != text) break
                val local = pointer.position + Offset(0f, scroll().toFloat())
                val offset = result.getOffsetForPosition(local).coerceIn(0, text.length)
                dragging = true
                pointer.consume()
                expected = TextRange(anchor ?: offset, offset)
                if (expected != state.selection) state.edit { selection = expected }
                show(true)
            }
        } finally {
            if (dragging) show(false)
        }
    }
}

internal fun glassOrigin(anchor: Int, extent: Int, limit: Int, gutter: Int): Int {
    val free = (limit - extent).coerceAtLeast(0)
    val margin = gutter.coerceIn(0, free / 2)
    return (anchor - extent / 2).coerceIn(margin, free - margin)
}

/** Read exactly one laid-out line. No screenshots, clipboard reads or second editable field. */
@Composable
internal fun CursorGlass(
    layout: TextLayoutResult, offset: Int, scroll: Int, backdrop: HazeState, selection: TextRange = TextRange(offset),
) {
    val index = offset.coerceIn(0, layout.layoutInput.text.length)
    val caret = layout.getCursorRect(index)
    val line = layout.getLineForOffset(index)
    val lineHeight = layout.getLineBottom(line) - layout.getLineTop(line)
    val density = LocalDensity.current
    val inset = with(density) { 6.dp.roundToPx() }
    val gap = with(density) { 4.dp.roundToPx() }
    val position = remember(caret, scroll, inset, gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val x = anchorBounds.left + caret.center.x.roundToInt()
                val y = anchorBounds.top + caret.top.roundToInt() - scroll - gap - popupContentSize.height
                val below = anchorBounds.top + caret.bottom.roundToInt() - scroll + gap
                val limit = (windowSize.height - popupContentSize.height - inset).coerceAtLeast(inset)
                val top = if (y < inset && below <= limit) below else y.coerceIn(inset, limit)
                return IntOffset(glassOrigin(x, popupContentSize.width, windowSize.width, inset), top)
            }
        }
    }
    Popup(popupPositionProvider = position,
        properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
        val night = LocalDarkMode.current
        val still = systemReducedMotion()
        val lift = remember { Animatable(if (still) 1f else .84f) }
        LaunchedEffect(still) {
            if (still) lift.snapTo(1f) else lift.animateTo(1f, spring(.79f, 560f))
        }
        val colors = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(48)
        val layer = rememberGraphicsLayer()
        val blue = cursorInk(night)
        val highlight = remember(layout, line, selection) {
            val from = maxOf(selection.min, layout.getLineStart(line))
            val to = minOf(selection.max, layout.getLineEnd(line))
            if (from < to) layout.getPathForRange(from, to) else null
        }
        val rim = Brush.linearGradient(listOf(
            Color.White.copy(.92f), blue.copy(.31f), colors.onSurface.copy(.32f),
            Color(0xffffdbab).copy(.46f), Color.White.copy(.8f),
        ))
        Canvas(
            Modifier.testTag("chat.cursor.lens").size(118.dp, 86.dp)
                .graphicsLayer {
                    scaleX = lift.value
                    scaleY = lift.value
                }
                .shadow(7.dp, shape).clip(shape)
                .chatSurfaceGlass(backdrop, colors.surface, shape, GlassSurface.Lens, lensPressed = !still)
                .background(colors.surface.copy(if (night) .51f else .40f))
                .border(1.dp, rim, shape)
        ) {
            val w = size.width
            val h = size.height
            drawRect(Brush.verticalGradient(listOf(
                Color.White.copy(.23f), Color.Transparent, colors.onSurface.copy(.055f), Color.White.copy(.18f),
            )))
            val zoom = minOf(1.65f, h * .57f / lineHeight.coerceAtLeast(1f))
            val cx = center.x
            val cy = center.y
            val halfLine = lineHeight * zoom / 2f
            // Record the glyphs once. The centre stays flat, peripheral bands bend into the rim.
            layer.record {
                clipRect(top = cy - halfLine, bottom = cy + halfLine) {
                    scale(zoom, zoom, pivot = Offset(cx, cy)) {
                        val origin = Offset(cx, cy) - caret.center
                        if (highlight != null) translate(origin.x, origin.y) {
                            drawPath(highlight, blue.copy(.2f))
                        }
                        drawText(layout, color = colors.onSurface, topLeft = origin)
                    }
                }
            }
            val edge = w * .18f
            clipRect(left = edge, right = w - edge) { drawLayer(layer) }
            for (i in 0 until 16) {
                val inner = edge * i / 16f
                val outer = edge * (i + 1) / 16f
                val t = 1f - (i + .5f) / 16f
                val shift = edge * .32f * t * t
                for (left in listOf(true, false)) {
                    clipRect(left = if (left) inner else w - outer, right = if (left) outer else w - inner) {
                        translate(if (left) -shift else shift) {
                            scale(1f, 1f + .26f * t * t, pivot = Offset(cx, cy)) { drawLayer(layer) }
                        }
                    }
                }
            }
            val radius = 1.15.dp.toPx()
            val halfCursor = minOf(h * .28f, halfLine)
            drawRoundRect(blue, Offset(cx - radius, cy - halfCursor),
                Size(radius * 2, halfCursor * 2), CornerRadius(radius))
            drawRect(Brush.horizontalGradient(0f to blue.copy(.16f), .08f to Color.Transparent,
                .92f to Color.Transparent, 1f to Color(0xffffcd8a).copy(.19f)))
            for (top in listOf(true, false)) {
                val y = if (top) .035f else .965f
                val d = if (top) .102f else -.102f
                val glint = Path().apply {
                    moveTo(.20f * w, (y + d) * h)
                    cubicTo(.25f * w, y * h, .31f * w, y * h, cx, y * h)
                    cubicTo(.69f * w, y * h, .75f * w, y * h, .80f * w, (y + d) * h)
                    close()
                }
                drawPath(glint, Brush.verticalGradient(
                    listOf(Color.White.copy(if (night) .52f else .87f), Color.White.copy(.23f)),
                    startY = minOf(y, y + d) * h,
                    endY = maxOf(y, y + d) * h,
                ))
            }
        }
    }
}
