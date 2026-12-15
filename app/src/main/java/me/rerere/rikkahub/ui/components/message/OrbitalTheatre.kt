package me.rerere.rikkahub.ui.components.message

import androidx.compose.ui.geometry.*
import kotlin.math.*

internal data class OrbitField(
    val slots: List<Offset>,
    val bubble: Rect?,
    val width: Float,
    val height: Float,
)

private fun Rect.distance(p: Offset): Float {
    val x = p.x.coerceIn(left, right)
    val y = p.y.coerceIn(top, bottom)
    return (Offset(x, y) - p).getDistance()
}

/**
 * Low-discrepancy sampling, biased toward the original bubble. Grow a sparse cloud along the
 * available contours, then put the frequent actions close to the thumb. No rectangular snap.
 * Fallback preserves every action even in a very narrow split window.
 */
internal fun orbitFieldGeometry(
    pole: Offset,
    w: Float,
    h: Float,
    d: Float,
    count: Int,
    bubble: Rect? = null,
): OrbitField {
    val bounds = bubble?.intersect(Rect(0f, 0f, w, h))?.takeUnless { it.isEmpty }
    if (count <= 0) return OrbitField(emptyList(), bounds, w, h)
    val marginX = min(w * .17f, 36f * d)
    val marginY = min(h * .22f, 52f * d)
    val x0 = marginX
    val x1 = w - marginX
    val y0 = marginY
    val y1 = h - marginY
    val aim = Offset(pole.x.coerceIn(x0, x1), pole.y.coerceIn(y0, y1))
    val flip = if (pole.x > w * .5f) -1f else 1f
    // Reserve room for the planet before placing the nearest lens. Small split windows
    // and the last packing passes can fall back to the original reach.
    val clearance = if (min(w, h) >= 300f * d) min(113f, min(w, h) * .30f / d) else 0f
    val points = ArrayList<Offset>()
    // Uniform low-discrepancy points remain well distributed after clipping at all four edges.
    val samples =
        List(860) { i ->
            Offset(
                x0 + (x1 - x0) * ((i * .75487767f + .341f) % 1f),
                y0 + (y1 - y0) * ((i * .56984029f + .184f) % 1f),
            )
        }
    val direction =
        floatArrayOf(-1.97f, 1.38f, .09f, -.68f, 2.26f, -2.56f, .73f, 3.14f, 1.81f, -1.39f)
    val spread = floatArrayOf(96f, 78f, 139f, 141f, 145f, 105f, 143f, 127f, 190f, 174f)
    for (gap in floatArrayOf(69f, 66f, 61f, 55f, 49f, 42f, 33f, 22f, 1f)) {
        while (points.size < count) {
            val j = points.size % direction.size
            val theta = direction[j] + .26f * (pole.x / w - .5f)
            val preferred =
                when {
                    j == 2 && bounds != null ->
                        Offset(
                            if (flip > 0) bounds.right + 49 * d else bounds.left - 49 * d,
                            aim.y + 13 * d,
                        )
                    else -> aim + Offset(flip * cos(theta), sin(theta)) * spread[j] * d
                }
            var best: Offset? = null
            var bestCost = Float.POSITIVE_INFINITY
            for (p in samples) {
                val reach = (p - pole).getDistance() / d
                if (reach < max(39f, gap + 4f) || (gap >= 66f && reach < clearance)) continue
                val near = points.minOfOrNull { (it - p).getDistance() / d } ?: 90f
                if (near < gap) continue
                val overlap = (38f - (bounds?.distance(p) ?: 40f) / d).coerceAtLeast(0f)
                val level =
                    points.minOfOrNull { abs(it.y - p.y) / d + .13f * abs(it.x - p.x) / d } ?: 90f
                val cost =
                    (p - preferred).getDistance() / d * .82f +
                        reach * .25f +
                        (38f - level).coerceAtLeast(0f) * 1.42f +
                        (82f - near).coerceAtLeast(0f) * 1.37f +
                        overlap * 15f
                if (cost < bestCost) {
                    bestCost = cost
                    best = p
                }
            }
            points.add(best ?: break)
        }
        if (points.size == count) break
    }
    // An almost fully occluded host can be shorter than a single touch target during resize.
    if (points.size < count)
        points.addAll(samples.filterNot(points::contains).take(count - points.size))
    return OrbitField(points.sortedBy { (it - pole).getDistanceSquared() }, bounds, w, h)
}

internal fun orbitSlots(pole: Offset, w: Float, h: Float, unit: Float, count: Int) =
    orbitFieldGeometry(pole, w, h, unit, count).slots

/** Reserve a thumb-free area for the single active label. */
internal fun OrbitField.focus(index: Int, d: Float, sky: OrbitStage? = null): Offset {
    val item = slots[index]
    val mx = min(width * .45f, 56f * d)
    val my = min(height * .24f, 65f * d)
    var best = item
    var score = Float.POSITIVE_INFINITY
    for (i in 0..95) {
        val a = i * 2.399963f
        val candidate = item + Offset(sin(a), -cos(a)) * (d * (76f + i * .87f))
        val at = Offset(candidate.x.coerceIn(mx, width - mx), candidate.y.coerceIn(my, height - my))
        val tip = (at - item) / d
        val overlaps =
            slots
                .sumOf { node ->
                    val v = (node - at) / d
                    max(0f, 62f - Offset(v.x * .72f, v.y).getDistance()).toDouble()
                }
                .toFloat()
        val value =
            overlaps * 6f +
                (sky?.let { max(0f, (it.radius + 42 * d - (at - it.center).getDistance()) / d) }
                    ?: 0f) * 9f +
                max(0f, 35f - (bubble?.distance(at) ?: 35f * d) / d) * 4f +
                max(0f, 76f - tip.getDistance()) * 8f +
                tip.getDistance() +
                max(0f, tip.y + 32f) * .39f
        if (value < score) {
            score = value
            best = at
        }
    }
    return best
}

/** The origin belongs to the initial contact. Only the extent adapts to obstructions. */
internal data class OrbitStage(val center: Offset, val radius: Float, val rim: Float)

internal fun OrbitField.aperture(pole: Offset, d: Float): OrbitStage {
    val nearest = slots.minOfOrNull { (it - pole).getDistance() } ?: width
    val edge = minOf(pole.x, width - pole.x, pole.y, height - pole.y)
    // A touch on the outermost pixel naturally cuts the outer rings at the edge.
    // Keep even a full-height bubble interactive instead of suppressing its planet.
    val rim = max(15f * d, edge * .85f)
    val radius = minOf(50f * d, rim, max(15f * d, (nearest - 34f * d) / 1.34f))
    return OrbitStage(pole, radius, rim)
}

// The whole release takes 700–790 ms. The last droplet vanishes before the star departs.
internal const val ORBIT_HANDOFF = .35f

internal fun lensRupture(exit: Float, separationDp: Float, index: Int): Float {
    val delay = (separationDp / 350f).coerceIn(0f, 1f) * .118f + (index * 7 % 5) * .006f
    return ((exit - delay) / .195f).coerceIn(0f, 1f)
}

internal fun orbitHandoff(exit: Float) =
    ((exit - ORBIT_HANDOFF) / (1f - ORBIT_HANDOFF)).coerceIn(0f, 1f)
