package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaHitIndex

@Composable
fun Modifier.universePointerInput(
    camera: UniverseCamera,
    hitIndex: HitIndex,
    phenomenaHitIndex: PhenomenaHitIndex? = null,
    nebulaHitIndex: NebulaHitIndex? = null,
    focusedGalaxyId: String?,
    enabled: Boolean,
    viewportMinPx: Float,
    onGalaxyHit: (galaxyIndex: Int) -> Unit,
    onGalaxyLongPress: (galaxyIndex: Int) -> Unit = {},
    onZoomEnterGalaxy: (galaxyIndex: Int) -> Unit = onGalaxyHit,
    onStarHit: (starIndex: Int) -> Unit,
    onPhenomenonHit: (eventId: String) -> Unit = {},
    onNebulaHit: (fingerprint: String) -> Unit = {},
    onGestureStart: () -> Unit = {},
    onGestureEnd: () -> Unit = {},
): Modifier {
    val focusedState = rememberUpdatedState(focusedGalaxyId)
    val enabledState = rememberUpdatedState(enabled)
    val viewportState = rememberUpdatedState(viewportMinPx)
    val galaxyHitState = rememberUpdatedState(onGalaxyHit)
    val galaxyLongPressState = rememberUpdatedState(onGalaxyLongPress)
    val zoomEnterState = rememberUpdatedState(onZoomEnterGalaxy)
    val starHitState = rememberUpdatedState(onStarHit)
    val phenomenaHitState = rememberUpdatedState(onPhenomenonHit)
    val nebulaHitState = rememberUpdatedState(onNebulaHit)
    val gestureStartState = rememberUpdatedState(onGestureStart)
    val gestureEndState = rememberUpdatedState(onGestureEnd)
    val runtime = remember { GestureRuntime() }

    return this
        .pointerInput(Unit) {
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false)
                runtime.twoFinger = false
                runtime.autoEnterTriggered = false
                runtime.dragged = false
                val startX = first.position.x
                val startY = first.position.y
                val touchSlopSquared = viewConfiguration.touchSlop * viewConfiguration.touchSlop
                gestureStartState.value()
                do {
                    val event = awaitPointerEvent()
                    runtime.twoFinger = event.changes.count { it.pressed } >= 2
                    if (!runtime.dragged) {
                        event.changes
                            .firstOrNull { it.id == first.id }
                            ?.let { change ->
                                val dx = change.position.x - startX
                                val dy = change.position.y - startY
                                if (dx * dx + dy * dy > touchSlopSquared) {
                                    runtime.dragged = true
                                }
                            }
                    }
                } while (event.changes.any { it.pressed })
                runtime.twoFinger = false
                gestureEndState.value()
            }
        }
        .pointerInput(Unit) {
            detectTransformGestures { centroid, pan, gestureZoom, rotation ->
                if (!enabledState.value || runtime.autoEnterTriggered) {
                    return@detectTransformGestures
                }

                val focused = focusedState.value != null
                val previousZoom = camera.zoom
                if (!focused && runtime.twoFinger) {
                    camera.panOverview(
                        panX = pan.x,
                        panY = pan.y,
                        viewportMinPx = viewportState.value,
                    )
                } else {
                    camera.orbit(
                        dragX = pan.x,
                        dragY = pan.y,
                        focused = focused,
                        rotationDegrees = rotation,
                    )
                }
                camera.zoomBy(gestureZoom)

                if (
                    !focused &&
                    gestureZoom > 1f &&
                    previousZoom < OVERVIEW_AUTO_ENTER_ZOOM &&
                    camera.zoom >= OVERVIEW_AUTO_ENTER_ZOOM
                ) {
                    val galaxy = hitIndex.nearestGalaxy(centroid.x, centroid.y)
                    if (galaxy >= 0) {
                        runtime.autoEnterTriggered = true
                        zoomEnterState.value(galaxy)
                    }
                }
            }
        }
        .pointerInput(Unit) {
            detectTapGestures(
                onLongPress = { point ->
                    if (!enabledState.value || focusedState.value != null) return@detectTapGestures
                    val galaxy = hitIndex.hitGalaxy(point.x, point.y)
                    if (galaxy >= 0) galaxyLongPressState.value(galaxy)
                },
                onTap = { point ->
                    if (!enabledState.value || runtime.dragged) return@detectTapGestures
                    phenomenaHitIndex?.hit(point.x, point.y)?.let { eventId ->
                        phenomenaHitState.value(eventId)
                        return@detectTapGestures
                    }
                    nebulaHitIndex?.hit(point.x, point.y)?.let { fingerprint ->
                        nebulaHitState.value(fingerprint)
                        return@detectTapGestures
                    }
                    if (focusedState.value == null) {
                        val galaxy = hitIndex.hitGalaxy(point.x, point.y)
                        if (galaxy >= 0) {
                            galaxyHitState.value(galaxy)
                            return@detectTapGestures
                        }
                    }
                    val star = hitIndex.hitStar(point.x, point.y)
                    if (star >= 0) starHitState.value(star)
                },
            )
        }
}

private class GestureRuntime {
    @Volatile
    var twoFinger: Boolean = false

    @Volatile
    var autoEnterTriggered: Boolean = false

    @Volatile
    var dragged: Boolean = false
}
