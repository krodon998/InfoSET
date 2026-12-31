package me.rerere.rikkahub.ui.pages.software.universe.events

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import me.rerere.rikkahub.ui.pages.software.universe.UniverseRenderPalette

@Immutable
data class ExtinguishAnchor(
    val atomId: String,
    val center: Offset,
    val radius: Float,
)

@Immutable
data class ExtinguishVisual(
    val atomId: String,
    val center: Offset,
    val radius: Float,
    val progress: Float,
)

class ExtinguishSessionTracker {
    private var previousAtomIds: Set<String> = emptySet()
    private var previousSceneScope: String? = null
    private var previousProjected: Map<String, ExtinguishAnchor> = emptyMap()
    private val active = linkedMapOf<String, ActiveExtinguish>()

    fun update(
        currentAtomIds: Set<String>,
        currentProjected: Map<String, ExtinguishAnchor>,
        now: Long,
        reducedMotion: Boolean,
        lowGpu: Boolean,
        sceneScope: String? = null,
    ): List<ExtinguishVisual> {
        // An anchor in the catalogue is not an anchor in a local disc.
        if (sceneScope != previousSceneScope) {
            reset(currentAtomIds, currentProjected)
            previousSceneScope = sceneScope
            return emptyList()
        }
        if (reducedMotion || lowGpu) {
            active.clear()
            previousAtomIds = currentAtomIds.toSet()
            previousProjected = currentProjected.toMap()
            return emptyList()
        }

        if (previousAtomIds.isNotEmpty()) {
            (previousAtomIds - currentAtomIds).forEach { atomId ->
                val anchor = previousProjected[atomId] ?: return@forEach
                active.putIfAbsent(
                    atomId,
                    ActiveExtinguish(anchor = anchor, startedAt = now),
                )
            }
        }

        val result =
            active.mapNotNull { (atomId, item) ->
                val progress = ((now - item.startedAt).toFloat() / DURATION_MS).coerceIn(0f, 1f)
                if (progress >= 1f) {
                    null
                } else {
                    ExtinguishVisual(
                        atomId = atomId,
                        center = item.anchor.center,
                        radius = item.anchor.radius,
                        progress = progress,
                    )
                }
            }
        active.entries.removeAll { now - it.value.startedAt >= DURATION_MS }

        previousAtomIds = currentAtomIds.toSet()
        previousProjected = currentProjected.toMap()
        return result
    }

    fun reset(
        currentAtomIds: Set<String> = emptySet(),
        currentProjected: Map<String, ExtinguishAnchor> = emptyMap(),
    ) {
        active.clear()
        previousSceneScope = null
        previousAtomIds = currentAtomIds.toSet()
        previousProjected = currentProjected.toMap()
    }

    private data class ActiveExtinguish(
        val anchor: ExtinguishAnchor,
        val startedAt: Long,
    )

    companion object {
        const val DURATION_MS = 600L
    }
}

fun DrawScope.drawExtinguish(
    visual: ExtinguishVisual,
    palette: UniverseRenderPalette,
) {
    val t = visual.progress.coerceIn(0f, 1f)
    val remaining = 1f - t
    drawCircle(
        color = palette.ink.copy(alpha = 0.78f * remaining),
        radius = visual.radius * (1f + t * 0.22f),
        center = visual.center,
    )
    if (t > 0.36f) {
        val ash = ((t - 0.36f) / 0.64f).coerceIn(0f, 1f)
        drawCircle(
            color = Color.Gray.copy(alpha = 0.20f * (1f - ash)),
            radius = visual.radius * (1.25f + ash * 1.15f),
            center = visual.center,
        )
    }
}
