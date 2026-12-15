package me.rerere.rikkahub.ui.components.message

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import me.rerere.rikkahub.ui.pages.software.visual.*

internal enum class OrbitEffect {
    Copy,
    Quote,
    React,
    Fork,
    Save,
    Renew,
    Edit,
    Select,
    Translate,
    Remove,
}

internal data class OrbitAction(
    val effect: OrbitEffect,
    val icon: ImageVector,
    val label: String,
    val run: () -> Unit,
)

internal class OrbitContact {
    var layout: LayoutCoordinates? = null
    var origin: Offset? = null
    var finger by mutableStateOf<Offset?>(null)
    var active by mutableStateOf(false)
    var released by mutableStateOf(false)
    var moved by mutableStateOf(false)

    var cancelled by mutableStateOf(false)

    fun open() {
        cancelled = false
        released = false
        moved = false
        origin = finger
        active = true
    }
}

internal fun Modifier.observeOrbit(contact: OrbitContact): Modifier =
    onGloballyPositioned { contact.layout = it }
        .pointerInput(contact) {
            try {
                awaitEachGesture {
                    val first = awaitFirstDown(false, PointerEventPass.Initial)
                    fun project(point: Offset) =
                        contact.layout?.takeIf { it.isAttached }?.localToScreen(point)
                    contact.finger = project(first.position)
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == first.id }
                        if (
                            change == null ||
                                event.changes.any { it.id != first.id && it.pressed } ||
                                (!change.pressed && change.isConsumed)
                        ) {
                            contact.cancelled = contact.active
                            contact.finger = null
                            break
                        }
                        val point = project(change.position)?.takeIf { it.isSpecified }
                        contact.finger = point
                        if (contact.active) {
                            if (
                                point != null &&
                                    (point - (contact.origin ?: point)).getDistance() > 20.dp.toPx()
                            ) {
                                contact.moved = true
                            }
                            if (contact.moved) change.consume()
                        }
                        if (!change.pressed) {
                            if (contact.active) contact.released = true else contact.finger = null
                            break
                        }
                    }
                }
            } finally {
                if (contact.active && !contact.released) contact.cancelled = true
                contact.finger = null
                contact.active = false
            }
        }

internal fun orbitSelection(point: Offset, nodes: List<Offset>, tolerance: Float): Int? =
    nodes.indices
        .minByOrNull { (nodes[it] - point).getDistanceSquared() }
        ?.takeIf { (nodes[it] - point).getDistance() <= tolerance }

private object WindowOrigin : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ) = IntOffset.Zero
}

// Work in physical pixels throughout. Only the satellites move when an arc meets a window edge.
internal fun orbitSlots(pole: Offset, w: Float, h: Float, unit: Float, count: Int): List<Offset> =
    orbitFieldGeometry(pole, w, h, unit, count).slots

internal fun shortOrbitSlots(
    pole: Offset,
    w: Float,
    h: Float,
    unit: Float,
    count: Int,
): List<Offset> {
    if (count <= 0) return emptyList()
    val step = .06544985f
    val result = ArrayList<Offset>(count)
    val first =
        if (pole.x in (w * .3f)..(w * .7f) && pole.y in (h * .3f)..(h * .7f)) {
            -1.5707964f
        } else {
            kotlin.math.atan2(h * .5f - pole.y, w * .5f - pole.x)
        }
    val inset = 36f * unit
    val gap = 66f * unit
    for (ring in 0..6) {
        val radius = (86f + 68f * ring) * unit
        val candidates =
            (0 until 96).mapNotNull { i ->
                val angle = first + step * (i + .5f * (ring % 2))
                val at = pole + Offset(cos(angle), sin(angle)) * radius
                at.takeIf { it.x in inset..(w - inset) && it.y in (52f * unit)..(h - 52f * unit) }
            }
        val occupied = mutableListOf<Offset>()
        val limit = if (ring == 0) 4 else count
        while (occupied.size < limit && result.size < count) {
            val next =
                if (occupied.isEmpty()) candidates.firstOrNull()
                else
                    candidates.maxByOrNull { at ->
                        occupied.minOf { (at - it).getDistanceSquared() }
                    }
            if (next == null || occupied.any { (it - next).getDistanceSquared() < gap * gap }) break
            occupied.add(next)
            result.add(next)
        }
        if (result.size == count) return result
    }
    // Short landscape / multi-window popup. Keep the action count even with a very short viewport.
    val marginX = minOf(inset, w * .17f)
    val marginY = minOf(52f * unit, h * .22f)
    val columns =
        (2..count + 1).maxBy { cols ->
            val rows = count / cols + 1
            minOf((w - 2f * marginX) / (cols - 1), (h - 2f * marginY) / (rows - 1).coerceAtLeast(1))
        }
    val rows = count / columns + 1
    return List(columns * rows) { i ->
            val x = marginX + (w - 2f * marginX) * (i % columns) / (columns - 1)
            val y =
                if (rows == 1) h / 2f else marginY + (h - 2f * marginY) * (i / columns) / (rows - 1)
            Offset(x, y)
        }
        .sortedByDescending { (it - pole).getDistanceSquared() }
        .take(count)
        .sortedBy { (it - pole).getDistanceSquared() }
}

private fun DrawScope.orbitFinish(
    kind: OrbitEffect,
    at: Offset,
    pole: Offset,
    ink: Color,
    progress: Float,
) {
    val t = progress.coerceIn(0f, 1f)
    val fade = 1f - t
    val r = 54.dp.toPx()
    val line = 1.6.dp.toPx()
    val gold = Color(0xFFFFCC82)
    fun wave(center: Offset, size: Float, color: Color = ink) {
        drawCircle(color, r * size, center, alpha = fade, style = Stroke(line))
    }
    fun comet(from: Offset, to: Offset, color: Color) {
        val tip = from + (to - from) * t
        drawLine(color, tip, from + (to - from) * (t - .38f).coerceAtLeast(0f), line, alpha = fade)
        fourStar(tip, r * .25f, color, fade)
    }
    when (kind) {
        OrbitEffect.Copy ->
            for (sign in listOf(-1, 1)) {
                wave(at + Offset(1f, -.45f) * (sign * r * t), .52f, if (sign == 1) ink else gold)
            }
        OrbitEffect.Quote -> comet(at, pole, ink)
        OrbitEffect.React ->
            for (i in 0..7) {
                comet(at, at + Offset(cos(i * .7854f), sin(i * .7854f)) * r, gold)
            }
        OrbitEffect.Save -> {
            fourStar(at, r * (.22f + .85f * sin(3.14159f * t)), gold, fade)
            wave(at, .9f * fade, gold)
        }
        OrbitEffect.Translate ->
            for (i in 0..2) {
                val c = listOf(Color(0xFF5AB9E1), gold, Color(0xFF9575DB))[i]
                comet(at - Offset(r * .65f, 0f), at + Offset(r, (i - 1) * r * .66f), c)
            }
        OrbitEffect.Renew ->
            for (i in 0..1) {
                drawArc(
                    ink,
                    i * 180f + t * 320f,
                    145f,
                    false,
                    at - Offset(r, r) * .68f,
                    Size(r * 1.36f, r * 1.36f),
                    alpha = fade,
                    style = Stroke(line, cap = StrokeCap.Round),
                )
            }
        OrbitEffect.Fork ->
            for (sign in listOf(-1, 1)) {
                comet(at + Offset(0f, r * .4f), at + Offset(sign * r, -r), ink)
            }
        OrbitEffect.Edit -> comet(at + Offset(-r, r * .65f), at + Offset(r, -r * .65f), gold)
        OrbitEffect.Select ->
            for (i in 0..3) {
                wave(at + Offset(cos(i * 1.57f), sin(i * 1.57f)) * (r * t), .22f)
            }
        OrbitEffect.Remove -> {
            drawCircle(ink, r * .5f * fade, at, alpha = fade)
            wave(at, fade)
        }
    }
}

@Composable
internal fun OrbitMenu(
    core: OrbitAction,
    satellites: List<OrbitAction>,
    delete: OrbitAction,
    dismiss: () -> Unit,
    contact: OrbitContact?,
    excerpt: String,
) {
    val still =
        Infoset.env.reducedMotion ||
            Infoset.env.lowGpu ||
            Infoset.env.thermalSevere ||
            !Infoset.env.active
    val clock = rememberAmbientSeconds(paused = still)
    val opening = remember { Animatable(if (still) 1f else 0f) }
    val burst = remember { Animatable(0f) }
    var chosen by remember { mutableStateOf<Int?>(null) }
    // Keep positions and action identity stable while the pending message streams.
    val items =
        remember(contact) { listOf(core) + satellites.sortedBy { it.effect.ordinal } + delete }
    val current = listOf(core) + satellites + delete
    val count = items.size
    val haptic = LocalHapticFeedback.current
    val pending by rememberUpdatedState(current)
    val close by rememberUpdatedState(dismiss)
    var closing by remember { mutableStateOf(false) }
    var screenOrigin by remember { mutableStateOf<Offset?>(null) }
    var drag by remember { mutableStateOf<Offset?>(null) }
    var popupRelease by remember { mutableStateOf(false) }
    LaunchedEffect(contact?.cancelled) {
        if (contact?.cancelled == true && chosen == null) closing = true
    }
    LaunchedEffect(still, closing) {
        if (closing) {
            if (!still)
                opening.animateTo(0f, tween(InfosetMotion.MID, easing = FastOutLinearInEasing))
            close()
        } else if (still) opening.snapTo(1f) else opening.animateTo(1f, InfosetMotion.release())
    }
    LaunchedEffect(chosen) {
        val index = chosen ?: return@LaunchedEffect
        val effect = items.getOrNull(index)?.effect ?: return@LaunchedEffect close()
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (!still) {
            // On a direct tap let the preview reach the new target before the exit flash.
            if (drag == null && contact?.moved != true) kotlinx.coroutines.delay(110)
            burst.animateTo(
                1f,
                tween(
                    if (effect == OrbitEffect.Remove) 440 else 310,
                    easing = CubicBezierEasing(.53f, .08f, .78f, .68f),
                ),
            )
        }
        val action = pending.firstOrNull { it.effect == effect }
        close()
        action?.run?.invoke()
    }
    BackHandler { if (chosen == null) closing = true }
    Popup(
        popupPositionProvider = WindowOrigin,
        onDismissRequest = { if (chosen == null) closing = true },
        properties = PopupProperties(focusable = false),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .onGloballyPositioned {
                    screenOrigin = it.localToScreen(Offset.Zero).takeIf { pos -> pos.isSpecified }
                }
                .graphicsLayer { alpha = opening.value.coerceIn(0f, 1f) }
                .background(Color(0x66050918))
                .pointerInput(Unit) {
                    // A stationary release pins the menu. A subsequent drag can still preview and
                    // commit. Leave ordinary taps and accessibility activations to clickable.
                    awaitEachGesture {
                        val down = awaitFirstDown(false, PointerEventPass.Initial)
                        if (closing || chosen != null) return@awaitEachGesture
                        popupRelease = false
                        while (true) {
                            val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                            val change = changes.firstOrNull { it.id == down.id }
                            if (
                                change == null ||
                                    changes.size > 1 ||
                                    (!change.pressed && change.isConsumed)
                            ) {
                                drag = null
                                closing = true
                                break
                            }
                            if (
                                drag != null ||
                                    (change.position - down.position).getDistance() >
                                        viewConfiguration.touchSlop
                            ) {
                                drag = change.position
                                change.consume()
                            }
                            if (!change.pressed) {
                                popupRelease = drag != null
                                break
                            }
                        }
                    }
                }
                .clickable(remember { MutableInteractionSource() }, null) {
                    if (chosen == null) closing = true
                },
            contentAlignment = androidx.compose.ui.AbsoluteAlignment.TopLeft,
        ) {
            val density = LocalDensity.current
            val w = constraints.maxWidth.toFloat()
            val h = constraints.maxHeight.toFloat()
            val origin = screenOrigin ?: return@BoxWithConstraints
            val pole = contact?.origin?.minus(origin) ?: Offset(w * .5f, h * .5f)
            val field =
                remember(pole, count, w, h, density.density) {
                    orbitFieldGeometry(pole, w, h, density.density, count)
                }
            val points = field.slots
            val touch = drag ?: contact?.takeIf { it.moved && !it.cancelled }?.finger?.minus(origin)
            val hover =
                if (closing) null
                else touch?.let { orbitSelection(it, points, with(density) { 37.dp.toPx() }) }
            LaunchedEffect(hover) {
                if (hover != null && chosen == null)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            LaunchedEffect(contact?.released, popupRelease) {
                if (
                    (popupRelease || contact?.released == true && contact.moved) &&
                        chosen == null &&
                        !closing
                ) {
                    if (hover == null) closing = true else chosen = hover
                }
            }
            val target = chosen ?: hover
            OrbitSelectionSurface(
                items,
                field,
                pole,
                touch,
                target,
                opening,
                burst,
                closing,
                clock,
                still,
                excerpt,
            ) { index ->
                if (!closing && chosen == null) chosen = index
            }
        }
    }
}

private fun OrbitAction.shortName() =
    when (effect) {
        OrbitEffect.Remove -> "移除"
        OrbitEffect.Fork -> "分支"
        OrbitEffect.Renew -> "重答"
        OrbitEffect.Save -> if (label == "取消收藏") "已收藏" else "收藏"
        else -> label
    }

/** The same optical surface is used by the gesture popup and the device-independent preview. */
@Composable
internal fun BoxScope.OrbitSelectionSurface(
    items: List<OrbitAction>,
    field: OrbitField,
    pole: Offset,
    touch: Offset?,
    target: Int?,
    opening: Animatable<Float, AnimationVector1D>,
    burst: Animatable<Float, AnimationVector1D>,
    closing: Boolean,
    clock: State<Float>,
    still: Boolean,
    excerpt: String,
    choose: (Int) -> Unit,
) {
    val sky = orbitField()
    val lens = orbitLens()
    val pulls =
        items.mapIndexed { i, item ->
            item.effect to
                animateFloatAsState(
                    if (target == i) 1f else 0f,
                    if (still) snap()
                    else if (target == i) InfosetMotion.press() else InfosetMotion.cancel(),
                    label = "Orbital focus",
                )
        }
    val p = NightPalette
    val selected = target?.let { items.getOrNull(it) }
    val tone =
        if (selected?.effect == OrbitEffect.Remove) Color(0xffff9b80)
        else if (selected?.effect == OrbitEffect.Save) lunar else opal
    val density = LocalDensity.current
    val compact = with(density) { field.radius < 92.dp.toPx() }
    val collapsed = with(density) { field.radius < 50.dp.toPx() }
    val width = with(density) { (field.centre.x * 2f).toDp() }
    // Filtering the camera independently keeps the hit zones pinned under the fingertip.
    val cameraX =
        animateFloatAsState(
            touch?.x ?: pole.x,
            if (still) snap() else InfosetMotion.press(),
            label = "Orbit camera X",
        )
    val cameraY =
        animateFloatAsState(
            touch?.y ?: pole.y,
            if (still) snap() else InfosetMotion.press(),
            label = "Orbit camera Y",
        )
    val drive = remember { Animatable(0f) }
    LaunchedEffect(target, still) {
        if (still) drive.snapTo(0f)
        else if (target != null)
            drive.animateTo(
                drive.value + 1f,
                tween(850, easing = CubicBezierEasing(.15f, .2f, .16f, 1f)),
            )
    }
    val focal = remember { Animatable(0f) }
    LaunchedEffect(target, still) {
        if (still) focal.snapTo(1f)
        else {
            focal.snapTo(.1f)
            focal.animateTo(1f, InfosetMotion.press())
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val u = opening.value.coerceIn(0f, 1f)
        val exit = burst.value.coerceIn(0f, 1f)
        val t = clock.value
        projection(
            field,
            sky,
            lens,
            t,
            Offset(cameraX.value, cameraY.value),
            pole,
            pulls,
            u,
            exit,
            still,
            drive.value,
        )
        if (closing && !still) orbitDust(pole, field.slots, p, 1f - u)
        val goal = target?.let { field.slots.getOrNull(it) }
        if (goal != null) {
            val v = field.centre - goal
            val glow = (1f - exit) * u
            val focus = pulls[target].second.value.coerceIn(0f, 1f)
            val d = v / v.getDistance().coerceAtLeast(1f)
            val end = field.centre - d * (field.radius * .74f)
            val normal = Offset(-d.y, d.x)
            if (!still)
                repeat(28) { i ->
                    val k = (t * .78f + i / 28f) % 1f
                    val arc = sin(k * TAU * .5f)
                    val at =
                        goal +
                            (end - goal) * k +
                            normal * (arc * 24.dp.toPx() * sin(5f * k + t + i % 2 * TAU * .5f))
                    drawCircle(tone, (.5f + 1f * k).dp.toPx(), at, glow * focus * arc)
                }
            halo(goal, 62.dp.toPx(), tone, .42f * glow * focus)
            if (exit > 0f) orbitFinish(items[target].effect, goal, field.centre, tone, exit)
        }
    }
    val quoteSize = if (compact) 36.dp else 50.dp
    if (!collapsed)
        Box(
            Modifier.absoluteOffset {
                    IntOffset(0, (field.message - quoteSize.toPx() * .5f).roundToInt())
                }
                .fillMaxWidth()
                .height(quoteSize)
                .graphicsLayer {
                    val u = opening.value.coerceIn(0f, 1f)
                    alpha = u * (1f - burst.value)
                    translationX = (pole.x - field.centre.x) * (1f - u)
                    translationY = (pole.y - field.message) * (1f - u)
                    scaleX = .66f + u * .34f
                    scaleY = scaleX
                },
            contentAlignment = Alignment.Center,
        ) {
            val shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp)
            Text(
                excerpt.trim().ifEmpty { "选中的消息" },
                modifier =
                    Modifier.widthIn(max = width * .81f)
                        .hairlineGlass(shape, NightPalette, .44f, 3.dp)
                        .padding(horizontal = 19.dp, vertical = if (compact) 6.dp else 10.dp),
                color = Color(0xFFF1F7FF),
                style =
                    Infoset.type.title.copy(
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        letterSpacing = 0.sp,
                    ),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    if (!collapsed)
        Box(
            Modifier.absoluteOffset { IntOffset(0, (field.label - 23.dp.toPx()).roundToInt()) }
                .fillMaxWidth()
                .height(46.dp)
                .graphicsLayer {
                    alpha = opening.value.coerceIn(0f, 1f) * (1f - burst.value)
                    translationY = (1f - focal.value) * 8.dp.toPx()
                    scaleX = .88f + .12f * focal.value
                    scaleY = scaleX
                }
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            val title =
                selected?.let { if (it.effect == OrbitEffect.Save) it.label else it.shortName() }
                    ?: "滑向星点选择"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                for (side in 0..1) {
                    if (side == 1)
                        Text(
                            title,
                            color = if (selected == null) opal else Color.White,
                            style =
                                Infoset.type.title.copy(
                                    fontSize = if (selected != null) 24.sp else 14.sp,
                                    lineHeight = 30.sp,
                                    letterSpacing = 2.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                            maxLines = 1,
                        )
                    Canvas(Modifier.size(44.dp, 14.dp)) {
                        val at =
                            Offset(
                                if (side == 0) size.width * .88f else size.width * .12f,
                                center.y,
                            )
                        val edge = Offset(if (side == 0) 0f else size.width, center.y)
                        drawLine(
                            Brush.linearGradient(listOf(Color.Transparent, tone), edge, at),
                            edge,
                            at,
                            .64.dp.toPx(),
                        )
                        fourStar(at, 4.dp.toPx(), tone, 1f, tone)
                    }
                }
            }
        }
    items.forEachIndexed { index, action ->
        val focus = target == index
        val at = field.slots[index]
        val zoom =
            animateFloatAsState(
                if (focus) 1.16f else if (target == null) 1f else .92f,
                if (still) snap()
                else if (focus) InfosetMotion.press() else InfosetMotion.release(),
                label = "Glass magnification",
            )
        val lead = index < (items.size + 1) / 2
        val diameter =
            minOf(if (collapsed) 52.dp else if (lead) 66.dp else 58.dp, (width - 16.dp) / 5f - 3.dp)
                .coerceAtLeast(47.dp)
        val danger = action.effect == OrbitEffect.Remove
        val glow =
            if (danger) Color(0xffff9985)
            else if (action.effect == OrbitEffect.Save) lunar else Color(0xffbce9ff)
        val ink =
            if (focus && !danger) Color(0xff071b39)
            else if (danger) Color(0xffffc4b5) else Color.White
        Column(
            Modifier.absoluteOffset {
                    IntOffset(
                        (at.x - diameter.toPx() * .5f).roundToInt(),
                        (at.y - diameter.toPx() * .5f).roundToInt(),
                    )
                }
                .size(diameter)
                .graphicsLayer {
                    val show = (opening.value * 1.19f - .019f * index).coerceIn(0f, 1f)
                    val pull = ((touch ?: at) - at) * pulls[index].second.value.coerceIn(0f, 1f)
                    alpha =
                        (if (target != null && !focus) .8f else 1f) *
                            show *
                            (1f - burst.value * if (focus) 1f else 1.9f).coerceAtLeast(0f)
                    scaleX = zoom.value * (.58f + .42f * show)
                    scaleY = scaleX
                    if (!still) {
                        rotationX =
                            -pull.y.coerceIn(-24.dp.toPx(), 24.dp.toPx()) / this.density * .22f
                        rotationY =
                            pull.x.coerceIn(-24.dp.toPx(), 24.dp.toPx()) / this.density * .22f
                        cameraDistance = 10f * this.density
                        val travel = 1f - show
                        val curl = sin(travel * TAU * .5f) * if (closing) .29f else .12f
                        translationX = (pole.x - at.x) * travel + (at.y - pole.y) * curl
                        translationY = (pole.y - at.y) * travel - (at.x - pole.x) * curl
                    }
                }
                .drawWithCache {
                    val r = size.minDimension * .49f
                    val center = Offset(size.width * .5f, size.height * .5f)
                    val mask = Path().apply { addOval(Rect(center, r)) }
                    val edge =
                        Brush.linearGradient(
                            listOf(Color.White, glow.copy(.29f), glow.copy(.08f), glow.copy(.75f))
                        )
                    val glint =
                        Brush.radialGradient(
                            listOf(Color.White.copy(.60f), Color.Transparent),
                            center - Offset(.33f, .86f) * r,
                            r * .94f,
                        )
                    val surface =
                        Brush.radialGradient(
                            .38f to Color.Transparent,
                            .84f to Color(0x18072573),
                            1f to glow.copy(.35f),
                            center = center,
                            radius = r,
                        )
                    onDrawWithContent {
                        val a = pulls[index].second.value.coerceIn(0f, 1f)
                        val previous = clock.value
                        val shift = sin(previous * .47f + index)
                        clipPath(mask) {
                            val crop =
                                IntSize((sky.width * .28f).toInt(), (sky.width * .28f).toInt())
                            val dx =
                                (sky.width - crop.width) *
                                    (.5f + (at.x / field.centre.x - 1f) * .41f + .05f * shift)
                            val dy = (sky.height - crop.height) * (.43f + .035f * index + .12f * a)
                            drawImage(
                                sky,
                                IntOffset(dx.toInt(), dy.toInt()),
                                crop,
                                IntOffset.Zero,
                                IntSize(size.width.toInt(), size.height.toInt()),
                                alpha = .74f,
                            )
                            drawCircle(
                                if (danger) Color(0xff160f1e) else Color(0xff0c2254),
                                r,
                                center,
                                .59f,
                            )
                            // Switch the base luminance with the label. Only the highlight lags
                            // behind.
                            val light =
                                when {
                                    danger -> .07f + .22f * a
                                    focus -> .71f + .21f * a
                                    else -> .07f + .12f * a
                                }
                            drawCircle(glow, r, center, light)
                            drawCircle(glint, r, center)
                            drawCircle(surface, r, center)
                            if (danger) drawCircle(Color.Black, r * .78f, center, .63f)
                            this@onDrawWithContent.drawContent()
                        }
                        drawCircle(edge, r, center, style = Stroke(1.2.dp.toPx()))
                        drawArc(
                            Color.White,
                            212f + shift * 14f,
                            57f,
                            false,
                            center - Offset(r, r) * .93f,
                            Size(1.86f * r, 1.86f * r),
                            alpha = .7f,
                            style = Stroke(1.1.dp.toPx(), cap = StrokeCap.Round),
                        )
                        if (a > .005f) {
                            val s = r + 3.dp.toPx()
                            val theta = previous * 1.63f
                            drawCircle(glow, s, center, .82f * a, style = Stroke(.88.dp.toPx()))
                            fourStar(
                                center + Offset(cos(theta), sin(theta)) * s,
                                5.dp.toPx(),
                                Color.White,
                                a,
                                glow,
                            )
                        }
                    }
                }
                .testTag("chat.orbit." + action.effect.name)
                .clickable(role = Role.Button, onClickLabel = action.label) { choose(index) },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
        ) {
            if (action.effect == OrbitEffect.Select) {
                Canvas(Modifier.size(17.dp)) {
                    val unit = size.width / 18f
                    for (y in listOf(5f, 13f)) {
                        drawLine(
                            ink,
                            Offset(1f, y) * unit,
                            Offset(3f, y + 2) * unit,
                            1.6f * unit,
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            ink,
                            Offset(3f, y + 2) * unit,
                            Offset(7f, y - 2) * unit,
                            1.6f * unit,
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            ink,
                            Offset(10f, y) * unit,
                            Offset(17f, y) * unit,
                            1.6f * unit,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            } else Icon(action.icon, null, Modifier.size(if (lead) 20.dp else 17.dp), tint = ink)
            Text(
                action.shortName(),
                style =
                    Infoset.type.label.copy(
                        fontSize = if (lead) 12.sp else 11.sp,
                        lineHeight = 14.sp,
                        letterSpacing = 0.sp,
                    ),
                color = ink,
                maxLines = 1,
            )
        }
    }
}
