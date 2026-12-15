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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import me.rerere.rikkahub.ui.pages.software.visual.*
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class OrbitEffect { Copy, Quote, React, Fork, Save, Renew, Edit, Select, Translate, Remove }

internal data class OrbitAction(val effect: OrbitEffect, val icon: ImageVector, val label: String, val run: () -> Unit)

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

internal fun Modifier.observeOrbit(contact: OrbitContact): Modifier = onGloballyPositioned { contact.layout = it }
    .pointerInput(contact) {
        try {
            awaitEachGesture {
                val first = awaitFirstDown(false, PointerEventPass.Initial)
                fun project(point: Offset) = contact.layout?.takeIf { it.isAttached }?.localToScreen(point)
                contact.finger = project(first.position)
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == first.id }
                    if (change == null || event.changes.any { it.id != first.id && it.pressed } ||
                        (!change.pressed && change.isConsumed)) {
                        contact.cancelled = contact.active
                        contact.finger = null
                        break
                    }
                    val point = project(change.position)?.takeIf { it.isSpecified }
                    contact.finger = point
                    if (contact.active) {
                        if (point != null &&
                            (point - (contact.origin ?: point)).getDistance() > 20.dp.toPx()) {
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
    nodes.indices.minByOrNull { (nodes[it] - point).getDistanceSquared() }
        ?.takeIf { (nodes[it] - point).getDistance() <= tolerance }

private object WindowOrigin : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ) =
        IntOffset.Zero
}

// Work in physical pixels throughout. Only the satellites move when an arc meets a window edge.
internal fun orbitSlots(pole: Offset, w: Float, h: Float, unit: Float, count: Int): List<Offset> {
    if (count <= 0) return emptyList()
    val step = .06544985f
    val result = ArrayList<Offset>(count)
    val first = if (pole.x in (w * .3f)..(w * .7f) && pole.y in (h * .3f)..(h * .7f)) {
        -1.5707964f
    } else {
        kotlin.math.atan2(h * .5f - pole.y, w * .5f - pole.x)
    }
    val inset = 36f * unit
    val gap = 66f * unit
    for (ring in 0..6) {
        val radius = (86f + 68f * ring) * unit
        val candidates = (0 until 96).mapNotNull { i ->
            val angle = first + step * (i + .5f * (ring % 2))
            val at = pole + Offset(cos(angle), sin(angle)) * radius
            at.takeIf { it.x in inset..(w - inset) && it.y in (52f * unit)..(h - 52f * unit) }
        }
        val occupied = mutableListOf<Offset>()
        val limit = if (ring == 0) 4 else count
        while (occupied.size < limit && result.size < count) {
            val next = if (occupied.isEmpty()) candidates.firstOrNull() else candidates.maxByOrNull { at ->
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
    val columns = (2..count + 1).maxBy { cols ->
        val rows = count / cols + 1
        minOf((w - 2f * marginX) / (cols - 1), (h - 2f * marginY) / (rows - 1).coerceAtLeast(1))
    }
    val rows = count / columns + 1
    return List(columns * rows) { i ->
        val x = marginX + (w - 2f * marginX) * (i % columns) / (columns - 1)
        val y = if (rows == 1) h / 2f else marginY + (h - 2f * marginY) * (i / columns) / (rows - 1)
        Offset(x, y)
    }.sortedByDescending { (it - pole).getDistanceSquared() }.take(count)
        .sortedBy { (it - pole).getDistanceSquared() }
}

private fun DrawScope.orbitFinish(kind: OrbitEffect, at: Offset, pole: Offset, ink: Color, progress: Float) {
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
        OrbitEffect.Copy -> for (sign in listOf(-1, 1)) {
            wave(at + Offset(1f, -.45f) * (sign * r * t), .52f, if (sign == 1) ink else gold)
        }
        OrbitEffect.Quote -> comet(at, pole, ink)
        OrbitEffect.React -> for (i in 0..7) {
            comet(at, at + Offset(cos(i * .7854f), sin(i * .7854f)) * r, gold)
        }
        OrbitEffect.Save -> {
            fourStar(at, r * (.22f + .85f * sin(3.14159f * t)), gold, fade)
            wave(at, .9f * fade, gold)
        }
        OrbitEffect.Translate -> for (i in 0..2) {
            val c = listOf(Color(0xFF5AB9E1), gold, Color(0xFF9575DB))[i]
            comet(at - Offset(r * .65f, 0f), at + Offset(r, (i - 1) * r * .66f), c)
        }
        OrbitEffect.Renew -> for (i in 0..1) {
            drawArc(ink, i * 180f + t * 320f, 145f, false, at - Offset(r, r) * .68f,
                Size(r * 1.36f, r * 1.36f), alpha = fade, style = Stroke(line, cap = StrokeCap.Round))
        }
        OrbitEffect.Fork -> for (sign in listOf(-1, 1)) {
            comet(at + Offset(0f, r * .4f), at + Offset(sign * r, -r), ink)
        }
        OrbitEffect.Edit -> comet(at + Offset(-r, r * .65f), at + Offset(r, -r * .65f), gold)
        OrbitEffect.Select -> for (i in 0..3) {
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
) {
    val p = Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere || !Infoset.env.active
    val clock = rememberAmbientSeconds(paused = still)
    val opening = remember { Animatable(if (still) 1f else 0f) }
    val burst = remember { Animatable(0f) }
    var chosen by remember { mutableStateOf<Int?>(null) }
    // Keep positions and action identity stable while the pending message streams.
    val items = remember(contact) { listOf(core) + satellites.sortedBy { it.effect.ordinal } + delete }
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
            if (!still) opening.animateTo(0f, tween(InfosetMotion.MID, easing = LinearEasing))
            close()
        } else if (still) opening.snapTo(1f) else opening.animateTo(1f, InfosetMotion.release())
    }
    LaunchedEffect(chosen) {
        val index = chosen ?: return@LaunchedEffect
        val effect = items.getOrNull(index)?.effect ?: return@LaunchedEffect close()
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (!still) burst.animateTo(1f, tween(if(effect==OrbitEffect.Remove) 440 else 310, easing = LinearEasing))
        val action=pending.firstOrNull { it.effect==effect }
        close()
        action?.run?.invoke()
    }
    BackHandler { if (chosen == null) closing = true }
    Popup(
        popupPositionProvider = WindowOrigin,
        onDismissRequest = { if (chosen == null) closing = true },
        properties = PopupProperties(focusable = false)
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().onGloballyPositioned { screenOrigin = it.localToScreen(Offset.Zero).takeIf { pos -> pos.isSpecified } }
                .graphicsLayer { alpha = opening.value.coerceIn(0f, 1f) }
                .background(p.base.copy(alpha = .78f))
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
                            if (change == null || changes.size > 1 || (!change.pressed && change.isConsumed)) {
                                drag = null
                                closing = true
                                break
                            }
                            if (drag != null || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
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
                .clickable(remember { MutableInteractionSource() }, null) { if (chosen == null) closing = true },
            contentAlignment = androidx.compose.ui.AbsoluteAlignment.TopLeft,
        ) {
            val density = LocalDensity.current
            val w = constraints.maxWidth.toFloat()
            val h = constraints.maxHeight.toFloat()
            val origin = screenOrigin ?: return@BoxWithConstraints
            val pole = contact?.origin?.minus(origin) ?: Offset(w * .5f, h * .5f)
            val points = remember(pole, count, w, h, density.density) {
                orbitSlots(pole, w, h, density.density, count)
            }
            val touch = drag ?: contact?.takeIf { it.moved && !it.cancelled }?.finger?.minus(origin)
            val hover = if (closing) null else touch?.let {
                orbitSelection(it, points, with(density) { 37.dp.toPx() })
            }
            LaunchedEffect(hover) {
                if (hover != null && chosen == null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            LaunchedEffect(contact?.released, popupRelease) {
                if ((popupRelease || contact?.released == true && contact.moved) && chosen == null && !closing) {
                    if (hover == null) closing = true else chosen = hover
                }
            }
            val target = chosen ?: hover
            // Keep each spring alive across reversals. The departing projection recedes as the
            // next one forms, without restarting the galaxy or committing the old selection.
            val pulls = items.indices.map { index ->
                animateFloatAsState(
                    if (target == index) 1f else 0f,
                    if (still) snap() else if (target == index) InfosetMotion.press() else InfosetMotion.cancel(),
                    label = "Orbit attraction",
                )
            }
            Canvas(Modifier.fillMaxSize()) {
                val u = opening.value.coerceIn(0f,1f)
                val exit = burst.value
                val t = clock.value
                val ink = androidx.compose.ui.graphics.lerp(p.accent, p.signal, clamp01(pulls.last().value))
                val r = 86.dp.toPx() * (.7f + .3f * u)
                halo(pole, r * 2.6f, p.accent, .24f * u)
                // Dust lanes of a tilted spiral galaxy, with a luminous central bulge.
                rotate(-24f, pole) {
                    for (i in 0 until (if (still) 90 else 250)) {
                        val f = (i * 73 % 251) / 251f
                        val angle = f * 5.8f + i % 2 * 3.14159f + t * .085f
                        val distance = r * (.2f + 2.15f * f) * (if (closing) 2.6f - 1.6f * u else 1f)
                        val scatter = r * (.03f + f * .17f) * sin(i * 47f)
                        val at = pole + Offset(cos(angle) * distance, sin(angle) * distance * .54f + scatter)
                        val color = if (i % 6 == 0) p.gold else ink
                        drawCircle(color, (.55f + .7f * (1f - f)).dp.toPx(), at,
                            alpha = u * (.24f + .56f * (1f - f)))
                        if (i % 23 == 0) fourStar(at, 3.6.dp.toPx(), color, u * (.72f + .26f * sin(t + i)))
                    }
                    for (i in 0..2) {
                        val a = r * (.64f + i * .72f)
                        val b = a * .52f
                        drawArc(ink, 18f + i * 151f + t * 4f, 224f, false,
                            pole - Offset(a, b), Size(2 * a, 2 * b), alpha = .32f * u, style = Stroke(.85.dp.toPx()))
                    }
                }
                val retreat = if(closing) 1f-u else 0f
                val consume = if(chosen==count-1) exit*exit else 0f
                val atCore = if(consume>0f) pole+(points.last()-pole)*consume else pole
                val coreRadius = r*.31f*(1f-consume*.94f)*(1f-retreat*.83f)
                halo(atCore,coreRadius*2.3f,p.gold,.52f*u)
                if (closing && !still) orbitDust(pole, points, p, retreat)
                aireCore(atCore, coreRadius, p, spin = t * .22f + retreat*3f, ringTilt = -.34f, starAlpha = u,
                    detail = if (still) .65f else 1f)
                for (index in items.indices) {
                    val strength = clamp01(pulls[index].value) * u
                    if (strength < .006f) continue
                    val at = points[index]
                    val accent = if (index == count - 1) p.signal else p.accent
                    projectOrbit(items[index].effect, pole, at, touch ?: at, p, t, strength, exit, still)
                    halo(at, 66.dp.toPx(), accent, .46f * strength * (1f - exit))
                    if (exit > 0f && index == chosen) orbitFinish(items[index].effect, at, pole, accent, exit)
                }
            }
            items.forEachIndexed { index, action ->
                val focus = target == index
                val scale =
                    animateFloatAsState(
                        if (focus) 1.09f else if (target!=null) .90f else 1f,
                        if (still) snap() else if (focus) InfosetMotion.press() else InfosetMotion.release(),
                        label = "Orbit node"
                    )
                val at = points[index]
                val diameter = when (action.effect) {
                    OrbitEffect.Fork -> 63.dp
                    OrbitEffect.Translate -> 50.dp
                    OrbitEffect.Copy, OrbitEffect.Quote -> 64.dp
                    OrbitEffect.Remove -> 62.dp
                    else -> 57.dp
                }
                val ink = if (index == count - 1) p.signal else p.accent
                Column(
                    Modifier.absoluteOffset {
                        val half = diameter.toPx() * .5f
                        IntOffset((at.x - half).roundToInt(), (at.y - half).roundToInt())
                    }.size(diameter).graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        val show = (opening.value * 1.22f - .022f * index).coerceIn(0f, 1f)
                        alpha = (if(target!=null && !focus) .64f else 1f) * show * (1f - burst.value * if (focus) 1f else 1.9f).coerceAtLeast(0f)
                        scaleX = scale.value * (.65f + .35f * show)
                        scaleY = scaleX
                        if (!still) {
                            val pull = ((touch ?: at) - at) * clamp01(pulls[index].value)
                            rotationX=-pull.y.coerceIn(-(28f*this.density),(28f*this.density))/this.density*.24f
                            rotationY=pull.x.coerceIn(-(28f*this.density),(28f*this.density))/this.density*.24f
                            cameraDistance=9f*this.density
                        }
                        rotationZ = if (closing) (1f - show) * 42f else 0f
                        translationX = (pole.x - at.x) * (1f - show) + if (closing) sin(show * 3.14159f) * (at.y - pole.y) * .35f else 0f
                        translationY = (pole.y - at.y) * (1f - show)
                    }.drawWithCache {
                        val rim = Brush.radialGradient(
                            listOf(Color.Transparent, ink.copy(alpha = .13f)),
                            center = Offset(size.width * .35f, size.height * .28f),
                            radius = size.width,
                        )
                        onDrawWithContent {
                            val radius = size.minDimension * .5f
                            val attraction = clamp01(pulls[index].value)
                            val phase = clock.value * 1.75f + index
                            if (action.effect == OrbitEffect.Remove) {
                                drawCircle(Brush.radialGradient(listOf(Color.Black, Color.Transparent), center, radius),
                                    alpha = .73f + .27f * attraction)
                                drawCircle(Color.Black, radius * (.71f + .28f * attraction), alpha = .75f + .25f * attraction)
                            }
                            drawContent()
                            drawCircle(rim)
                            drawCircle(Brush.linearGradient(listOf(Color.White.copy(alpha = .88f),
                                ink.copy(alpha = .06f), p.glow.copy(alpha = .68f))),
                                radius - 1.dp.toPx(), style = Stroke(1.6.dp.toPx()))
                            drawArc(p.glow, 25f, 100f, false, alpha = .45f, style = Stroke(2.2.dp.toPx()))
                            if (attraction > .01f) {
                                repeat(3) { j ->
                                    val a = phase * 83f + 120f * j
                                    val d = radius + (2 + j).dp.toPx() * attraction
                                    drawArc(if (j == 0) p.gold else ink, a, 70f, false,
                                        center - Offset(d, d), Size(d * 2f, d * 2f), alpha = attraction,
                                        style = Stroke(1.25.dp.toPx(), cap = StrokeCap.Round))
                                    fourStar(center + Offset(cos(a * TAU / 360f), sin(a * TAU / 360f)) * d,
                                        4.dp.toPx(), p.gold, attraction)
                                }
                            }
                            drawArc(Color.White, 204f, 74f, false, alpha = .79f, style = Stroke(1.4.dp.toPx()))
                            val orbit = center + Offset(cos(phase),sin(phase)) * radius
                            when (action.effect) {
                                OrbitEffect.Remove -> repeat(14) { k ->
                                    val d = 1f - ((clock.value * .38f + attraction * .4f + k / 14f) % 1f)
                                    val angle = k * 2.4f + 5f * d
                                    val dot = center + Offset(cos(angle), sin(angle)) * (radius * (.68f + .55f * d))
                                    drawCircle(p.gold, 1.45.dp.toPx(), dot, alpha = 1f - d)
                                }
                                OrbitEffect.React -> { halo(orbit, 11.dp.toPx(), p.gold, .7f); drawCircle(p.gold, 4.dp.toPx(), orbit) }
                                OrbitEffect.Copy -> for (sign in listOf(-1f,1f)) {
                                    val planet = center + Offset(sign * radius * (.78f + .23f * sin(phase)), -radius * .42f)
                                    halo(planet, 13.dp.toPx(), ink, .74f)
                                    drawCircle(ink, 6.dp.toPx(), planet)
                                    drawCircle(Color.White, 2.dp.toPx(), planet - Offset(2.dp.toPx(), 2.dp.toPx()))
                                }
                                OrbitEffect.Fork -> for (side in listOf(-1f,1f)) {
                                    val mirror = center + Offset(side * radius * .82f, sin(phase) * radius * .53f)
                                    drawCircle(if (side > 0f) p.gold else ink, 5.dp.toPx(), mirror)
                                    drawArc(ink, if (side < 0f) 135f else -45f, 90f, false,
                                        center - Offset(radius, radius) + Offset(side * 3.dp.toPx(),0f),
                                        size, alpha = .7f, style = Stroke(1.dp.toPx()))
                                }
                                OrbitEffect.Quote -> rotate(-28f,center) {
                                    val ring = Offset(radius * 1.24f,radius * .38f)
                                    drawOval(p.gold,center-ring,Size(ring.x*2,ring.y*2),alpha=.72f,style=Stroke(1.dp.toPx()))
                                }
                                OrbitEffect.Translate -> drawArc(p.gold,phase*60f,125f,false,style=Stroke(2.dp.toPx()))
                                else -> Unit
                            }
                            val a = index * 2.4f + clock.value * .35f
                            val moon = center + Offset(cos(a), sin(a)) * (size.width * .5f)
                            drawCircle(p.sheet, 4.dp.toPx(), moon)
                            drawCircle(if (focus) p.gold else ink, 2.45.dp.toPx(), moon)
                            drawArc(ink, index * 137f, 83f, false, alpha = .63f, style = Stroke(1.3.dp.toPx()))
                        }
                    }.hairlineGlass(CircleShape, p, if (action.effect == OrbitEffect.Remove) .04f else if (focus) .91f else .82f, if (focus) 9.dp else 4.dp)
                        .clickable(role = Role.Button, onClickLabel = action.label) { if (!closing && chosen == null) chosen = index },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    val iconSize = if (diameter >= 62.dp) 21.dp else 17.dp
                    if (action.effect == OrbitEffect.Select) {
                        Canvas(Modifier.size(iconSize)) {
                            val unit = size.width / 18f
                            for (row in listOf(5f, 13f)) {
                                drawLine(ink, Offset(1f, row) * unit, Offset(3f, row + 2f) * unit,
                                    1.6f * unit, cap = StrokeCap.Round)
                                drawLine(ink, Offset(3f, row + 2f) * unit, Offset(7f, row - 2f) * unit,
                                    1.6f * unit, cap = StrokeCap.Round)
                                drawLine(ink, Offset(10f, row) * unit, Offset(17f, row) * unit,
                                    1.6f * unit, cap = StrokeCap.Round)
                            }
                        }
                    } else {
                        Icon(action.icon, null, Modifier.size(iconSize),
                            tint = if (action.effect == OrbitEffect.Remove) Color(0xFFFFAD9C) else ink)
                    }
                    val title = when (action.effect) {
                        OrbitEffect.Remove -> "移除"
                        OrbitEffect.Fork -> "分支"
                        OrbitEffect.Renew -> "重答"
                        OrbitEffect.Save -> if (action.label == "取消收藏") "已收藏" else "收藏"
                        else -> action.label
                    }
                    Text(
                        title,
                        style = Infoset.type.label.copy(fontSize = 11.sp, lineHeight = 13.sp, letterSpacing = 0.sp),
                        color = if (action.effect == OrbitEffect.Remove) Color.White else p.ink,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
