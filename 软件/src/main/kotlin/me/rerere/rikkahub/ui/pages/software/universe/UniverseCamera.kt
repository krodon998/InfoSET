package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import me.rerere.rikkahub.ui.pages.software.memoryGalaxyDragComponent
import me.rerere.rikkahub.ui.pages.software.memoryPitchAfterVerticalDrag
import me.rerere.rikkahub.ui.pages.software.memoryYawAfterHorizontalDrag
import kotlin.math.PI

@Stable
class UniverseCamera(
    initialYaw: Float = SKY_YAW,
    initialPitch: Float = SKY_PITCH,
    initialZoom: Float = 1f,
) {
    internal val sky = SkyBearing(initialYaw, initialPitch)

    var yaw by mutableFloatStateOf(initialYaw)
        private set
    var pitch by mutableFloatStateOf(initialPitch)
        private set
    var zoom by mutableFloatStateOf(initialZoom)
        private set
    var targetX by mutableFloatStateOf(0f)
        private set
    var targetY by mutableFloatStateOf(0f)
        private set
    var targetZ by mutableFloatStateOf(0f)
        private set

    fun orbit(
        dragX: Float,
        dragY: Float,
        focused: Boolean,
        rotationDegrees: Float = 0f,
        viewportPx: Float = 0f,
    ) {
        if (focused) {
            // Move the near edge with the finger,
            // through either pole, without changing the projection's centre.
            val turn = PI.toFloat() * 2f
            val radiansPerPixel = if (viewportPx > 0f) turn / viewportPx else 1f / 380f
            sky.turn(dragX * radiansPerPixel * .21f, dragY * radiansPerPixel * .21f)
            yaw = (yaw + dragX * radiansPerPixel) % turn
            pitch = (pitch - dragY * radiansPerPixel) % turn
            return
        }
        val orbitX = memoryGalaxyDragComponent(dragX, focused)
        val orbitY = memoryGalaxyDragComponent(dragY, focused)
        sky.turn(orbitX * (.34f / 360f), orbitY * (.34f / 420f))
        yaw =
            memoryYawAfterHorizontalDrag(yaw, orbitX) +
            rotationDegrees * (PI.toFloat() / 180f) * 0.35f
        pitch = memoryPitchAfterVerticalDrag(pitch, orbitY)
    }

    fun zoomBy(factor: Float) {
        // Stopping an approach on a small disc can leave the lens temporarily below
        // the manual limit. A touch must never snap that disc up to the minimum.
        zoom = (zoom * factor).coerceIn(minOf(zoom, .58f), maxOf(zoom, 2.4f))
    }

    internal fun shiftBearing(dx: Float, dy: Float, focused: Boolean) {
        val factor = if (focused) .21f else -.34f
        sky.turn(dx * factor, -dy * factor)
        yaw += dx
        pitch += dy
    }

    fun ambientRotate(deltaSeconds: Float) {
        if (deltaSeconds <= 0f) return
        val fullTurn = 2f * PI.toFloat()
        yaw += AmbientRotationPolicy.radiansForSeconds(deltaSeconds)
        if (yaw > PI.toFloat()) yaw -= fullTurn
    }

    fun panOverview(
        panX: Float,
        panY: Float,
        viewportMinPx: Float,
    ) {
        if (viewportMinPx <= 0f) return
        val worldPerPx = 1f / (viewportMinPx * 0.43f * zoom.coerceAtLeast(0.58f))
        sky.turn(panX * .12f / viewportMinPx, panY * .12f / viewportMinPx)
        // Convert screen-space pan through the inverse camera rotation, including after orbit.
        val dx = panX * worldPerPx
        val dy = panY * worldPerPx
        val cy = kotlin.math.cos(yaw)
        val sy = kotlin.math.sin(yaw)
        val dz = -dy * kotlin.math.sin(pitch)
        targetX -= dx * cy - dz * sy
        targetY -= dy * kotlin.math.cos(pitch)
        targetZ -= dx * sy + dz * cy
    }

    fun pose(): CameraPose =
        CameraPose(
            yaw = yaw,
            pitch = pitch,
            zoom = zoom,
            targetX = targetX,
            targetY = targetY,
            targetZ = targetZ,
        )

    fun applyPose(pose: CameraPose) {
        yaw = pose.yaw
        pitch = pose.pitch
        zoom = pose.zoom.coerceIn(.05f, 20f)
        targetX = pose.targetX
        targetY = pose.targetY
        targetZ = pose.targetZ
    }

    fun target(
        x: Float,
        y: Float,
        z: Float,
    ) {
        targetX = x
        targetY = y
        targetZ = z
    }

    fun resetTarget() {
        target(0f, 0f, 0f)
    }
}

@Composable
fun rememberUniverseCamera(key: Any? = Unit): UniverseCamera =
    remember(key) { UniverseCamera() }

/**
 * The tracker lives with the pointer handler, not with a frame. A time-based low pass gives
 * the same velocity for a stroke reported at 60 or 120 Hz. The exponential after release is
 * integrated analytically, so a late display frame does not lengthen the turn.
 */
internal class OrbitMomentum {
    private var lastSampleMs = 0L
    private var velocityX = 0f
    private var velocityY = 0f
    private var remaining = 0f
    private var travelX = 0f
    private var travelY = 0f

    fun begin(timeMs: Long) {
        lastSampleMs = timeMs
        velocityX = 0f
        velocityY = 0f
        remaining = 0f
    }

    fun sample(dx: Float, dy: Float, timeMs: Long) {
        val dt = (timeMs - lastSampleMs).toFloat()
        if (dt <= 0f || (dx == 0f && dy == 0f)) return
        lastSampleMs = timeMs
        val weight = 1f - kotlin.math.exp(-dt / 28f)
        velocityX += weight * (dx / dt - velocityX)
        velocityY += weight * (dy / dt - velocityY)
    }

    fun release(timeMs: Long, viewportPx: Float): Boolean {
        remaining = 0f
        val pause = timeMs - lastSampleMs
        if (viewportPx <= 0f || pause !in 0L..80L) return false
        val speed = kotlin.math.hypot(velocityX, velocityY)
        if (!speed.isFinite() || speed <= 0f) return false
        // A held finger brakes the disc. Limit the whole vector, keeping diagonal flicks circular.
        val brake = kotlin.math.exp(-(pause - 16L).coerceAtLeast(0L).toFloat() / 20f)
        val distance = minOf(speed * DECAY_MS, viewportPx * .12f) * brake
        if (distance < viewportPx * .002f) return false
        travelX = velocityX * (distance / speed)
        travelY = velocityY * (distance / speed)
        remaining = 1f
        return true
    }

    fun advance(camera: UniverseCamera, dtMs: Float, viewportPx: Float): Boolean {
        if (remaining == 0f) return false
        val next = remaining * kotlin.math.exp(-dtMs.coerceAtLeast(0f) / DECAY_MS)
        val step = remaining - next
        camera.orbit(travelX * step, travelY * step, focused = true, viewportPx = viewportPx)
        remaining = if (next < .005f) 0f else next
        return remaining > 0f
    }

    private companion object {
        const val DECAY_MS = 102f
    }
}
