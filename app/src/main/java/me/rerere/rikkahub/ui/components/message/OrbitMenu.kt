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

internal data class OrbitAction(val icon: ImageVector, val label: String, val run: () -> Unit)

internal class OrbitContact {
    var layout: LayoutCoordinates? = null
    var origin: Offset? = null
    var finger by mutableStateOf<Offset?>(null)
    var active by mutableStateOf(false)
    var released by mutableStateOf(false)
    var moved by mutableStateOf(false)

    fun open() {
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
                fun project(point: Offset) = contact.layout?.takeIf { it.isAttached }?.localToWindow(point)
                contact.finger = project(first.position)
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == first.id } ?: break
                    if (contact.active) {
                        val point = project(change.position)
                        contact.finger = point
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

@Composable
internal fun OrbitMenu(
    core: OrbitAction,
    satellites: List<OrbitAction>,
    delete: OrbitAction,
    dismiss: () -> Unit,
    contact: OrbitContact?,
) {
    val p = Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val clock = rememberAmbientSeconds(paused = still)
    val opening = remember { Animatable(if (still) 1f else 0f) }
    val burst = remember { Animatable(0f) }
    var chosen by remember { mutableStateOf<Int?>(null) }
    val items = satellites + delete + core
    val count = items.size - 1
    val haptic = LocalHapticFeedback.current
    val pending by rememberUpdatedState(items)
    val close by rememberUpdatedState(dismiss)
    LaunchedEffect(still) { if (!still) opening.animateTo(1f, tween(310)) }
    LaunchedEffect(chosen) {
        val index = chosen ?: return@LaunchedEffect
        val action = pending.getOrNull(index) ?: return@LaunchedEffect close()
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (index == count) action.run()
        if (!still) burst.animateTo(1f, tween(if (index == count) 345 else 165))
        close()
        if (index != count) action.run()
    }
    BackHandler { close() }
    Popup(
        popupPositionProvider = WindowOrigin,
        onDismissRequest = dismiss,
        properties = PopupProperties(focusable = false)
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().background(p.base.copy(alpha = .76f))
                .clickable(remember { MutableInteractionSource() }, null) { if (chosen == null) close() },
        ) {
            val density = LocalDensity.current
            val w = constraints.maxWidth.toFloat()
            val h = constraints.maxHeight.toFloat()
            val radius =
                minOf(
                    with(density) { 129.dp.toPx() },
                    (minOf(w, h) * .5f - with(density) { 41.dp.toPx() }).coerceAtLeast(1f)
                )
            val mx = minOf(w * .5f, radius + with(density) { 38.dp.toPx() })
            val my = minOf(h * .5f, radius + with(density) { 56.dp.toPx() })
            val anchor = contact?.origin ?: Offset(w / 2, h / 2)
            val pole = Offset(anchor.x.coerceIn(mx, w - mx), anchor.y.coerceIn(my, h - my))
            val points = remember(pole, count, radius) {
                List(count) { i -> pole + Offset(nodeX(i, count), nodeY(i, count)) * radius } + pole
            }
            val hover = if (contact?.moved == true) {
                contact.finger?.let {
                    orbitSelection(it, points, with(density) { 37.dp.toPx() })
                }
            } else {
                null
            }
            LaunchedEffect(hover) {
                if (hover != null && chosen == null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            LaunchedEffect(contact?.released) {
                if (contact?.released == true && contact.moved && chosen == null) {
                    if (hover == null) close() else chosen = hover
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                val u = opening.value
                val exit = burst.value
                val t = clock.value
                val ink = if ((chosen ?: hover) == count - 1) p.signal else p.accent
                val r = radius * (.6f + .4f * u)
                halo(pole, r * 1.74f, ink, .28f * u)
                if (anchor != pole) {
                    drawLine(p.line2, anchor, pole, .7.dp.toPx(), alpha = u)
                    fourStar(anchor, 6.dp.toPx(), p.gold, u)
                }
                for (track in 0..5) {
                    val size = r * listOf(.35f, .53f, .66f, .72f, 1f, 1.29f)[track]
                    drawCircle(if (track ==
                        2) {
                        p.gold
                    } else {
                        ink
                    }, size, pole, alpha = u * (.19f + .12f * (track % 2)), style = Stroke(.7.dp.toPx()))
                    val angle = t * (.16f + track * .09f) * (if (track % 2 == 0) -1f else 1f) + track
                    fourStar(pole + Offset(cos(angle), sin(angle)) * size, 4.dp.toPx(), ink, u, p.glow)
                }
                for (i in 0 until 144) {
                    val d = Offset(nodeX(i, 144), nodeY(i, 144))
                    val long = i % 12 == 0
                    drawLine(ink, pole + d * (r * .68f), pole + d * (r * if (long) .77f else .70f), .7.dp.toPx(), alpha =
                        .54f * u)
                    val phase = i * 2.399f + t * .045f
                    val distance = r * (.4f + (i * 83 % 97) / 88f + exit * (i % 9) * .12f)
                    val dust = pole + Offset(cos(phase), sin(phase)) * distance
                    drawCircle(if (long) p.gold else ink, (.55f + exit * 1.1f).dp.toPx(), dust, alpha =
                        u * (.56f + .3f * sin(i + t)))
                    if (long) fourStar(dust, (3f + exit * 4f).dp.toPx(), p.gold, u)
                }
                for (i in 0 until count) {
                    drawLine(ink, points[i], points[(i + 3) % count], .65.dp.toPx(), alpha = .28f * u)
                }
                (chosen ?: hover)?.let { index ->
                    val at = points[index]
                    drawLine(ink, pole, at, 1.5.dp.toPx(), alpha = .7f)
                    halo(at, 68.dp.toPx(), ink, .52f)
                    if (exit > 0f) {
                        drawCircle(ink, r * exit, at, style = Stroke(1.dp.toPx()), alpha = 1f - exit)
                        fourStar(at, r * .88f * sin(exit * 3.14159f), p.gold, 1f - exit, p.glow)
                    }
                }
            }
            items.forEachIndexed { index, action ->
                val focus = (chosen ?: hover) == index
                val scale =
                    animateFloatAsState(
                        if (focus) 1.12f else 1f,
                        if (still) snap() else spring(.82f, 710f),
                        label = "Orbit node"
                    )
                val at = points[index]
                val diameter = if (index == count) 67.dp else 60.dp
                val ink = if (index == count - 1) p.signal else p.accent
                Column(
                    Modifier.absoluteOffset {
                        val half = diameter.toPx() * .5f
                        IntOffset((at.x - half).roundToInt(), (at.y - half).roundToInt())
                    }.size(diameter).graphicsLayer {
                        val show = opening.value
                        alpha = show * (1f - burst.value)
                        scaleX = scale.value * (.65f + .35f * show)
                        scaleY = scaleX
                        translationX = (pole.x - at.x) * (1f - show)
                        translationY = (pole.y - at.y) * (1f - show)
                    }.hairlineGlass(CircleShape, p, if (focus) .91f else .82f, if (focus) 9.dp else 4.dp)
                        .clickable(role = Role.Button) { if (chosen == null) chosen = index },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    Icon(action.icon, null, Modifier.size(18.dp), tint = ink)
                    Text(if (index ==
                        count - 1) {
                        "移除"
                    } else {
                        action.label
                    }, style = MaterialTheme.typography.labelSmall, color = p.ink, maxLines = 1)
                }
            }
        }
    }
}
