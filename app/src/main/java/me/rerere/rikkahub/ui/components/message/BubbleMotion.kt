package me.rerere.rikkahub.ui.components.message

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.window

internal val LocalBubbleMotion = staticCompositionLocalOf<BubbleMotion?> { null }

/** UI-only geometry. No draft strings, bitmap copies, markdown or requests live here. */
internal class BubbleMotion(
    private val existingTail: Uuid?,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    var composer = Rect.Zero
    var field = Rect.Zero

    private data class Origin(val time: Long, val rect: Rect, val text: Offset)

    private val sent = linkedMapOf<Uuid, Origin>()
    private val arrived = linkedSetOf<String>()
    internal val overlays = mutableStateListOf<OutgoingLayer>()
    var opening by mutableIntStateOf(0)
        private set

    fun begin() {
        opening++
    }

    fun end() {
        opening = (opening - 1).coerceAtLeast(0)
    }

    private var waiting = Rect.Zero
    private var waitingOwner: Any? = null

    /** Reserve the actual part identity before the ordinary send. Queuing and edits skip this. */
    fun tag(parts: List<UIMessagePart>): List<UIMessagePart> {
        val part = parts.firstOrNull() as? UIMessagePart.Text ?: return parts
        if (composer.isEmpty || part.text.isBlank()) return parts
        val id = part.partId ?: Uuid.random()
        val time = now()
        sent.entries.removeAll { time - it.value.time > 1000L }
        if (sent.size >= 8) sent.remove(sent.keys.first())
        sent[id] = Origin(time, composer, if (field.isEmpty) composer.topLeft else field.topLeft)
        return parts.toMutableList().apply { this[0] = part.copy(partId = id) }
    }

    fun source(id: Uuid?): Departure? {
        val origin = sent[id ?: return null] ?: return null
        if (now() - origin.time !in 0L..1000L) return null
        return Departure(origin.rect, origin.text)
    }

    fun launched(id: Uuid?) {
        if (id != null) sent.remove(id)
    }

    fun newReply(id: Uuid, segment: Int): Boolean = id != existingTail && "$id/$segment" !in arrived

    fun landed(id: Uuid, segment: Int) {
        if (arrived.size >= 128) arrived.remove(arrived.first())
        arrived.add("$id/$segment")
    }

    private var lastReply: Uuid? = null
    private var lastStart = 0L

    fun stagger(id: Uuid): Long {
        val time = now()
        val lag =
            if (lastReply == id) (lastStart + InfosetMotion.STAGGER - time).coerceIn(0L, 165L)
            else 0L
        lastReply = id
        lastStart = time + lag
        return lag
    }

    fun rememberWaiting(owner: Any, rect: Rect) {
        waitingOwner = owner
        waiting = rect
    }

    fun clearWaiting(owner: Any) {
        if (waitingOwner === owner) {
            waitingOwner = null
            waiting = Rect.Zero
        }
    }

    fun waitingOrigin(): Rect? = waiting.takeUnless { it.isEmpty }
}

internal data class Departure(val box: Rect, val text: Offset)

internal fun flightBounds(start: Rect, end: Rect, t: Float): Rect {
    val f = t.coerceIn(0f, 1f)
    // The outer edge leads slightly. Width closes from the other side without stretching glyphs.
    val vertical = window(f, 0f, .87f)
    val right = start.right + (end.right - start.right) * vertical
    val width = start.width + (end.width - start.width) * f
    val height = start.height + (end.height - start.height) * vertical
    val bottom = start.bottom + (end.bottom - start.bottom) * vertical
    return Rect(right - width, bottom - height, right, bottom)
}

internal class OutgoingLayer(
    val from: Departure,
    val glyphs: GraphicsLayer,
    val fill: Color,
    val edge: Color,
) {
    val progress = Animatable(0f)
    var destination by mutableStateOf(Rect.Zero)
    var drawn by mutableStateOf(false)
    var targetSize = Size.Zero
}

@Composable
internal fun FlightOverlay(motion: BubbleMotion) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        for (item in motion.overlays) {
            if (!item.drawn || item.glyphs.isReleased || item.destination.isEmpty) continue
            val t = item.progress.value.coerceIn(0f, 1f)
            val box = flightBounds(item.from.box, item.destination, t).translate(-origin)
            val top = box.topLeft
            val r = min(box.height * .5f, (24f - 8f * t).dp.toPx())
            val tail = min(r, (24f - 18f * t).dp.toPx())
            val mask =
                Path().apply {
                    addRoundRect(
                        RoundRect(
                            box,
                            CornerRadius(r),
                            CornerRadius(tail),
                            CornerRadius(r),
                            CornerRadius(r),
                        )
                    )
                }
            drawPath(mask, item.fill)
            drawPath(mask, item.edge, alpha = .48f, style = Stroke(.8.dp.toPx()))
            val from = item.from.text - item.from.box.topLeft
            val shift = (from - Offset(14.dp.toPx(), 6.dp.toPx())) * (1f - t)
            clipPath(mask) {
                translate(top.x + shift.x, top.y + shift.y) { drawLayer(item.glyphs) }
            }
        }
    }
}

/**
 * The overlay owns only the painted content. Hit testing, baseline and accessibility stay in the
 * list.
 */
@Composable
internal fun rememberDeparture(
    owner: BubbleMotion?,
    partId: Uuid?,
    fill: Color,
    edge: Color,
): OutgoingLayer? {
    if (owner == null || partId == null) return null
    val from = remember(owner, partId) { owner.source(partId) } ?: return null
    var finished by remember(owner, partId) { mutableStateOf(false) }
    if (finished) return null
    val layer = rememberGraphicsLayer()
    val flight = remember(owner, partId, layer) { OutgoingLayer(from, layer, fill, edge) }
    DisposableEffect(flight) {
        owner.begin()
        owner.launched(partId)
        owner.overlays.add(flight)
        onDispose {
            owner.overlays.remove(flight)
            owner.end()
        }
    }
    LaunchedEffect(flight) {
        flight.progress.animateTo(1f, InfosetMotion.release())
        finished = true
    }
    return flight
}

internal fun Modifier.captureOrigin(owner: BubbleMotion?, text: Boolean = false): Modifier =
    if (owner == null) this
    else
        onGloballyPositioned { coordinates ->
            val rect =
                Rect(
                    coordinates.positionInRoot(),
                    Size(coordinates.size.width.toFloat(), coordinates.size.height.toFloat()),
                )
            if (text) owner.field = rect else owner.composer = rect
        }

internal fun Modifier.outgoingContent(item: OutgoingLayer): Modifier =
    layout { measurable, constraints ->
            val bubble = measurable.measure(constraints)
            item.targetSize = Size(bubble.width.toFloat(), bubble.height.toFloat())
            val amount = window(item.progress.value, 0f, .88f)
            val visible =
                if (bubble.height > 224.dp.roundToPx() || bubble.width > 960.dp.roundToPx())
                    bubble.height
                else
                    (bubble.height * amount)
                        .roundToInt()
                        .coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(bubble.width, visible) { bubble.place(0, 0) }
        }
        .onGloballyPositioned { coordinates ->
            val left = coordinates.positionInRoot()
            item.destination = Rect(left, item.targetSize)
        }
        .drawWithContent {
            // Very long messages should never allocate a device-sized offscreen texture.
            if (
                size.height > 224.dp.toPx() ||
                    size.width > 960.dp.toPx() ||
                    size.isEmpty() ||
                    item.destination.isEmpty ||
                    item.glyphs.isReleased
            ) {
                if (item.drawn) item.drawn = false
                drawRoundRect(item.fill, cornerRadius = CornerRadius(16.dp.toPx()))
                drawContent()
            } else {
                item.glyphs.record { this@drawWithContent.drawContent() }
                if (!item.drawn) item.drawn = true
            }
        }

/** One arrival per generated segment. Do not retarget the entrance on every token. */
@Composable
internal fun Modifier.arrivingReply(
    owner: BubbleMotion?,
    id: Uuid,
    segment: Int,
    live: Boolean,
    fill: Color,
): Modifier {
    if (owner == null) return this
    val play = remember(owner, id, segment) { live && owner.newReply(id, segment) }
    if (!play) return this
    val phase = remember(owner, id, segment) { Animatable(0f) }
    val start = remember(owner, id, segment) { if (segment == 0) owner.waitingOrigin() else null }
    var done by remember(owner, id, segment) { mutableStateOf(false) }
    if (done) return this
    DisposableEffect(phase) {
        owner.begin()
        owner.landed(id, segment)
        onDispose { owner.end() }
    }
    LaunchedEffect(phase) {
        // Simultaneously delivered paragraphs open in order. Streaming pauses need no artificial
        // wait.
        val stagger = owner.stagger(id)
        if (stagger > 0) delay(stagger)
        phase.animateTo(1f, InfosetMotion.release())
        done = true
    }
    val arrival =
        Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val t = phase.value.coerceIn(0f, 1f)
            val base = if (start != null) min(placeable.height.toFloat(), start.height) else 0f
            // Never animate the height of a long document, especially code or an expanded response.
            val height =
                if (placeable.height > 232.dp.roundToPx()) placeable.height
                else
                    (base + (placeable.height - base) * t)
                        .roundToInt()
                        .coerceIn(constraints.minHeight, constraints.maxHeight)
            layout(placeable.width, height) { placeable.place(0, 0) }
        }
    return this.drawWithContent {
            val t = phase.value.coerceIn(0f, 1f)
            if (t >= .999f || size.height > 232.dp.toPx()) {
                drawContent()
                return@drawWithContent
            }
            val stem = min(size.width, start?.width ?: 30.dp.toPx())
            val width = stem + (size.width - stem) * t
            val r = min(size.height * .5f, 16.dp.toPx())
            if (width <= 0f || size.height <= 0f) return@drawWithContent
            val mask =
                Path().apply {
                    addRoundRect(
                        RoundRect(
                            Rect(0f, 0f, width, size.height),
                            CornerRadius(min(r, 6.dp.toPx())),
                            CornerRadius(r),
                            CornerRadius(r),
                            CornerRadius(r),
                        )
                    )
                }
            drawPath(mask, fill, alpha = 1f - window(t, .1f, .8f))
            clipPath(mask) {
                if (start != null && t < .42f) dots(fill, 1f - t / .42f)
                val reveal = window(t, .07f, .8f)
                if (reveal > 0f)
                    translate(0f, (1f - reveal) * 12.dp.toPx()) {
                        clipRect(right = width * reveal) { this@drawWithContent.drawContent() }
                    }
            }
        }
        .then(arrival)
}

private fun DrawScope.dots(background: Color, opacity: Float, phase: Float = 0f) {
    val ink = if (background.luminance() > .42f) Color(0xFF314769) else Color(0xFFDAECFF)
    for (i in 0..2) {
        val strength = .59f + .36f * kotlin.math.sin(phase - i * 1.4f)
        drawCircle(
            ink,
            2.2.dp.toPx(),
            Offset((14 + i * 9).dp.toPx(), center.y - 2.dp.toPx() * strength),
            alpha = strength * opacity,
        )
    }
}

@Composable
internal fun ReplySeed(motion: BubbleMotion, fill: Color, modifier: Modifier) {
    val clock = me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds()
    val phase = remember(motion) { Animatable(if (motion.waitingOrigin() == null) 0f else 1f) }
    DisposableEffect(phase) { onDispose { motion.clearWaiting(phase) } }
    LaunchedEffect(phase) {
        if (phase.value < 1f) {
            motion.begin()
            try {
                phase.animateTo(1f, InfosetMotion.release())
            } finally {
                motion.end()
            }
        }
    }
    val seat =
        Modifier.layout { measurable, constraints ->
                val child = measurable.measure(constraints)
                val height = (child.height * phase.value.coerceIn(0f, 1f)).roundToInt()
                layout(child.width, height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
                    child.place(0, 0)
                }
            }
            .onGloballyPositioned {
                motion.rememberWaiting(
                    phase,
                    Rect(
                        it.positionInRoot(),
                        Size(it.size.width.toFloat(), it.size.height.toFloat()),
                    ),
                )
            }
    Canvas(seat.then(modifier)) {
        val t = phase.value.coerceIn(0f, 1f)
        if (t > 0f) {
            val h = size.height * t
            val w = size.width * (.48f + .52f * t)
            drawRoundRect(fill, size = Size(w, h), cornerRadius = CornerRadius(h * .5f))
            translate(0f, (h - size.height) * .5f) {
                dots(fill, window(t, .55f, 1f), clock.value * 6.2f)
            }
        }
    }
}
