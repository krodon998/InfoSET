package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.animation.core.animate
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Root coordinates include the lazy parent's scroll offset, never its clipping rectangle. */
internal fun LayoutCoordinates.jacketBounds() = Rect(positionInRoot(), size.toSize())

internal fun liftFraction(start: Float, dy: Float, distance: Float): Float =
    (start - dy / distance.coerceAtLeast(1f)).coerceIn(0f, 1f)

/**
 * The same progress controls the jacket, paper and detail text. Reversals never start a new route.
 */
@Stable
internal class BookLift(private val scope: CoroutineScope, quiet: Boolean) {
    var quiet by mutableStateOf(quiet)

    companion object {
        // Navigation removes the shelf from composition while the reader is on top.
        // Keep identity only. The new layout supplies fresh bounds, never a saved animation.
        fun saver(scope: CoroutineScope, quiet: Boolean) = listSaver<BookLift, String>(
            save = { lift -> lift.savedSelection() },
            restore = { state -> BookLift(scope, quiet).apply { restoreSelection(state) } },
        )
    }

    var seriesId by mutableStateOf<String?>(null)
        private set

    internal fun savedSelection(): List<String> =
        id?.let { listOf(it, seriesId.orEmpty(), fromSpine.toString()) }.orEmpty()

    internal fun restoreSelection(state: List<String>) {
        if (state.size != 3 || state[0].isBlank()) return
        id = state[0]
        seriesId = state[1].takeIf { it.isNotBlank() }
        fromSpine = state[2].toBoolean()
        progress = 1f
    }

    fun trackChapter(chapterId: String) {
        if (seriesId != null && id != null && id != chapterId) {
            id = chapterId
            source = Rect.Zero
        }
    }

    var id by mutableStateOf<String?>(null)
        private set

    var source by mutableStateOf(Rect.Zero)
        private set

    var progress by mutableFloatStateOf(0f)
        private set

    var placed by mutableStateOf(false)
    var fromSpine = false
        private set

    private var job: Job? = null

    fun take(book: String, bounds: Rect, spine: Boolean = false, series: String? = null) {
        if (id != null || bounds.width <= 0f) return
        seriesId = series?.takeIf { it.isNotBlank() }
        fromSpine = spine
        source = bounds
        id = book
        placed = false
        progress = 0f
    }

    fun trackSource(book: String, bounds: Rect) {
        if (id == book && bounds.width > 0f) source = bounds
    }

    fun drag(delta: Float, distance: Float) {
        if (id == null || quiet) return
        job?.cancel()
        progress = liftFraction(progress, delta, distance)
    }

    fun release(speedY: Float, distance: Float) {
        val velocity = (-speedY / distance.coerceAtLeast(1f)).coerceIn(-4f, 4f)
        settle(projectedLift(progress, velocity), velocity)
    }

    fun settle(expand: Boolean, velocity: Float = 0f) {
        job?.cancel()
        val end = if (expand) 1f else 0f
        if (quiet || progress == end || (!expand && source.width <= 0f)) {
            progress = end
            if (!expand) id = null
            return
        }
        job =
            scope.launch {
                animate(
                    progress,
                    end,
                    initialVelocity = velocity,
                    animationSpec =
                        if (velocity == 0f)
                            androidx.compose.animation.core.tween(
                                durationMillis =
                                    (if (expand) 335f else 265f)
                                        .times(abs(end - progress))
                                        .roundToInt()
                                        .coerceAtLeast(100),
                                easing = androidx.compose.animation.core.LinearEasing,
                            )
                        else
                            androidx.compose.animation.core.spring(
                                dampingRatio = .98f,
                                stiffness = 108f,
                                visibilityThreshold = .001f,
                            ),
                ) { value, _ ->
                    progress = value.coerceIn(0f, 1f)
                }
                progress = end
                if (!expand) id = null
            }
    }
}

internal fun projectedLift(fraction: Float, velocity: Float) =
    fraction + velocity.coerceIn(-4f, 4f) * .10f >= .5f
