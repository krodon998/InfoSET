package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaHitIndex
import kotlin.math.abs
import kotlin.math.exp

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
    onStarOverlap: ((List<Int>) -> Unit)? = null,
    onPhenomenonHit: (eventId: String) -> Unit = {},
    onNebulaHit: (fingerprint: String) -> Unit = {},
    onGestureStart: () -> Unit = {},
    onGestureEnd: () -> Unit = {},
    damped: Boolean = true,
): Modifier {
    if (!enabled) return this
    val scope = rememberCoroutineScope()
    val useDamping = rememberUpdatedState(damped)
    val focusedState = rememberUpdatedState(focusedGalaxyId)
    val enabledState = rememberUpdatedState(enabled)
    val viewportState = rememberUpdatedState(viewportMinPx)
    val galaxyHitState = rememberUpdatedState(onGalaxyHit)
    val galaxyLongPressState = rememberUpdatedState(onGalaxyLongPress)
    val zoomEnterState = rememberUpdatedState(onZoomEnterGalaxy)
    val overlapState = rememberUpdatedState(onStarOverlap)
    val starHitState = rememberUpdatedState(onStarHit)
    val phenomenaHitState = rememberUpdatedState(onPhenomenonHit)
    val nebulaHitState = rememberUpdatedState(onNebulaHit)
    val gestureStartState = rememberUpdatedState(onGestureStart)
    val gestureEndState = rememberUpdatedState(onGestureEnd)
    val runtime = remember(camera) { GestureRuntime() }
    androidx.compose.runtime.DisposableEffect(camera, focusedGalaxyId, damped) {
        onDispose {
            if (runtime.glide?.isActive == true) gestureEndState.value()
            runtime.stop()
        }
    }

    return this
        .pointerInput(camera, focusedGalaxyId) {
            awaitEachGesture {
                val first = awaitFirstDown(requireUnconsumed = false)
                if (runtime.glide?.isActive == true) gestureEndState.value()
                runtime.stop()
                runtime.twoFinger = false
                runtime.autoEnterTriggered = false
                runtime.dragged = false
                val startX = first.position.x
                val startY = first.position.y
                val touchSlopSquared = viewConfiguration.touchSlop * viewConfiguration.touchSlop
                var started = false
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } >= 2) {
                        runtime.twoFinger = true
                        runtime.dragged = true
                        runtime.stop()
                    }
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
                    if (runtime.dragged && !started) {
                        started = true
                        gestureStartState.value()
                    }
                } while (event.changes.any { it.pressed })
                val coast = !runtime.twoFinger && runtime.dragged && useDamping.value &&
                    focusedState.value != null && android.os.SystemClock.uptimeMillis() - runtime.lastDrag < 85L
                runtime.twoFinger = false
                if (coast && abs(runtime.dx) + abs(runtime.dy) > .5f) {
                    val height = size.height.toFloat()
                    runtime.glide = scope.launch {
                        var last = withFrameNanos { it }
                        var remaining = 1f
                        while (remaining > .012f && enabledState.value) {
                            val now = withFrameNanos { it }
                            val decay = exp(-(now - last).toFloat() / 86_000_000f)
                            val step = remaining * (1f - decay)
                            camera.orbit(runtime.dx * step, runtime.dy * step, true, viewportPx = height)
                            remaining *= decay
                            last = now
                        }
                        gestureEndState.value()
                    }
                } else if (started) {
                    gestureEndState.value()
                }
            }
        }
        .pointerInput(camera, focusedGalaxyId) {
            detectTransformGestures { _, pan, gestureZoom, rotation ->
                if (!enabledState.value || runtime.autoEnterTriggered) {
                    return@detectTransformGestures
                }

                val focused = focusedState.value != null
                val previousZoom = camera.zoom
                if (focused) {
                    // Pinch is dolly only. Its centroid and twist must not turn the disk.
                    if (!runtime.twoFinger) {
                        val now = android.os.SystemClock.uptimeMillis()
                        val dt = (now - runtime.lastDrag).coerceIn(8L, 48L).toFloat()
                        runtime.lastDrag = now
                        val limit = size.height * .08f
                        runtime.dx = (runtime.dx * .45f + pan.x * 32f / dt).coerceIn(-limit, limit)
                        runtime.dy = (runtime.dy * .45f + pan.y * 32f / dt).coerceIn(-limit, limit)
                        camera.orbit(pan.x, pan.y, true, viewportPx = size.height.toFloat())
                    }
                } else if (runtime.twoFinger) {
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
                    runtime.twoFinger &&
                    previousZoom < OVERVIEW_AUTO_ENTER_ZOOM &&
                    camera.zoom >= OVERVIEW_AUTO_ENTER_ZOOM
                ) {
                    val galaxy = if (pan.getDistance() <= 4f * density) hitIndex.alignedGalaxy(9f * density) else -1
                    if (galaxy >= 0) {
                        runtime.autoEnterTriggered = true
                        zoomEnterState.value(galaxy)
                    }
                }
            }
        }
        .pointerInput(camera, focusedGalaxyId) {
            detectTapGestures(
                onLongPress = { point ->
                    if (!enabledState.value || focusedState.value != null) return@detectTapGestures
                    val galaxy = hitIndex.hitGalaxy(point.x, point.y)
                    if (galaxy >= 0) galaxyLongPressState.value(galaxy)
                },
                onTap = { point ->
                    if (!enabledState.value || runtime.dragged) return@detectTapGestures
                    val star = hitIndex.hitStar(point.x, point.y)
                    if (focusedState.value != null && star >= 0) {
                        val overlapping = hitIndex.overlappingStars(star, 11f * density)
                        val show = overlapState.value
                        if (overlapping.size > 1 && show != null) show(overlapping) else starHitState.value(star)
                        return@detectTapGestures
                    }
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
                    if (star >= 0) starHitState.value(star)
                },
            )
        }
}

private class GestureRuntime {
    var glide: Job? = null
    var lastDrag = 0L
    var dx = 0f
    var dy = 0f

    fun stop() {
        glide?.cancel()
        glide = null
        lastDrag = 0L
        dx = 0f
        dy = 0f
    }

    @Volatile
    var twoFinger: Boolean = false

    @Volatile
    var autoEnterTriggered: Boolean = false

    @Volatile
    var dragged: Boolean = false
}
