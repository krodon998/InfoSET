package me.rerere.rikkahub.ui.components.ai

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.rerere.rikkahub.service.CompressionEvent
import me.rerere.rikkahub.ui.pages.software.visual.*

/**
 * The list never acquires a new row, viewport or scroll anchor. Keep the editor and title outside
 * both the recording and the distortion. A terminal signal is consumed once per visit.
 */
@Composable
internal fun CompressionTimeline(
    field: GravityField,
    visible: Boolean,
    insets: PaddingValues,
    event: CompressionEvent?,
    composerWidth: Int,
    usage: Float?,
    window: () -> CompressionWindow,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
    reduceMotion: Boolean = false,
    estimatedLoad: Float? = null,
    tokenLabel: String? = null,
    defaultKeep: Int? = null,
    stagedCheckpoint: String? = null,
    preparedCheckpoint: () -> String? = { null },
    routeActive: Boolean = true,
    backgroundLandings: Flow<String> = emptyFlow(),
    viewportSignature: () -> Any? = { null },
    messages: @Composable (PaddingValues) -> Unit,
) {
    val env = Infoset.env
    val still = reduceMotion || env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active || !routeActive
    var consumed by remember(field) { mutableStateOf(event?.takeIf { it.success != null }?.token) }
    val task = event?.takeUnless { it.token == consumed || (visible && it.success != null) }
    val editing = visible && task == null
    LaunchedEffect(field, visible, event?.token, event?.success) {
        if (visible && event?.success != null) consumed = event.token
    }
    val lens = updateTransition(editing, label = "Compression preview")
    val fade =
        lens.animateFloat(
            transitionSpec = { if (still) snap() else if (targetState) tween(225) else tween(275) },
            label = "Lens",
        ) {
            if (it) 1f else 0f
        }
    val active = task != null || lens.currentState || editing || lens.isRunning
    val sources =
        remember(field, task?.token, still) {
            task?.takeIf { !still && it.success != false }?.let { InkRegistry(it.sources) }
        }
    val orbits = remember(field) { CheckpointOrbits() }
    LaunchedEffect(orbits, active) { if (active) orbits.clear() }
    val reading = orbits.selected?.takeUnless { active }
    val page = if ((active || reading != null) && !still) rememberGraphicsLayer() else null
    var origin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val top = insets.calculateTopPadding()
    val bottom = insets.calculateBottomPadding()
    BoxWithConstraints(
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }
    ) {
        val quietBounds = with(density) {
            Rect(0f, top.toPx(), maxWidth.toPx(), (maxHeight - bottom).coerceAtLeast(top).toPx())
        }
        val currentBounds by rememberUpdatedState(quietBounds)
        val occupied by rememberUpdatedState(active || reading != null)
        val viewSignature by rememberUpdatedState(viewportSignature)
        val preparedId by rememberUpdatedState(preparedCheckpoint)
        val seenLandings = remember(field) { linkedSetOf<String>() }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        // StateFlow can conflate stage -> cleared before the next Compose frame.
        // The session publishes prepared *before* the inserted row; read that
        // exact volatile ID synchronously on first composition. Baseline and
        // lifecycle cut-offs exclude historical/offscreen/disabled arrivals.
        var excludedPrepared by remember(field, still) { mutableStateOf(preparedId()) }
        var closedPrepared by remember(field) { mutableStateOf<String?>(null) }
        DisposableEffect(field, lifecycle, still) {
            val observer = LifecycleEventObserver { _, e ->
                if (e == Lifecycle.Event.ON_STOP || e == Lifecycle.Event.ON_RESUME)
                    excludedPrepared = preparedId()
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        val isNewPrepared: (String) -> Boolean = { id ->
            !still && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                id == preparedId() && id != excludedPrepared && id != closedPrepared
        }
        var quietId by remember(field) { mutableStateOf<String?>(null) }
        val drop = remember(field) { Animatable(0f) }
        LaunchedEffect(field, orbits, backgroundLandings, lifecycle, still) {
            if (still) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                backgroundLandings.collectLatest { id ->
                    if (!seenLandings.add(id)) return@collectLatest
                    if (seenLandings.size > 64) seenLandings.remove(seenLandings.first())
                    if (occupied) {
                        closedPrepared = id
                        return@collectLatest
                    }
                    // Room/Paging and Compose measure on separate frames. Arm the exact
                    // persisted row immediately (including its one-line reservation),
                    // then wait a bounded visible-only interval rather than two frames.
                    // Only explicit user movement cancels; its natural layout reflow does not.
                    val viewAtCommit = viewSignature()
                    try {
                        drop.snapTo(0f)
                        quietId = id
                        // Only the real insertion's prepared ID may wait for a delayed
                        // measure. Historical or synthetic unprepared notifications
                        // never acquire a later visible marker.
                        val found = awaitCheckpointLanding(if (preparedId() == id) 720L else 32L,
                            stillValid = { !occupied && viewAtCommit == viewSignature() }) {
                            orbits.landing(id, origin, currentBounds)
                        }
                        if (found == null || occupied || viewAtCommit != viewSignature()) return@collectLatest
                        kotlinx.coroutines.coroutineScope {
                            val watch = launch {
                                snapshotFlow { occupied || viewAtCommit != viewSignature() }.first { it }
                                quietId = null
                                drop.stop()
                            }
                            try { drop.animateTo(1f, tween(620, easing = FastOutSlowInEasing)) }
                            finally { watch.cancel() }
                        }
                    } finally {
                        closedPrepared = id
                        quietId = null
                    }
                }
            }
        }
        CompositionLocalProvider(
            LocalInkRegistry provides sources,
            LocalCheckpointOrbits provides orbits,
            LocalArrivingCheckpoint provides (if (still) null else task?.checkpointId ?: quietId),
            LocalStagedCheckpoint provides stagedCheckpoint?.takeIf(isNewPrepared),
            LocalLiveCheckpointReservation provides isNewPrepared,
            LocalCheckpointStill provides still,
            LocalCheckpointEnabled provides !active,
        ) {
            val behind =
                if (reading == null) Modifier
                else
                    Modifier.clearAndSetSemantics {}
                        .graphicsLayer {
                            val amount = if (still) 1f else window(reading.flight.value, .04f, .44f)
                            alpha = 1f - .41f * amount
                            val blur = 3.25.dp.toPx() * amount
                            if (!still && blur > .01f)
                                renderEffect = BlurEffect(blur, blur, TileMode.Clamp)
                        }
            Box(Modifier.fillMaxSize().then(behind).gravityPage(field, page)) { messages(insets) }
        }
        val mark = quietId
        if (mark != null && !active && reading == null && !still &&
            drop.value > 0f && orbits.landing(mark, origin, quietBounds) != null) {
            val ink = MaterialTheme.colorScheme.onSurfaceVariant
            // No full-screen touch/focus target. The icon joins the visible historical row in
            // place, even when the user is typing or another reply has already appeared below.
            Canvas(Modifier.fillMaxSize().testTag("chat.checkpoint.docking.$mark")) {
                val end = orbits.landing(mark, origin, quietBounds) ?: return@Canvas
                val radius = CheckpointRadius.toPx()
                val travel = minOf(52.dp.toPx(), (end.y - quietBounds.top - radius).coerceAtLeast(0f))
                val f = drop.value
                val start = end - Offset(0f, travel)
                clipRect(quietBounds.left, quietBounds.top, quietBounds.right, quietBounds.bottom) {
                    accretion(orbitPoint(start, end, f), radius * (1.26f - .26f * f),
                        (1f - f) * .65f, 0f, .5f + .5f * f, ink, small = true)
                }
            }
        }
        if (reading != null) {
            key(reading) {
                CheckpointReadingLayer(orbits, reading, origin, top, bottom, still, page)
            }
        }
        if (!active) return@BoxWithConstraints
        val space = (maxHeight - top - bottom).coerceAtLeast(0.dp)
        val gap = minOf(10.dp, space * .055f)
        var fraction by remember(field) { mutableFloatStateOf(0f) }
        var menuHeight by remember(field) { mutableStateOf(92.dp) }
        val free = (space - menuHeight - gap).coerceAtLeast(0.dp)
        val peak = minOf(space * .445f, maxOf(free * .5f, minOf(76.dp, space * .38f)))
        val previewing = task == null
        val midpoint = if (previewing) minOf(peak, free * .5f) else peak
        val automatic = task?.automatic == true
        val baseRadius =
            minOf(maxWidth * .207f, space * .199f, 121.dp, if (previewing) free * .304f else 121.dp) *
                if (automatic) .44f else 1f
        val labels = MaterialTheme.colorScheme
        val keep =
            animateFloatAsState(
                fraction,
                if (still) snap() else InfosetMotion.share(),
                label = "Originals",
            )
        val live = contextMass(usage ?: estimatedLoad, window().count)
        // Insertion of a checkpoint changes the token count before the completion frame.
        // Retain the old mass through the burst, including for very fast or automatic runs.
        val initial = remember(field, task?.token) { live }
        val load =
            animateFloatAsState(
                if (task == null) live else initial,
                if (still) snap() else spring(.97f, 110f),
                label = "Context mass",
            )
        val at = with(density) { Offset(maxWidth.toPx() * .5f, (top + midpoint).toPx()) }
        val radius = with(density) { baseRadius.toPx() }
        val bounds = with(density) { Rect(0f, top.toPx(), maxWidth.toPx(), (top + space).toPx()) }
        GravityLens(
            field,
            task,
            orbits,
            at,
            radius,
            bounds,
            origin,
            Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()),
            sources,
            labels.onSurfaceVariant,
            labels.surface,
            still,
            load,
            keep,
            fade,
            viewportSignature,
            if (editing && radius > 1f)
                Modifier.align(Alignment.TopCenter)
                    .padding(top = top + midpoint - baseRadius * 1.40f)
                    .size(width = baseRadius * 4.4f, height = baseRadius * 2.8f)
            else null,
        ) {
            task?.checkpointId?.let { closedPrepared = it }
            consumed = task?.token
        }
        if (editing && composerWidth > 0 && space > gap) {
            val limit = with(density) { minOf(320.dp, composerWidth.toDp()) }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + gap)) {
                CompressionControls(
                    window(),
                    usage,
                    busy,
                    Modifier.widthIn(max = limit).heightIn(max = space - gap).onSizeChanged {
                        menuHeight = with(density) { it.height.toDp() }
                    },
                    page,
                    origin,
                    { fraction = it },
                    onDismiss,
                    onConfirm,
                    tokenLabel,
                    defaultKeep,
                )
            }
        }
    }
}

private suspend fun awaitCheckpointLanding(limitMs: Long,
    stillValid: () -> Boolean = { true }, locate: () -> Offset?): Offset? {
    var start = -1L
    while (stillValid()) {
        locate()?.let { return it }
        val frame = withFrameNanos { it }
        if (start < 0L) start = frame
        if (frame - start >= limitMs * 1_000_000L) return null
    }
    return null
}

@Composable
private fun GravityLens(
    field: GravityField,
    event: CompressionEvent?,
    orbits: CheckpointOrbits,
    pole: Offset,
    radius: Float,
    bounds: Rect,
    origin: Offset,
    viewport: Size,
    sources: InkRegistry?,
    tint: Color,
    ground: Color,
    still: Boolean,
    load: State<Float>,
    keep: State<Float>,
    fade: State<Float>,
    viewportSignature: () -> Any?,
    handle: Modifier?,
    finished: () -> Unit,
) {
    val center by rememberUpdatedState(pole)
    val screen by rememberUpdatedState(viewport)
    val r by rememberUpdatedState(radius)
    val done by rememberUpdatedState(finished)
    val actualOrbits by rememberUpdatedState(orbits)
    val actualOrigin by rememberUpdatedState(origin)
    val actualBounds by rememberUpdatedState(bounds)
    val currentViewSignature by rememberUpdatedState(viewportSignature)
    val active = event != null
    val outcome = event?.success
    val automatic = event?.automatic == true
    var docking by remember(field, event?.token) { mutableFloatStateOf(0f) }
    var dockAllowed by remember(field, event?.token) { mutableStateOf(false) }
    var beat by
        remember(field, event?.token) { mutableStateOf(gravityBeat(0f, null, 0f, load.value)) }
    var elapsed by remember(field, event?.token) { mutableFloatStateOf(0f) }
    var angle by remember(field) { mutableFloatStateOf(0f) }
    var seconds by remember(field) { mutableFloatStateOf(0f) }
    var longitude by remember(field) { mutableFloatStateOf(0f) }
    var pitch by remember(field) { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var glide by remember { mutableStateOf<Job?>(null) }
    val press =
        animateFloatAsState(
            if (held && !still) 1f else 0f,
            if (still) snap() else if (held) InfosetMotion.press() else InfosetMotion.release(),
            label = "Orbit depth",
        )
    DisposableEffect(field, still, active) {
        onDispose {
            glide?.cancel()
            held = false
            field.well = null
        }
    }
    LaunchedEffect(field, event?.token, outcome, still) {
        if (still) {
            field.well = null
            if (outcome != null) done()
            return@LaunchedEffect
        }
        val base = elapsed
        // A real commit may precede the archive's terminal page/row measure.
        // Do not silently spend the flight interval before the marker exists.
        val commitView = currentViewSignature()
        dockAllowed = outcome == true && event?.checkpointId != null &&
            awaitCheckpointLanding(720L, stillValid = { commitView == currentViewSignature() }) {
                actualOrbits.landing(event.checkpointId, actualOrigin, actualBounds)
            } != null && commitView == currentViewSignature()
        var start = -1L
        var previous = -1L
        val limit =
            when (outcome) {
                true -> RELEASE_SECONDS
                false -> RELAX_SECONDS
                null -> Float.POSITIVE_INFINITY
            }
        while (true) {
            val now = withFrameNanos { it }
            if (start < 0) {
                start = now
                previous = now
            }
            val dt = (now - start) * 1e-9f
            if (dt >= limit) break
            val step = ((now - previous) * 1e-9f).coerceIn(0f, .065f)
            previous = now
            seconds += step
            if (active) elapsed = base + dt
            val frame = gravityBeat(elapsed, outcome, dt, load.value)
            if (outcome == true && event.checkpointId != null) {
                if (commitView != currentViewSignature()) dockAllowed = false
                docking = if (dockAllowed) window(dt, 1.02f, 2.04f) else 0f
            }
            beat = frame
            val speed =
                if (active)
                    1.32f + frame.mass * 1.94f + (1f - frame.core) * 7.9f * (1f - frame.lift)
                else .35f + frame.mass * .37f
            if (!held) angle += step * speed
            val stretch = frame.weight * (if (active) 1f else fade.value.coerceIn(0f, 1f))
            field.well =
                if (stretch > .002f && r > 1f)
                    GravityWell(
                        center - Offset(0f, r * frame.altitude(seconds)),
                        r,
                        stretch,
                        screen,
                    )
                else null
        }
        field.well = null
        done()
    }
    val status =
        when (outcome) {
            null -> "正在压缩历史"
            true -> "已压缩历史"
            false -> ""
        }
    Canvas(
        Modifier.fillMaxSize()
            .graphicsLayer {
                val anchored =
                    dockAllowed && docking > 0f && orbits.landing(event?.checkpointId, origin, bounds) != null
                alpha = if (still || anchored) 1f else if (active) beat.opacity else fade.value.coerceIn(0f, 1f)
            }
            .then(
                if (dockAllowed && docking in 0.01f..0.99f && orbits.landing(event?.checkpointId, origin, bounds) != null)
                    Modifier.testTag("chat.compression.flight.${event?.checkpointId}") else Modifier
            )
            .then(
                if (active)
                    Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = status
                    }
                else Modifier
            )
    ) {
        if (radius <= 1f || bounds.isEmpty) return@Canvas
        val p = if (still) gravityBeat(0f, null, 0f, load.value) else beat
        val at = pole - Offset(0f, radius * p.altitude(if (still) 0f else seconds))
        clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
            val contrast = if (automatic) .065f else if (active) .33f else .17f
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    .20f to ground,
                    .82f to ground,
                    1f to Color.Transparent,
                    startY = bounds.top,
                    endY = bounds.bottom,
                ),
                alpha = contrast * (1f - docking),
            )
            halo(at, radius * (2.14f + 1.56f * p.mass), ground, .95f * (1f - docking))
            if (active && !still && sources != null)
                inkStreams(sources, origin, bounds, at, radius, p.flow, p.mass, p.intake, tint)
            val landing = if (dockAllowed) orbits.landing(event?.checkpointId, origin, bounds) else null
            formStar(
                pole,
                at,
                radius,
                p,
                angle,
                tint,
                longitude,
                pitch,
                keep.value,
                press.value,
                landing,
                docking,
            )
        }
    }
    if (handle != null) {
        Box(
            handle
                .semantics { contentDescription = "拖动黑洞，转动吸积盘" }
                .testTag("chat.compression.lens")
                .pointerInput(still) {
                    val tracker = VelocityTracker()
                    detectDragGestures(
                        onDragStart = {
                            glide?.cancel()
                            tracker.resetTracking()
                            held = true
                        },
                        onDragEnd = {
                            held = false
                            val velocity =
                                (tracker.calculateVelocity().x * 6.2831855f /
                                        size.width.coerceAtLeast(1))
                                    .coerceIn(-8f, 8f)
                            if (!still)
                                glide =
                                    scope.launch {
                                        animate(
                                            longitude,
                                            longitude + velocity * .105f,
                                            velocity,
                                            InfosetMotion.share(.001f),
                                        ) { v, _ ->
                                            longitude = v
                                        }
                                    }
                        },
                        onDragCancel = { held = false },
                    ) { change, delta ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        change.consume()
                        longitude =
                            (longitude + delta.x / size.width.coerceAtLeast(1) * 6.2831855f) %
                                6.2831855f
                        pitch =
                            (pitch + delta.y / size.height.coerceAtLeast(1) * 2f).coerceIn(-1f, 1f)
                    }
                }
        )
    }
}
