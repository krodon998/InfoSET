package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.roundToInt

/** Equal-width (or height) targets. Leave taps, keyboard and accessibility to selectable.
 * Claim a scrub in Initial before the first child can also commit its click on up. */
@Composable
internal fun Modifier.glassSelection(
    preview: MutableFloatState,
    count: Int,
    vertical: Boolean = false,
    scrubbing: MutableState<Boolean>? = null,
    crossAxis: MutableFloatState? = null,
    aborted: MutableState<Boolean>? = null,
    onRelease: (Int) -> Unit,
): Modifier {
    val feedback = LocalHapticFeedback.current
    val latest by rememberUpdatedState(onRelease)
    val rtl = !vertical && LocalLayoutDirection.current == LayoutDirection.Rtl
    return pointerInput(preview, count, vertical, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.isConsumed || count < 2) return@awaitEachGesture
            val length = (if (vertical) size.height else size.width).toFloat()
            val breadth = (if (vertical) size.width else size.height).toFloat()
            val first = axisLensIndex(if (vertical) down.position.y else down.position.x, length, count, rtl)
                .roundToInt()
            var previous = first
            val origin = if (vertical) down.position.x else down.position.y
            var owned = false
            var cancelled = false
            var released = false
            aborted?.value = false
            preview.floatValue = first.toFloat()
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val point = change.position
                    val delta = point - down.position
                    val along = if (vertical) point.y else point.x
                    val across = if (vertical) point.x else point.y
                    val stop = dockPreview(along, across, length, breadth, count, rtl)
                    if (event.changes.size > 1 || change.isConsumed || !stop.isFinite()) cancelled = true
                    if (!owned && delta.getDistance() > viewConfiguration.touchSlop) {
                        val offAxis = if (vertical) abs(delta.x) > abs(delta.y) else abs(delta.y) > abs(delta.x)
                        if (offAxis) cancelled = true
                        owned = true
                    }
                    if (!cancelled && stop.roundToInt() != first) owned = true
                    if (owned || cancelled) change.consume()
                    if (cancelled) aborted?.value = true
                    if (owned && !cancelled && stop.roundToInt() != previous) {
                        previous = stop.roundToInt()
                        feedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    }
                    crossAxis?.floatValue = if (cancelled) 0f else crossPull(across - origin, breadth)
                    scrubbing?.value = owned && !cancelled
                    preview.floatValue = when {
                        cancelled -> Float.NaN
                        owned -> stop
                        else -> first.toFloat()
                    }
                    if (!change.pressed) {
                        released = !cancelled
                        if (owned && released) latest(stop.roundToInt())
                        break
                    }
                }
            } finally {
                if (!released) aborted?.value = true
                crossAxis?.floatValue = 0f
                scrubbing?.value = false
                preview.floatValue = Float.NaN
            }
        }
    }
}
