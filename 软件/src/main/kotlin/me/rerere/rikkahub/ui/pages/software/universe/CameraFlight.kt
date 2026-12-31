package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

data class CameraPose(
    val yaw: Float,
    val pitch: Float,
    val zoom: Float,
    val targetX: Float,
    val targetY: Float,
    val targetZ: Float,
)

data class CameraFlightSample(
    val pose: CameraPose,
    val finished: Boolean,
    val interrupted: Boolean = false,
)

class CameraFlight(
    val start: CameraPose,
    val end: CameraPose,
    val durationMs: Long = InfosetMotion.LONG.toLong(),
    private val reducedMotion: Boolean = false,
    private val sweep: Float = 0f,
    private val galaxy: Boolean = false,
) {
    private var frozenPose: CameraPose? = null

    fun sample(elapsedMs: Long): CameraFlightSample {
        frozenPose?.let {
            return CameraFlightSample(
                pose = it,
                finished = false,
                interrupted = true,
            )
        }
        if (reducedMotion || durationMs <= 0L) {
            return CameraFlightSample(end, finished = true)
        }
        if (elapsedMs <= 0L) {
            return CameraFlightSample(start, finished = false)
        }
        if (elapsedMs >= durationMs) {
            return CameraFlightSample(end, finished = true)
        }
        val raw = elapsedMs.toFloat() / durationMs.toFloat()
        val eased = if (galaxy) InfosetMotion.Std.transform(raw) else raw * raw * (3f - 2f * raw)
        return CameraFlightSample(
            pose = interpolate(start, end, eased),
            finished = false,
        )
    }

    fun interrupt(elapsedMs: Long): CameraPose {
        frozenPose?.let { return it }
        val pose = sample(elapsedMs).pose
        frozenPose = pose
        return pose
    }

    fun reversed(): CameraFlight =
        CameraFlight(
            start = end,
            end = start,
            durationMs = durationMs,
            reducedMotion = reducedMotion,
            sweep = sweep,
            galaxy = galaxy,
        )

    private fun interpolate(
        from: CameraPose,
        to: CameraPose,
        t: Float,
    ): CameraPose {
        val zoom = if (from.zoom > 0f && to.zoom > 0f) {
            from.zoom * (to.zoom / from.zoom).pow(t)
        } else {
            mix(from.zoom, to.zoom, t)
        }
        // With a long push, linearly moving a world target while magnifying it
        // sends the subject out of the frame first. Interpolate in screen space.
        val aim = when {
            !galaxy || zoom <= 0f -> t
            to.zoom >= from.zoom -> 1f - (1f - t) * from.zoom / zoom
            else -> t * to.zoom / zoom
        }
        return CameraPose(
            // A shallow orbit around the actual nucleus, with zero displacement and
            // velocity at both ends. Reversal traces the same three-dimensional arc.
            yaw = turn(from.yaw, to.yaw, t) + sweep * 4f * t * (1f - t),
            pitch = turn(from.pitch, to.pitch, t) - sweep * 1.6f * t * (1f - t),
            zoom = zoom,
            targetX = mix(from.targetX, to.targetX, aim),
            targetY = mix(from.targetY, to.targetY, aim),
            targetZ = mix(from.targetZ, to.targetZ, aim),
        )
    }

    private fun turn(from: Float, to: Float, t: Float): Float {
        val delta = to - from
        return from + atan2(sin(delta), cos(delta)) * t
    }

    private fun mix(
        from: Float,
        to: Float,
        t: Float,
    ): Float = from + (to - from) * t
}

fun selectZoomGalaxyTarget(
    galaxyIds: Array<String>,
    galaxyX: FloatArray,
    galaxyY: FloatArray,
    galaxyVisible: ByteArray,
    centroidX: Float,
    centroidY: Float,
): Int {
    val count = min(galaxyIds.size, min(galaxyX.size, min(galaxyY.size, galaxyVisible.size)))
    var best = -1
    var bestDistance2 = Float.POSITIVE_INFINITY
    for (index in 0 until count) {
        if (galaxyVisible[index].toInt() == 0) continue
        val dx = galaxyX[index] - centroidX
        val dy = galaxyY[index] - centroidY
        val distance2 = dx * dx + dy * dy
        if (
            distance2 < bestDistance2 ||
            (
                distance2 == bestDistance2 &&
                    (best < 0 || galaxyIds[index] < galaxyIds[best])
                )
        ) {
            best = index
            bestDistance2 = distance2
        }
    }
    return best
}

const val OVERVIEW_AUTO_ENTER_ZOOM = 1.72f

/**
 * Both cameras describe the same patch of sky. Convert scale at the selected nucleus,
 * including the overview's parallax bias, instead of scaling a frozen screen image.
 */
internal class GalaxyLens(
    private val x: Float,
    private val y: Float,
    private val z: Float,
    extent: Float,
    depthBias: Float,
    private val presentation: GalaxyPlane? = null,
) {
    private val ratio = extent / DISC_RADIUS
    private val magnification = magnification(extent, depthBias)

    /** Direct record picks ease towards the visible face. Pinches retain their exact bearing. */
    fun closeUp(overview: CameraPose) = overview.copy(
        zoom = maxOf(1.21f, overview.zoom * magnification),
        targetX = 0f,
        targetY = 0f,
        targetZ = 0f,
    ).let { pose -> if (presentation == null) pose else pose.presentDisc(presentation) }

    fun focused(overview: CameraPose): CameraPose = overview.copy(
        zoom = overview.zoom * magnification,
        targetX = (overview.targetX - x) / ratio,
        targetY = (overview.targetY - y) / ratio,
        targetZ = (overview.targetZ - z) / ratio,
    )

    // Outside the disc, an overview target may be several *local* radii away.
    // Do not project the near plane through the eye during the handoff.
    fun inside(pose: CameraPose): CameraPose {
        val length = kotlin.math.sqrt(
            pose.targetX * pose.targetX + pose.targetY * pose.targetY + pose.targetZ * pose.targetZ
        )
        if (length <= 1.15f) return pose
        val scale = 1.15f / length
        return pose.copy(
            targetX = pose.targetX * scale,
            targetY = pose.targetY * scale,
            targetZ = pose.targetZ * scale,
        )
    }

    fun overview(focused: CameraPose): CameraPose = focused.copy(
        zoom = focused.zoom / magnification,
        targetX = x + focused.targetX * ratio,
        targetY = y + focused.targetY * ratio,
        targetZ = z + focused.targetZ * ratio,
    )

    companion object {
        const val DISC_RADIUS = .96f

        fun magnification(extent: Float, depthBias: Float): Float =
            (extent / DISC_RADIUS) * 2.75f / (2.75f - depthBias)

        fun from(scene: Scene, galaxyId: String, presentRecord: Boolean = true): GalaxyLens? {
            val i = scene.galaxyIds.indexOf(galaxyId)
            if (i < 0 || scene.localDisc || scene.galaxyExtent[i] <= 0f) return null
            return GalaxyLens(
                scene.galaxyWorldX[i],
                scene.galaxyWorldY[i],
                scene.galaxyWorldZ[i],
                scene.galaxyExtent[i],
                scene.galaxyDepthBias[i],
                if (presentRecord) GalaxyPlane(galaxyId) else null,
            )
        }
    }
}
