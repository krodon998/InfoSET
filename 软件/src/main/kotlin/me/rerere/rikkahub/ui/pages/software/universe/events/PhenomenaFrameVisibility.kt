package me.rerere.rikkahub.ui.pages.software.universe.events

import androidx.compose.ui.semantics.SemanticsPropertyKey
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import me.rerere.rikkahub.ui.pages.software.universe.Scene

/** Evidence from the exact projection used for drawing, not a second guessed camera. */
data class PhenomenaFrameVisibility(
    val scene: Scene,
    val events: List<UniverseEvent>,
    val markerIds: Set<String>,
    val renderableIds: Set<String>,
)

/** Main-thread acknowledgement by the painter; a timeout is never a viewing receipt. */
class PhenomenaPlaybackReceipt {
    private var eventId: String? = null
    private var rendered = -1f
    private var meaningful = false

    fun begin(id: String) {
        eventId = id
        rendered = -1f
        meaningful = false
    }

    fun cancel() {
        eventId = null
        rendered = -1f
        meaningful = false
    }

    fun painted(id: String, progress: Float) {
        if (eventId != id) return
        rendered = maxOf(rendered, progress)
        if (progress in .12f..0.88f) meaningful = true
    }

    fun acknowledged(id: String, progress: Float): Boolean =
        eventId == id && rendered >= progress

    fun completed(id: String): Boolean = acknowledged(id, 1f) && meaningful
}

/**
 * Clocks and draws can run at different cadences (30fps render on a 60Hz
 * Compose clock, software GPU, or dropped draw frames). Accumulate elapsed
 * time between successful painter acknowledgements, not between outstanding
 * clock ticks. A non-rendered frame is never a completion receipt.
 */
class PhenomenaPlaybackTimeline(durationMillis: Long, private val startedAt: Long) {
    private val duration = durationMillis.coerceAtLeast(1L)
    private var lastPaintAt = startedAt

    fun deadlineExceeded(now: Long): Boolean =
        now - startedAt > (duration * 2L + 400L) * 1_000_000L

    fun stalledWaitingForPaint(now: Long): Boolean =
        now - lastPaintAt > 400_000_000L

    /** Call only after the painter acknowledged the current requested progress. */
    fun nextAfterPaint(progress: Float, now: Long): Float {
        // Retain the full interval even if several clock frames arrived before
        // this draw. Bound a hitch to a small fraction of a phenomenon.
        val paintedIntervalMs = ((now - lastPaintAt) / 1_000_000L).coerceIn(1L, 120L)
        lastPaintAt = now
        return (progress + paintedIntervalMs.toFloat() / duration).coerceAtMost(1f)
    }
}

/** Non-interactive diagnostics: useful for real entry-point rendering tests. */
val SkyPhenomenonKind = SemanticsPropertyKey<String>("SkyPhenomenonKind")
val SkyPhenomenonProgress = SemanticsPropertyKey<Float>("SkyPhenomenonProgress")
val SkyIdleMotionAllowed = SemanticsPropertyKey<Boolean>("SkyIdleMotionAllowed")
