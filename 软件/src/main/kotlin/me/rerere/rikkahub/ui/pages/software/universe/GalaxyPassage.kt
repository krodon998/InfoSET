package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import kotlin.math.abs

/**
 * Each level has a different population and a different coordinate system. Keep one
 * path per shared atom, indexed in both directions. Reproject against the moving
 * cameras, never a frozen screen position. The hit grid consumes the same positions.
 */
class GalaxyPassage internal constructor(
    internal val previous: Scene,
    internal val incoming: Scene,
    internal val departure: UniverseCamera,
    private val arrival: UniverseCamera,
    internal val economical: Boolean,
) {
    internal var progress by mutableFloatStateOf(0f)
    private var offset = 0f

    internal fun continueReverse(other: GalaxyPassage?) {
        if (other != null && other.incoming === previous &&
            other.previous.sourceVersion == incoming.sourceVersion &&
            other.previous.focusedGalaxyId == incoming.focusedGalaxyId
        ) {
            offset = 1f - other.progress
            progress = offset
        }
    }

    internal fun advance(time: Float) {
        val travel = InfosetMotion.Std.transform(time.coerceIn(0f, 1f))
        progress = offset + (1f - offset) * travel
    }

    private val oldToNew = IntArray(previous.starAtomIds.size) { -1 }
    private val newToOld = IntArray(incoming.starAtomIds.size) { -1 }
    private val point = ProjectionScratch()
    private val trail = FloatArray(32 * 4)
    private var used = 0

    init {
        if (previous.sourceVersion == incoming.sourceVersion) {
            val old = HashMap<String, Int>(previous.starAtomIds.size)
            for (i in previous.starAtomIds.indices) old[previous.starAtomIds[i]] = i
            for (i in incoming.starAtomIds.indices) {
                val j = old[incoming.starAtomIds[i]] ?: continue
                oldToNew[j] = i
                newToOld[i] = j
            }
        }
    }

    internal val opacity: Float
        get() {
            val t = ((progress - .16f) / .68f).coerceIn(0f, 1f)
            return 1f - t * t * (3f - 2f * t)
        }

    internal fun project(scene: Scene, width: Float, height: Float, out: ProjectionBuffer) {
        val entering = scene === incoming
        if (!entering && scene !== previous) return
        if (entering) used = 0
        val f = progress.coerceIn(0f, 1f)
        val t = f * f * (3f - 2f * f)
        if ((entering && t == 1f) || (!entering && t == 0f)) return
        val map = if (entering) newToOld else oldToNew
        val other = if (entering) previous else incoming
        val camera = if (entering) departure else arrival
        val yaw = camera.yaw
        val pitch = camera.pitch
        val zoom = camera.zoom
        val x = camera.targetX
        val y = camera.targetY
        val z = camera.targetZ
        for (i in map.indices) {
            val j = map[i]
            if (j < 0) continue
            UniverseProjection.projectPoint(
                other.starWorldX[j] - x, other.starWorldY[j] - y, other.starWorldZ[j] - z,
                width, height, yaw, pitch, zoom, point, other.starDepthBias[j]
            )
            val ax = if (entering) point.x else out.starX[i]
            val ay = if (entering) point.y else out.starY[i]
            val bx = if (entering) out.starX[i] else point.x
            val by = if (entering) out.starY[i] else point.y
            val dx = bx - ax
            val dy = by - ay
            if (!dx.isFinite() || !dy.isFinite()) continue
            val px = ax + dx * t
            val py = ay + dy * t
            out.starX[i] = px
            out.starY[i] = py
            val r = out.starRadius[i] * 5f
            val visible = px >= -r && px <= width + r && py >= -r && py <= height + r
            out.starVisible[i] = if (visible) 1 else 0
            if (entering && visible && !economical && used < trail.size && abs(dx) + abs(dy) > 10f) {
                val length = minOf(.085f, .04f * minOf(width, height) / (abs(dx) + abs(dy)))
                trail[used++] = px - dx * length
                trail[used++] = py - dy * length
                trail[used++] = px
                trail[used++] = py
            }
        }
    }

    internal inline fun forEachTrail(draw: (Float, Float, Float, Float, Float) -> Unit) {
        val intensity = 4f * progress * (1f - progress)
        var i = 0
        while (i < used) {
            draw(trail[i], trail[i + 1], trail[i + 2], trail[i + 3], intensity)
            i += 4
        }
    }
}
