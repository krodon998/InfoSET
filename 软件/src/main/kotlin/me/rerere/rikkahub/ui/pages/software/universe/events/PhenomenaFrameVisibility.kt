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

/** Non-interactive diagnostics: useful for real entry-point rendering tests. */
val SkyPhenomenonKind = SemanticsPropertyKey<String>("SkyPhenomenonKind")
val SkyPhenomenonProgress = SemanticsPropertyKey<Float>("SkyPhenomenonProgress")
val SkyIdleMotionAllowed = SemanticsPropertyKey<Boolean>("SkyIdleMotionAllowed")
