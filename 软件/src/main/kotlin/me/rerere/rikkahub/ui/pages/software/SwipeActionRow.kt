package me.rerere.rikkahub.ui.pages.software

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.graphics.TransformOrigin
import me.rerere.rikkahub.ui.pages.software.visual.exposeActions
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp

/** Dragging only exposes explicit actions. The parent owns which row stays open. */
@Composable
internal fun SwipeActionRow(
    shape: Shape,
    background: Color,
    extent: Dp,
    still: Boolean,
    revealed: Boolean,
    reveal: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val changeReveal by rememberUpdatedState(reveal)
    val width = with(LocalDensity.current) { extent.toPx() }
    var drag by remember(width, busy, revealed) { mutableFloatStateOf(Float.NaN) }
    val springPosition by animateFloatAsState(
        if (drag.isFinite()) drag else if (revealed) width else 0f,
        if (still || drag.isFinite()) snap() else spring(.79f, 510f),
        label = "滑出操作",
    )
    val slide = if (drag.isFinite()) drag else springPosition.coerceIn(0f, width)
    val exposure = (slide / width.coerceAtLeast(1f)).coerceIn(0f, 1f)
    Box(modifier.fillMaxWidth().clip(shape).background(background)
        .pointerInput(revealed, width, busy) {
            val tracker = VelocityTracker()
            if (!busy && width > 0f) detectHorizontalDragGestures(
                onDragStart = {
                    tracker.resetTracking()
                    drag = springPosition.coerceIn(0f, width)
                },
                onDragCancel = { drag = Float.NaN },
                onDragEnd = {
                    val open = exposeActions(drag, width, -tracker.calculateVelocity().x)
                    if (revealed != open) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    drag = Float.NaN
                    changeReveal(open)
                },
            ) { change, dx ->
                tracker.addPosition(change.uptimeMillis, change.position)
                change.consume()
                drag = (drag - dx).coerceIn(0f, width)
            }
        }) {
        if (slide > 1f) {
            Row(
                Modifier.align(AbsoluteAlignment.CenterRight)
                    .graphicsLayer {
                        alpha = exposure
                        transformOrigin = TransformOrigin(1f, .5f)
                        translationX = if (still) 0f else size.width * .18f * (1f - exposure)
                        scaleX = if (still) 1f else .79f + .21f * exposure
                        scaleY = if (still) 1f else .9f + .1f * exposure
                    },
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
        content(Modifier.fillMaxWidth().graphicsLayer {
            translationX = -slide
            scaleY = if (still) 1f else 1f - exposure * (1f - exposure) * .075f
        })
    }
}
