package me.rerere.rikkahub.ui.pages.software.universe.events

import kotlin.math.min

class PhenomenaHitIndex {
    private var ids: Array<String> = emptyArray()
    private var x = FloatArray(0)
    private var y = FloatArray(0)
    private var radius = FloatArray(0)

    fun rebuild(markers: List<PhenomenaStaticMarker>) {
        if (ids.size != markers.size) {
            ids = Array(markers.size) { "" }
            x = FloatArray(markers.size)
            y = FloatArray(markers.size)
            radius = FloatArray(markers.size)
        }
        markers.forEachIndexed { index, marker ->
            ids[index] = marker.eventId
            x[index] = marker.anchor.x
            y[index] = marker.anchor.y
            radius[index] = marker.hitRadiusPx.coerceAtLeast(18f)
        }
    }

    fun clear() {
        if (ids.isNotEmpty()) {
            ids = emptyArray()
            x = FloatArray(0)
            y = FloatArray(0)
            radius = FloatArray(0)
        }
    }

    fun hit(
        px: Float,
        py: Float,
    ): String? {
        var best = -1
        var bestDistance2 = Float.POSITIVE_INFINITY
        for (index in ids.indices) {
            val dx = x[index] - px
            val dy = y[index] - py
            val distance2 = dx * dx + dy * dy
            val r = radius[index]
            if (
                distance2 <= r * r &&
                (distance2 < bestDistance2 || (distance2 == bestDistance2 && index < best))
            ) {
                best = index
                bestDistance2 = distance2
            }
        }
        return if (best >= 0) ids[best] else null
    }

    internal fun size(): Int = min(ids.size, min(x.size, y.size))
}
