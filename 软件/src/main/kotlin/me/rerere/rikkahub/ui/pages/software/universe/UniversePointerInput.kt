package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput

@Composable
fun Modifier.universePointerInput(
    camera: UniverseCamera,
    hitIndex: HitIndex,
    focusedGalaxyId: String?,
    enabled: Boolean,
    onGalaxyHit: (galaxyIndex: Int) -> Unit,
    onStarHit: (starIndex: Int) -> Unit,
): Modifier {
    val focusedState = rememberUpdatedState(focusedGalaxyId)
    val enabledState = rememberUpdatedState(enabled)
    val galaxyHitState = rememberUpdatedState(onGalaxyHit)
    val starHitState = rememberUpdatedState(onStarHit)

    return this
        .pointerInput(Unit) {
            detectTransformGestures { _, pan, gestureZoom, rotation ->
                if (!enabledState.value) return@detectTransformGestures
                camera.orbit(
                    dragX = pan.x,
                    dragY = pan.y,
                    focused = focusedState.value != null,
                    rotationDegrees = rotation,
                )
                camera.zoomBy(gestureZoom)
            }
        }
        .pointerInput(Unit) {
            detectTapGestures { point ->
                if (!enabledState.value) return@detectTapGestures
                if (focusedState.value == null) {
                    val galaxy = hitIndex.hitGalaxy(point.x, point.y)
                    if (galaxy >= 0) {
                        galaxyHitState.value(galaxy)
                        return@detectTapGestures
                    }
                }
                val star = hitIndex.hitStar(point.x, point.y)
                if (star >= 0) starHitState.value(star)
            }
        }
}
