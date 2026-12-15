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
    messages: @Composable (PaddingValues) -> Unit,
) {
    val env = Infoset.env
    val still = reduceMotion || env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active
    var consumed by remember(field) { mutableStateOf(event?.takeIf { it.success != null }?.token) }
    val task = event?.takeUnless { it.token == consumed || (visible && it.success != null) }
    val editing = visible && task == null
    LaunchedEffect(field, visible, event?.token, event?.success) {
        if (visible && event?.success != null) consumed = event.token
    }
    val lens = updateTransition(editing, label = "Compression preview")
    val fade =
        lens.animateFloat(
            transitionSpec = { if (still) snap() else if (targetState) tween(160) else tween(275) },
            label = "Lens",
        ) {
            if (it) 1f else 0f
        }
    val active = task != null || lens.currentState || editing
    val sources =
        remember(field, task?.token, still) {
            task?.takeIf { !still && it.success == null }?.let { InkRegistry(it.sources) }
        }
    val page = if (active && !still) rememberGraphicsLayer() else null
    var origin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val top = insets.calculateTopPadding()
    val bottom = insets.calculateBottomPadding()
    BoxWithConstraints(
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }
    ) {
        CompositionLocalProvider(LocalInkRegistry provides sources) {
            Box(Modifier.fillMaxSize().gravityPage(field, page)) { messages(insets) }
        }
        if (!active) return@BoxWithConstraints
        val space = (maxHeight - top - bottom).coerceAtLeast(0.dp)
        val gap = minOf(10.dp, space * .055f)
        var fraction by remember(field) { mutableFloatStateOf(0f) }
        var menuHeight by remember(field) { mutableStateOf(92.dp) }
        val free = (space - menuHeight - gap).coerceAtLeast(0.dp)
        val peak = minOf(space * .445f, maxOf(free * .5f, minOf(76.dp, space * .38f)))
        val midpoint = if (editing) minOf(peak, free * .5f) else peak
        val r =
            minOf(maxWidth * .217f, space * .205f, 121.dp, if (editing) free * .316f else 121.dp)
        val sheets = rememberPearl(still, false)
        val tint = MaterialTheme.colorScheme.onSurfaceVariant
        val ground = MaterialTheme.colorScheme.surface
        val keep by
            animateFloatAsState(
                fraction,
                if (still) snap() else InfosetMotion.share(),
                label = "Originals",
            )
        val at = with(density) { Offset(maxWidth.toPx() * .5f, (top + midpoint).toPx()) }
        val radius = with(density) { r.toPx() }
        val bounds = with(density) { Rect(0f, top.toPx(), maxWidth.toPx(), (top + space).toPx()) }
        if ((editing || lens.currentState) && r > 1.dp) {
            val scale = remember { Animatable(if (still) 1f else .58f) }
            LaunchedEffect(still) {
                if (still) scale.snapTo(1f) else scale.animateTo(1f, InfosetMotion.share())
            }
            OrbitHandle(
                Modifier.align(Alignment.TopCenter)
                    .padding(top = top + midpoint - r * 1.28f)
                    .size(width = r * 4.26f, height = r * 2.56f)
                    .graphicsLayer { alpha = fade.value },
                radius,
                scale,
                still,
                keep,
                sheets,
                tint,
                ground,
            )
        }
        if (task != null) {
            key(field, task.token) {
                Collapse(
                    task,
                    field,
                    at,
                    radius,
                    bounds,
                    origin,
                    Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()),
                    sources,
                    sheets,
                    tint,
                    ground,
                    still,
                ) {
                    consumed = task.token
                }
            }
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
                )
            }
        }
    }
}

@Composable
private fun Collapse(
    event: CompressionEvent,
    field: GravityField,
    pole: Offset,
    radius: Float,
    bounds: Rect,
    origin: Offset,
    viewport: Size,
    sources: InkRegistry?,
    sheets: List<ImageBitmap>,
    tint: Color,
    ground: Color,
    still: Boolean,
    finished: () -> Unit,
) {
    val center by rememberUpdatedState(pole)
    val r by rememberUpdatedState(radius)
    val screen by rememberUpdatedState(viewport)
    var elapsed by remember { mutableFloatStateOf(0f) }
    var beat by remember { mutableStateOf(gravityBeat(0f, null, 0f)) }
    val outcome = event.success
    DisposableEffect(field) { onDispose { field.well = null } }
    LaunchedEffect(outcome, still) {
        if (still) {
            field.well = null
            if (outcome != null) finished()
            return@LaunchedEffect
        }
        val base = elapsed
        var start = -1L
        val limit =
            when (outcome) {
                true -> RELEASE_SECONDS
                false -> RELAX_SECONDS
                null -> Float.POSITIVE_INFINITY
            }
        while (true) {
            val now = withFrameNanos { it }
            if (start < 0) start = now
            val dt = (now - start) * 1e-9f
            if (dt >= limit) break
            elapsed = base + dt
            beat = gravityBeat(elapsed, outcome, dt)
            field.well =
                if (beat.weight > .001f && r > 1f)
                    GravityWell(center + Offset(0f, .34f * r * beat.weight), r, beat.weight, screen)
                else null
        }
        field.well = null
        finished()
    }
    val status =
        when (outcome) {
            null -> "正在压缩历史"
            true -> "已压缩历史"
            false -> ""
        }
    Canvas(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = if (still) 1f else beat.opacity * window(elapsed, 0f, .21f) }
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = status
            }
    ) {
        if (radius <= 1f || bounds.isEmpty) return@Canvas
        val p = beat
        val at =
            pole +
                Offset(
                    0f,
                    radius *
                        (.34f * p.weight - .66f * p.lift + .039f * sin(elapsed * 3.8f) * p.lift),
                )
        clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    .20f to ground,
                    .82f to ground,
                    1f to Color.Transparent,
                    startY = bounds.top,
                    endY = bounds.bottom,
                ),
                alpha = .31f,
            )
            halo(at, radius * 3.85f, ground, .96f)
            if (!still && sources != null)
                inkStreams(sources, origin, bounds, at, radius, p.flow, p.mass, p.intake, tint)
            formStar(at, radius, p, elapsed, sheets, tint, still)
        }
    }
}

@Composable
private fun OrbitHandle(
    modifier: Modifier,
    r: Float,
    scale: Animatable<Float, AnimationVector1D>,
    still: Boolean,
    keep: Float,
    sheets: List<ImageBitmap>,
    tint: Color,
    ground: Color,
) {
    var longitude by remember { mutableFloatStateOf(0f) }
    var pitch by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var glide by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(still) {
        onDispose {
            glide?.cancel()
            held = false
        }
    }
    val drag by
        animateFloatAsState(
            if (held) 1f else 0f,
            when {
                still -> snap()
                held -> InfosetMotion.press()
                else -> InfosetMotion.release()
            },
            label = "Lens depth",
        )

    val clock = rememberAmbientSeconds(paused = still || held)
    Canvas(
        modifier
            .semantics { contentDescription = "拖动行星，转动星环" }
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
                    pitch = (pitch + delta.y / size.height.coerceAtLeast(1) * 2f).coerceIn(-1f, 1f)
                }
            }
    ) {
        halo(center, r * 2.8f, ground, .96f)
        val phase = pearlPhase(clock.value, longitude, pitch, drag, still)
        planetAt(
            center,
            r * scale.value,
            phase.copy(
                bind = phase.bind * .33f,
                light = 0f,
                wave = 0f,
                radius = 1f + .024f * sin(phase.angle) + .05f * drag,
            ),
            keep,
            sheets,
            tint,
        )
    }
}
