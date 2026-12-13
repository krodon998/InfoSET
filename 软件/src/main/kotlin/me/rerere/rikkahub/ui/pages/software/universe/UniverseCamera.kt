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
    initialYaw: Float = -0.34f,
    initialPitch: Float = 0.56f,
    initialZoom: Float = 1f,
) {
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
            // The focused disk lies in XZ. Move the near edge with the finger,
            // through either pole, without changing the projection's centre.
            val turn = PI.toFloat() * 2f
            val radiansPerPixel = if (viewportPx > 0f) turn / viewportPx else 1f / 380f
            yaw = (yaw + dragX * radiansPerPixel) % turn
            pitch = (pitch - dragY * radiansPerPixel) % turn
            return
        }
        val orbitX = memoryGalaxyDragComponent(dragX, focused)
        val orbitY = memoryGalaxyDragComponent(dragY, focused)
        yaw =
            memoryYawAfterHorizontalDrag(yaw, orbitX) +
            rotationDegrees * (PI.toFloat() / 180f) * 0.35f
        pitch = memoryPitchAfterVerticalDrag(pitch, orbitY)
    }

    fun zoomBy(factor: Float) {
        zoom = (zoom * factor).coerceIn(0.58f, 2.4f)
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
        zoom = pose.zoom.coerceIn(0.58f, 2.4f)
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
