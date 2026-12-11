package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset

data class NebulaHitTarget(
    val fingerprint: String,
    val center: Offset,
    val radiusX: Float,
    val radiusY: Float,
)

class NebulaHitIndex {
    private var targets: List<NebulaHitTarget> = emptyList()

    fun rebuild(next: List<NebulaHitTarget>) {
        targets = next.toList()
    }
    fun clear() {
        targets = emptyList()
    }

    fun hit(x: Float, y: Float): String? {
        var best: NebulaHitTarget? = null
        var bestDistance = Float.POSITIVE_INFINITY
        targets.forEach { target ->
            val rx = target.radiusX.coerceAtLeast(24f)
            val ry = target.radiusY.coerceAtLeast(24f)
            val dx = (x - target.center.x) / rx
            val dy = (y - target.center.y) / ry
            val normalized = dx * dx + dy * dy
            if (normalized <= 1f && normalized < bestDistance) {
                best = target
                bestDistance = normalized
            }
        }
        return best?.fingerprint
    }

    internal fun size(): Int = targets.size
}
