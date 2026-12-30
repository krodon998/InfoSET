package me.rerere.rikkahub.ui.components.ai

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import kotlin.math.*
import me.rerere.rikkahub.ui.pages.software.visual.*

/** Only laid-out summary markers register. Their coordinates belong to one chat page. */
internal class CheckpointAnchor(
    val id: String,
    val label: String,
    val content: State<@Composable (() -> Unit) -> Unit>,
) {
    var position by mutableStateOf(Offset.Unspecified)
    var slotHeight by mutableFloatStateOf(0f)
    val flight = Animatable(0f)
}

internal class CheckpointOrbits {
    val anchors = mutableStateMapOf<String, CheckpointAnchor>()
    // A lazy row can be disposed/recreated during paging, even during its own
    // short landing. Its first reservation is the only one that may grow.
    private val reservations = linkedSetOf<String>()
    fun claimReservation(id: String): Boolean {
        val fresh = reservations.add(id)
        if (reservations.size > 64) reservations.remove(reservations.first())
        return fresh
    }
    var selected by mutableStateOf<CheckpointAnchor?>(null)
    var expanded by mutableStateOf(false)

    fun clear() {
        expanded = false
        selected = null
    }

    fun detach(anchor: CheckpointAnchor) {
        if (anchors[anchor.id] === anchor) anchors.remove(anchor.id)
        if (selected === anchor) clear()
    }

    fun landing(id: String?, origin: Offset, viewport: Rect): Offset? =
        id?.let { anchors[it] }
            ?.takeIf { it.slotHeight >= 2f }
            ?.position
            ?.takeIf { it.isSpecified }
            ?.minus(origin)
            ?.takeIf(viewport::contains)
}

internal val LocalCheckpointOrbits = staticCompositionLocalOf<CheckpointOrbits?> { null }
internal val LocalCheckpointEnabled = compositionLocalOf { true }
internal val LocalArrivingCheckpoint = compositionLocalOf<String?> { null }
internal val LocalStagedCheckpoint = compositionLocalOf<String?> { null }
internal val LocalLiveCheckpointReservation = compositionLocalOf<(String) -> Boolean> { { false } }
internal val LocalCheckpointStill = compositionLocalOf { false }
internal val CheckpointRadius = 10.dp

/** The same dark seed is used for a parked summary, an overview jump and an in-flight hand-off. */
@Composable
internal fun CheckpointGlyph(modifier: Modifier, guide: Boolean = false, hidden: Boolean = false) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier) {
        if (guide && size.width > 100.dp.toPx()) {
            val gap = 35.dp.toPx()
            for (sign in listOf(-1f, 1f)) {
                val start = center + Offset(gap * sign, 0f)
                val end = center + Offset(min(center.x, 108.dp.toPx()) * sign, 0f)
                drawLine(
                    Brush.linearGradient(listOf(ink.copy(.37f), Color.Transparent), start, end),
                    start,
                    end,
                    .68.dp.toPx(),
                )
                drawCircle(ink, 1.1.dp.toPx(), start, .5f)
            }
        }
        if (!hidden) {
            val r = minOf(CheckpointRadius.toPx(), size.width * .22f, size.height * .37f)
            accretion(center, r, 0f, 0f, 1f, ink, small = true)
        }
    }
}

/** One normally sized chat row, not a separate card. A newly committed exact row
 * reserves and springs open once; historical rows are already settled. */
@Composable
internal fun CheckpointMarker(
    id: String,
    label: String,
    modifier: Modifier = Modifier,
    onMultiSelect: () -> Unit,
    normalRowHeight: Dp = Dp.Unspecified,
    content: @Composable (() -> Unit) -> Unit,
) {
    val host = LocalCheckpointOrbits.current
    val current = rememberUpdatedState(content)
    val anchor = remember(host, id, label) { CheckpointAnchor(id, label, current) }
    DisposableEffect(host, anchor) {
        host?.anchors?.set(id, anchor)
        onDispose { host?.detach(anchor) }
    }
    val arriving = LocalArrivingCheckpoint.current == id
    val staging = !arriving && (LocalStagedCheckpoint.current == id ||
        LocalLiveCheckpointReservation.current(id))
    val still = LocalCheckpointStill.current
    val moving = host?.selected === anchor || arriving || staging
    val textStyle = MaterialTheme.typography.bodyLarge
    val rowHeight = if (normalRowHeight != Dp.Unspecified) normalRowHeight else with(LocalDensity.current) {
        // Same one-line text metric and vertical padding as a normal chat bubble,
        // with the same minimum visual space as a small portrait.
        maxOf(36.dp, textStyle.lineHeight.takeIf { it.isSp }?.toDp()?.plus(20.dp) ?: 40.dp)
    }
    // Do not collapse an already-present historical marker on an unprepared
    // event or replay a reserved row after a paging remount. An exact new
    // row sees the synchronous prepared ID *on its first composition*.
    val reserveHere = remember(host, id) {
        !still && (staging || arriving) && (host?.claimReservation(id) ?: true)
    }
    val open = remember(host, id) { Animatable(if (reserveHere) 0f else 1f) }
    LaunchedEffect(id, staging, arriving, still) {
        when {
            still -> open.snapTo(1f)
            reserveHere && staging -> open.snapTo(0f)
            reserveHere && arriving -> open.animateTo(1f, spring(dampingRatio = .78f, stiffness = 350f))
            else -> open.snapTo(1f)
        }
    }
    CheckpointGlyph(
        modifier
            .fillMaxWidth()
            .height(maxOf(1.dp, rowHeight * open.value.coerceIn(0f, 1.07f)))
            .testTag("chat.checkpoint.marker.$id")
            .onGloballyPositioned {
                anchor.slotHeight = it.size.height.toFloat()
                anchor.position = it.positionInRoot() + it.size.toSize().center
            }
            .semantics { contentDescription = label }
            .combinedClickable(
                interactionSource = null,
                indication = null,
                enabled = host != null && !moving && LocalCheckpointEnabled.current,
                role = Role.Button,
                onLongClick = onMultiSelect,
                onClick = {
                    if (host != null && anchor.position.isSpecified) {
                        host.selected = anchor
                        host.expanded = true
                    }
                },
            ),
        guide = !staging && open.value > .72f,
        hidden = moving,
    )
}

internal fun orbitPoint(start: Offset, end: Offset, fraction: Float): Offset {
    val f = fraction.coerceIn(0f, 1f)
    if (f == 0f) return start
    if (f == 1f) return end
    val bend = min(56f, (end - start).getDistance() * .07f) * sin(f * PI.toFloat())
    return start + (end - start) * f + Offset(-bend, 0f)
}

/** The far arcs part first. Fine light filaments follow them down to the rim of the text. */
private fun DrawScope.unfurl(at: Offset, radius: Float, amount: Float, phase: Float, ink: Color) {
    if (amount <= 0f) return
    val silver = Color(0xffc0d4f5)
    val width = min(size.width * .44f, 218.dp.toPx())
    for (i in 0..5) {
        val f = window(amount, i * .058f, .68f + i * .061f)
        if (f <= 0f) continue
        val w = radius * 1.27f + width * (.48f + i * .071f) * f
        val h = radius * (.22f + f * (.49f + i * .135f))
        val c = at + Offset(0f, radius * f * (.05f + i * .106f))
        rotate((-15f + i * 5.8f) * (.8f - .42f * f), c) {
            val bounds = Rect(c - Offset(w, h), Size(2 * w, 2 * h))
            val brush =
                Brush.sweepGradient(
                    listOf(ink, silver, Color.Transparent, ink, Color.White, silver, ink),
                    c,
                )
            val theta = i * 57f + 90f * f + phase * 11f
            drawArc(
                brush,
                theta,
                276f,
                false,
                bounds.topLeft,
                bounds.size,
                .46f * f,
                style = Stroke((.44f + i * .045f).dp.toPx()),
            )
            for (j in 0..4) {
                val a = theta * .017453292f + j * 1.06f
                val pixel = c + Offset(w * cos(a), h * sin(a))
                drawCircle(
                    if (j % 2 == 0) ink else silver,
                    (.54f + (i + j) % 3 * .24f).dp.toPx(),
                    pixel,
                    .72f * f,
                )
                if (j == 0 && i % 2 == 0) fourStar(pixel, 3.8.dp.toPx(), silver, .92f * f)
            }
        }
    }
}

@Composable
internal fun BoxWithConstraintsScope.CheckpointReadingLayer(
    host: CheckpointOrbits,
    anchor: CheckpointAnchor,
    origin: Offset,
    top: Dp,
    bottom: Dp,
    still: Boolean,
    page: GraphicsLayer?,
) {
    val progress = anchor.flight
    val expanded = host.expanded
    LaunchedEffect(anchor, expanded, still) {
        val target = if (expanded) 1f else 0f
        if (still) progress.snapTo(target)
        else progress.animateTo(target, tween(if (expanded) 820 else 560, easing = LinearEasing))
        if (!expanded && host.selected === anchor && !host.expanded) host.clear()
    }
    BackHandler { host.expanded = false }
    val available = (maxHeight - top - bottom).coerceAtLeast(0.dp)
    val crown = minOf(82.dp, available * .27f)
    val centerY = top + crown * .42f
    val bodyTop = top + crown * .91f
    val bodyBottom = bottom + minOf(16.dp, available * .022f)
    val clock = rememberAmbientSeconds(paused = still)
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val night = MaterialTheme.colorScheme.surface.luminance() < .42f
    val shape = RoundedCornerShape(30.dp)
    val scroll = rememberScrollState()
    var bodyAt by remember { mutableStateOf(Offset.Zero) }
    // Consume empty space inside the reading layer without moving the chat below it.
    Box(
        Modifier.fillMaxSize().padding(top = top, bottom = bottom).pointerInput(anchor) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { it.consume() }
            }
        }
    )
    val body = anchor.content.value
    Box(
        Modifier.align(Alignment.TopCenter)
            .padding(top = bodyTop, bottom = bodyBottom)
            .padding(horizontal = minOf(24.dp, maxWidth * .047f))
            .widthIn(max = 548.dp)
            .fillMaxWidth()
            .graphicsLayer {
                val amount = window(progress.value, .39f, 1f)
                alpha = window(progress.value, .39f, .64f)
                transformOrigin = TransformOrigin(.5f, 0f)
                scaleX = .67f + .33f * amount
                translationY = -(1f - amount) * 20.dp.toPx()
                clip = true
                this.shape =
                    object : Shape {
                        override fun createOutline(
                            size: Size,
                            layoutDirection: LayoutDirection,
                            density: Density,
                        ): Outline =
                            shape.createOutline(
                                Size(size.width, size.height * amount),
                                layoutDirection,
                                density,
                            )
                    }
            }
            .onGloballyPositioned { bodyAt = it.positionInRoot() }
            .shadow(12.dp, shape, ambientColor = Color(0x33213759), spotColor = Color(0x4424385a))
            .clip(shape)
            .testTag("chat.checkpoint.summary")
    ) {
        if (page != null && !still) {
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer {
                        renderEffect = BlurEffect(12.dp.toPx(), 12.dp.toPx(), TileMode.Clamp)
                    }
                    .drawBehind {
                        val offset = origin - bodyAt
                        withTransform({
                            scale(1.07f, 1.05f, center)
                            translate(offset.x, offset.y)
                        }) {
                            drawLayer(page)
                        }
                    }
            )
        }
        val wash = if (night) Color(0xff111c30) else Color(0xfff6faff)
        Box(
            Modifier.matchParentSize()
                .background(wash.copy(if (still) .98f else .84f))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(if (night) .09f else .4f),
                            Color.Transparent,
                            Color(0x128dabc8),
                        )
                    )
                )
                .border(
                    1.dp,
                    Brush.linearGradient(
                        listOf(
                            Color.White.copy(.81f),
                            Color(0x55769bca),
                            Color(0x66b8def1),
                            Color.White.copy(.38f),
                        )
                    ),
                    shape,
                )
        )
        Box(
            Modifier.fillMaxWidth()
                .verticalScroll(scroll)
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            body { host.clear() }
        }
        if (scroll.maxValue > 0 && scroll.maxValue < Int.MAX_VALUE) {
            Canvas(Modifier.matchParentSize().padding(end = 6.dp, top = 24.dp, bottom = 24.dp)) {
                val fraction = size.height / (size.height + scroll.maxValue)
                val length = max(12.dp.toPx(), size.height * fraction)
                val y =
                    (size.height - length) * scroll.value /
                        scroll.maxValue.toFloat().coerceAtLeast(1f)
                drawLine(
                    ink,
                    Offset(size.width, y),
                    Offset(size.width, y + length),
                    1.5.dp.toPx(),
                    StrokeCap.Round,
                    alpha = .42f,
                )
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val p = progress.value
        val move = window(p, 0f, .58f)
        val centerTop = Offset(center.x, centerY.toPx())
        val source = if (anchor.position.isSpecified) anchor.position - origin else centerTop
        val at = orbitPoint(source, centerTop, move)
        val r =
            CheckpointRadius.toPx() +
                (minOf(24.dp.toPx(), crown.toPx() * .29f) - CheckpointRadius.toPx()) * move
        val a = clock.value * .66f
        val release = window(p, .26f, .9f)
        unfurl(at, r, release, a, ink)
        accretion(at, r, move * (a + 3.4f), 0f, 1f, ink, small = move < .1f)
    }
    Box(
        Modifier.align(Alignment.TopCenter)
            .padding(top = top)
            .size(98.dp, maxOf(48.dp, crown * .87f))
            .testTag("chat.checkpoint.collapse")
            .semantics { contentDescription = anchor.label }
            .clickable(
                interactionSource = null,
                indication = null,
                role = Role.Button,
                onClickLabel = "收起摘要",
            ) {
                host.expanded = !host.expanded
            }
    )
}
