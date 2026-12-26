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
    val slide by animateFloatAsState(
        if (drag.isFinite()) drag else if (revealed) width else 0f,
        if (still || drag.isFinite()) snap() else spring(.79f, 510f),
        label = "滑出操作",
    )
    val exposure = (slide / width).coerceIn(0f, 1f)
    Box(modifier.fillMaxWidth().clip(shape).background(background)
        .pointerInput(revealed, width, busy) {
            if (!busy) detectHorizontalDragGestures(
                onDragStart = { drag = slide.coerceIn(0f, width) },
                onDragCancel = { drag = Float.NaN },
                onDragEnd = {
                    val open = drag > width * .36f
                    if (revealed != open) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    drag = Float.NaN
                    changeReveal(open)
                },
            ) { change, dx ->
                change.consume()
                drag = (drag - dx).coerceIn(0f, width)
            }
        }) {
        if (slide > 1f) {
            Row(
                Modifier.align(AbsoluteAlignment.CenterRight)
                    .graphicsLayer {
                        alpha = exposure
                        translationX = size.width * .28f * (1f - exposure)
                        scaleX = .75f + .25f * exposure
                        scaleY = scaleX
                    },
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
        content(Modifier.fillMaxWidth().graphicsLayer {
            translationX = -slide
            scaleY = 1f - exposure * .035f
        })
    }
}
