package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import kotlin.math.min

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
        val eased = raw * raw * (3f - 2f * raw)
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
        )

    private fun interpolate(
        from: CameraPose,
        to: CameraPose,
        t: Float,
    ): CameraPose =
        CameraPose(
            yaw = mix(from.yaw, to.yaw, t),
            pitch = mix(from.pitch, to.pitch, t),
            zoom = mix(from.zoom, to.zoom, t),
            targetX = mix(from.targetX, to.targetX, t),
            targetY = mix(from.targetY, to.targetY, t),
            targetZ = mix(from.targetZ, to.targetZ, t),
        )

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
