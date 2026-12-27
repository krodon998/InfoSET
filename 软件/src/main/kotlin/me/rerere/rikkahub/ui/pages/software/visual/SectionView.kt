package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion

/** Listen on the initial pass. Navigation, note selection and vertical scrolling own the gesture. */
@Composable
internal fun SectionView(
    floors: LazyListState,
    content: @Composable (Modifier, (String) -> SectionPose) -> Unit,
) {
    val env = Infoset.env
    val still = !env.active || env.lowGpu || env.thermalSevere || env.reducedMotion || systemReducedMotion()
    var target by remember(still) { mutableFloatStateOf(0f) }
    val x = animateFloatAsState(target, spring(.86f, 360f), label = "Room viewpoint")
    val listener = if (still) Modifier else Modifier.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            try {
                var held = down
                while (held.pressed) {
                    target = (held.position.x * 2f / size.width.coerceAtLeast(1) - 1f).coerceIn(-1f, 1f)
                    held = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                }
            } finally {
                target = 0f
            }
        }
    }
    // Evaluate while drawing, without recomposing a floor for each pointer sample.
    val pose = remember(floors, still) {
        { key: String ->
            if (still) SectionPose.Rest else {
                val layout = floors.layoutInfo
                val item = layout.visibleItemsInfo.firstOrNull { it.key == key }
                val height = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(1)
                val top = item?.offset ?: 0
                SectionPose(x.value, .55f - 2f * (top - layout.viewportStartOffset) / height)
            }
        }
    }
    content(listener, pose)
}

internal data class SectionPose(val pan: Float, val rise: Float) {
    companion object { val Rest = SectionPose(0f, 0f) }
}
