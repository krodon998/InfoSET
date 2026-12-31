package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
    onStarOverlap: ((List<Int>) -> Unit)? = null,
    onPhenomenonHit: (eventId: String) -> Unit = {},
    onNebulaHit: (fingerprint: String) -> Unit = {},
    onGestureStart: () -> Unit = {},
    onGestureEnd: () -> Unit = {},
    damped: Boolean = true,
    onStarPress: (starIndex: Int) -> Unit = {},
    onInstrument: (Offset) -> Boolean = { false },
    opticalShift: Offset = Offset.Zero,
    gestureTopPx: Float = 0f,
    gestureBottomPx: Float = Float.MAX_VALUE,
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
    val starPressState = rememberUpdatedState(onStarPress)
    val phenomenaHitState = rememberUpdatedState(onPhenomenonHit)
    val nebulaHitState = rememberUpdatedState(onNebulaHit)
    val gestureStartState = rememberUpdatedState(onGestureStart)
    val gestureEndState = rememberUpdatedState(onGestureEnd)
    val instrument = rememberUpdatedState(onInstrument)
    val sceneOrigin = rememberUpdatedState(opticalShift)
    val touchTop = rememberUpdatedState(gestureTopPx)
    val touchBottom = rememberUpdatedState(gestureBottomPx)
    val runtime = remember(camera, focusedGalaxyId) { GestureRuntime() }
    androidx.compose.runtime.DisposableEffect(runtime) {
        onDispose {
            if (runtime.moving) gestureEndState.value()
            runtime.stop()
            starPressState.value(-1)
        }
    }

    return this
        .pointerInput(runtime) {
            awaitEachGesture {
                // See the second finger before the transform recognizer runs in the Main pass.
                val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (runtime.moving) gestureEndState.value()
                runtime.stop()
                runtime.inAperture = focusedState.value == null || first.position.y in touchTop.value..touchBottom.value
                runtime.twoFinger = false
                runtime.autoEnterTriggered = false
                runtime.alignedTarget = -1
                runtime.dragged = false
                runtime.momentum.begin(first.uptimeMillis)
                val touchSlopSquared = viewConfiguration.touchSlop * viewConfiguration.touchSlop
                var releaseMs: Long
                var cancelled: Boolean
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    releaseMs = event.changes.first().uptimeMillis
                    cancelled = event.changes.any { it.isConsumed }
                    if (event.changes.count { it.pressed } >= 2) {
                        runtime.twoFinger = true
                        runtime.dragged = true
                    }
                    if (!runtime.twoFinger) {
                        event.changes.firstOrNull { it.id == first.id }?.let { change ->
                            if ((change.position - first.position).getDistanceSquared() > touchSlopSquared) {
                                runtime.dragged = true
                            }
                            if (change.pressed && focusedState.value != null && useDamping.value) {
                                val delta = change.position - change.previousPosition
                                runtime.momentum.sample(delta.x, delta.y, change.uptimeMillis)
                            }
                        }
                    }
                } while (event.changes.any { it.pressed })
                val height = size.height.toFloat()
                val coast = runtime.moving && !runtime.twoFinger && !cancelled && useDamping.value &&
                    focusedState.value != null &&
                    runtime.momentum.release(releaseMs, height)
                if (coast) {
                    // Start on the very next frame, including the partial frame after lift-off.
                    val releasedAt = System.nanoTime()
                    runtime.glide = scope.launch {
                        var last = releasedAt
                        while (enabledState.value && useDamping.value) {
                            val now = withFrameNanos { it }
                            if (!useDamping.value) break
                            val dt = (now - last).coerceAtLeast(0L) / 1_000_000f
                            if (!runtime.momentum.advance(camera, dt, height)) break
                            last = now
                        }
                        runtime.moving = false
                        gestureEndState.value()
                    }
                } else if (runtime.moving) {
                    runtime.moving = false
                    gestureEndState.value()
                }
            }
        }
        .pointerInput(runtime) {
            detectTransformGestures { _, pan, gestureZoom, _ ->
                if (!enabledState.value || runtime.autoEnterTriggered || !runtime.inAperture) {
                    return@detectTransformGestures
                }

                if (!runtime.moving) {
                    runtime.dragged = true
                    runtime.moving = true
                    gestureStartState.value()
                }
                val focused = focusedState.value != null
                val previousZoom = camera.zoom
                if (focused) {
                    // Pinch is dolly only. Its centroid and twist must not turn the disk.
                    if (!runtime.twoFinger) {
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
                    )
                }
                camera.zoomBy(gestureZoom)

                if (!focused && runtime.twoFinger) {
                    // Only a deliberate approach held on the same nucleus can enter.
                    // Panning across a nucleus during a pinch must stay in the overview.
                    val aligned = if (pan.getDistance() <= 4f * density) hitIndex.alignedGalaxy(9f * density) else -1
                    if (aligned >= 0 && aligned == runtime.alignedTarget && gestureZoom > 1f &&
                        previousZoom < OVERVIEW_AUTO_ENTER_ZOOM && camera.zoom >= OVERVIEW_AUTO_ENTER_ZOOM
                    ) {
                        runtime.autoEnterTriggered = true
                        zoomEnterState.value(aligned)
                    }
                    runtime.alignedTarget = aligned
                }
            }
        }
        .pointerInput(runtime) {
            detectTapGestures(
                onPress = { point ->
                    if (focusedState.value != null && !runtime.dragged && point.y in touchTop.value..touchBottom.value) {
                        val star = hitIndex.hitStar(point.x, point.y)
                        if (star >= 0) {
                            starPressState.value(star)
                            try {
                                tryAwaitRelease()
                            } finally {
                                starPressState.value(-1)
                            }
                        }
                    }
                },
                onLongPress = { point ->
                    if (!enabledState.value || focusedState.value != null || runtime.dragged) return@detectTapGestures
                    val galaxy = hitIndex.hitGalaxy(point.x, point.y)
                    if (galaxy >= 0) galaxyLongPressState.value(galaxy)
                },
                onTap = { point ->
                    if (!enabledState.value || runtime.dragged) return@detectTapGestures
                    if (focusedState.value == null) {
                        val galaxy = hitIndex.hitGalaxy(point.x, point.y)
                        if (galaxy >= 0) galaxyHitState.value(galaxy)
                        return@detectTapGestures
                    }
                    if (point.y !in touchTop.value..touchBottom.value) return@detectTapGestures
                    if (instrument.value(point)) return@detectTapGestures
                val star = hitIndex.hitStar(point.x, point.y)
                    if (star >= 0) {
                        val overlapping = hitIndex.overlappingStars(star, 11f * density)
                        val show = overlapState.value
                        if (overlapping.size > 1 && show != null) show(overlapping) else starHitState.value(star)
                        return@detectTapGestures
                    }
                    val local = point - sceneOrigin.value
                    phenomenaHitIndex?.hit(local.x, local.y)?.let { eventId ->
                        phenomenaHitState.value(eventId)
                        return@detectTapGestures
                    }
                    nebulaHitIndex?.hit(local.x, local.y)?.let { fingerprint ->
                        nebulaHitState.value(fingerprint)
                        return@detectTapGestures
                    }
                },
            )
        }
}

private class GestureRuntime {
    var glide: Job? = null
    val momentum = OrbitMomentum()
    var moving = false
    var inAperture = true
    var alignedTarget = -1

    fun stop() {
        glide?.cancel()
        glide = null
        moving = false
    }

    @Volatile
    var twoFinger: Boolean = false

    @Volatile
    var autoEnterTriggered: Boolean = false

    @Volatile
    var dragged: Boolean = false
}
