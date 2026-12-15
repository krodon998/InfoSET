package me.rerere.rikkahub.ui.components.message

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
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

@Composable
internal fun OrbitInteraction(
    current: List<OrbitAction>,
    dismiss: () -> Unit,
    contact: OrbitContact?,
    bounds: OrbitBounds?,
    page: androidx.compose.ui.graphics.layer.GraphicsLayer,
    still: Boolean,
) {
    val items = remember(contact) { current }
    val clock = rememberAmbientSeconds(paused = still)
    val opening = remember { Animatable(if (still) 1f else 0f) }
    val burst = remember { Animatable(0f) }
    var chosen by remember { mutableStateOf<Int?>(null) }
    // Keep positions and action identity stable while the pending message streams.
    val count = items.size
    val haptic = LocalHapticFeedback.current
    val pending by rememberUpdatedState(current)
    val close by rememberUpdatedState(dismiss)
    var closing by remember { mutableStateOf(false) }
    var screenOrigin by remember { mutableStateOf<Offset?>(null) }
    var drag by remember { mutableStateOf<Offset?>(null) }
    var dragReleased by remember { mutableStateOf(false) }
    LaunchedEffect(contact?.cancelled) {
        if (contact?.cancelled == true && chosen == null) closing = true
    }
    LaunchedEffect(still, closing) {
        if (closing) {
            if (!still)
                opening.animateTo(0f, tween(InfosetMotion.SHORT, easing = FastOutLinearInEasing))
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
                tween(if (effect == OrbitEffect.Remove) 590 else 510, easing = LinearEasing),
            )
        }
        val action = pending.firstOrNull { it.effect == effect }
        close()
        action?.run?.invoke()
    }
    BackHandler { if (chosen == null) closing = true }
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .onGloballyPositioned {
                screenOrigin = it.localToScreen(Offset.Zero).takeIf { pos -> pos.isSpecified }
            }
            .graphicsLayer { alpha = opening.value.coerceIn(0f, 1f) }
            .pointerInput(Unit) {
                // A stationary release pins the menu. A subsequent drag can still preview and
                // commit. Leave ordinary taps and accessibility activations to clickable.
                awaitEachGesture {
                    val down = awaitFirstDown(false, PointerEventPass.Initial)
                    if (closing || chosen != null) return@awaitEachGesture
                    dragReleased = false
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
                            dragReleased = drag != null
                            break
                        }
                    }
                }
            }
            .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "收起消息操作") {
                if (chosen == null) closing = true
            },
        contentAlignment = androidx.compose.ui.AbsoluteAlignment.TopLeft,
    ) {
        val density = LocalDensity.current
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val origin = screenOrigin ?: return@BoxWithConstraints
        val pole =
            contact?.origin?.takeIf { it.isSpecified }?.minus(origin)
                ?: bounds?.rect()?.center?.minus(origin)
                ?: Offset(w * .5f, h * .5f)
        val field =
            remember(pole, count, w, h, density.density, bounds) {
                orbitFieldGeometry(
                    pole,
                    w,
                    h,
                    density.density,
                    count,
                    bounds?.rect()?.translate(-origin),
                )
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
        LaunchedEffect(contact?.released, dragReleased) {
            if (
                (dragReleased || contact?.released == true && contact.moved) &&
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
            page,
        ) { index ->
            if (!closing && chosen == null) chosen = index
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

/**
 * The same optical surface is used by the inline gesture layer and the device-independent preview.
 */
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
    page: androidx.compose.ui.graphics.layer.GraphicsLayer,
    choose: (Int) -> Unit,
) {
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
    val density = LocalDensity.current
    val night = MaterialTheme.colorScheme.surface.luminance() < .42f
    val paper = if (night) Color(0xff171e2a) else Color(0xfff4f7fa)
    val ink = if (night) Color(0xffedf1f5) else Color(0xff253342)
    val tint = if (night) Color(0xffadbccf) else Color(0xff536c84)
    val danger = if (night) Color(0xffe0b8b4) else Color(0xff93615f)
    val aimX =
        animateFloatAsState(
            touch?.x ?: pole.x,
            if (still) snap() else InfosetMotion.press(),
            label = "Refraction x",
        )
    val aimY =
        animateFloatAsState(
            touch?.y ?: pole.y,
            if (still) snap() else InfosetMotion.press(),
            label = "Refraction y",
        )
    val stage = remember(field, pole, density.density) { field.aperture(pole, density.density) }
    val focusAt =
        remember(field, target, density.density) {
            target?.let { field.focus(it, density.density, stage) }
        }
    Canvas(Modifier.fillMaxSize()) {
        val u = opening.value.coerceIn(0f, 1f)
        val exit = burst.value.coerceIn(0f, 1f)
        val a = u * (1f - exit)
        drawRect(paper, alpha = (if (still) .47f else .35f) * a)
        if (stage != null) {
            val slot = target?.let { field.slots[it] }
            drawCelestial(
                stage,
                pulls,
                target?.let { items[it].effect },
                slot,
                Offset(aimX.value, aimY.value),
                clock.value,
                u,
                exit,
                still,
                night,
            )
        }
        field.bubble?.let { rect ->
            val shape =
                Path().apply {
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            rect,
                            androidx.compose.ui.geometry.CornerRadius(15.dp.toPx()),
                        )
                    )
                }
            clipPath(shape) { drawLayer(page) }
            drawPath(shape, tint, alpha = .26f * a, style = Stroke(.8.dp.toPx()))
        }
        val index = target
        if (index != null && focusAt != null && !still) {
            val at = field.slots[index]
            val color = if (items[index].effect == OrbitEffect.Remove) danger else tint
            val pressure = pulls[index].second.value.coerceIn(0f, 1f)
            val pointer = Offset(aimX.value, aimY.value)
            val drift = (pointer - at) / 6f
            val reach = drift * minOf(1f, 14.dp.toPx() / drift.getDistance().coerceAtLeast(1f))
            val v = focusAt - at
            val from = at + v * .24f
            val to = at + v * .76f
            val bend = (from + to) * .5f + reach + Offset(v.y, -v.x) * .09f
            val track =
                Path().apply {
                    moveTo(from.x, from.y)
                    quadraticTo(bend.x, bend.y, to.x, to.y)
                }
            drawPath(
                track,
                color,
                .37f * a * pressure,
                style = Stroke(.72.dp.toPx(), cap = StrokeCap.Round),
            )
            val phase = (clock.value * .91f) % 1f
            val spark =
                from * (1f - phase) * (1f - phase) +
                    bend * 2f * phase * (1f - phase) +
                    to * phase * phase
            drawCircle(color, 1.8.dp.toPx(), spark, alpha = a * pressure)
            if (exit > 0f) orbitFinish(items[index].effect, at, pole, color, exit)
        }
    }
    items.forEachIndexed { index, action ->
        val focus = target == index
        val at = field.slots[index]
        val scale = pulls[index].second
        val edge = minOf(at.x, field.width - at.x, at.y, field.height - at.y)
        val maxD = with(density) { (edge * 2f / 1.21f).toDp() }
        val diameter =
            minOf(
                    maxD,
                    when (index) {
                        0 -> 58.dp
                        1,
                        3 -> 54.dp
                        2,
                        4,
                        7 -> 49.dp
                        else -> 46.dp
                    },
                )
                .coerceAtLeast(44.dp)
        val hit = maxOf(48.dp, diameter)
        // Include the whole cast shadow in the fading layer. Keep the padding outside
        // clickable so neither the touch area nor the accessibility bounds move.
        val gutter =
            with(density) {
                ((minOf(field.width, field.height).toDp() - hit) * .5f).coerceIn(0.dp, 22.dp)
            }
        val layerSize = hit + gutter * 2
        val pen = if (action.effect == OrbitEffect.Remove) danger else ink
        val shimmer = if (action.effect == OrbitEffect.Remove) danger else tint
        Box(
            modifier =
                Modifier.absoluteOffset {
                        IntOffset(
                            (at.x - layerSize.toPx() * .5f).roundToInt(),
                            (at.y - layerSize.toPx() * .5f).roundToInt(),
                        )
                    }
                    .size(layerSize)
                    .zIndex(if (focus) 1f else 0f)
                    .graphicsLayer {
                        val pressure = scale.value.coerceIn(0f, 1f)
                        val show =
                            if (still) 1f
                            else window(opening.value, index * .019f, .82f + index * .019f)
                        val exit = burst.value.coerceIn(0f, 1f)
                        // Fade the assembled optic, not its separate backdrop samples. Otherwise
                        // a second copy of the original text becomes visible on the way out.
                        compositingStrategy =
                            if (exit > 0f || closing)
                                androidx.compose.ui.graphics.CompositingStrategy.Auto
                            else androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                        val phase = clock.value * 1.45f + index * 2.4f
                        val curl = sin((1f - show) * 3.14159f) * (if (closing) .14f else .215f)
                        val pointer = Offset(aimX.value, aimY.value)
                        val delta = pointer - at
                        val distance = delta.getDistance().coerceAtLeast(1f)
                        val direction = delta / distance
                        val wake =
                            if (touch == null) 0f
                            else (1f - distance / 123.dp.toPx()).coerceIn(0f, 1f)
                        val force =
                            direction *
                                (pressure * minOf(distance * .25f, 5.dp.toPx()) -
                                    (1f - pressure) * wake * 8.dp.toPx())
                        val idle =
                            Offset(cos(phase), sin(phase * .71f)) *
                                (1.9.dp.toPx() * (1f - pressure))
                        val move = if (still) Offset.Zero else force + idle
                        // Keep the selected lens in place until its star arrives.
                        val release = if (focus) window(exit, .74f, 1f) else window(exit, 0f, .61f)
                        val fall = (1f - show) + if (focus) 0f else release * release * .38f
                        translationX = (pole.x - at.x) * fall + (at.y - pole.y) * curl + move.x
                        translationY = (pole.y - at.y) * fall - (at.x - pole.x) * curl + move.y
                        alpha = show * (1f - release) * (if (target != null && !focus) .89f else 1f)
                        val zoom = 1f + .235f * pressure - .065f * wake * (1f - pressure)
                        scaleX = (.26f + .74f * show) * zoom * (1f - .57f * release)
                        scaleY = scaleX
                        if (!still) {
                            rotationX = -move.y / this.density * 1.3f
                            rotationY = move.x / this.density * 1.3f
                            cameraDistance = 10f * this.density
                        }
                    }
                    .padding(gutter)
                    .testTag("chat.orbit." + action.effect.name)
                    .clickable(role = Role.Button, onClickLabel = action.label) { choose(index) },
            contentAlignment = Alignment.Center,
        ) {
            val icon = if (action.effect == OrbitEffect.Select) MultiSelectIcon else action.icon
            Box(
                Modifier.size(diameter)
                    .lensSurface(page, at, night, shimmer, scale, clock, still, index),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = action.label,
                    tint = pen,
                    modifier = Modifier.size(if (index < 2) 24.dp else 21.dp),
                )
            }
        }
    }
    if (target != null && focusAt != null) {
        val action = items[target]
        val tone = if (action.effect == OrbitEffect.Remove) danger else ink
        val strength = pulls[target].second
        val caption = action.shortName()
        val glyph = if (action.effect == OrbitEffect.Select) MultiSelectIcon else action.icon
        val bodyWidth = if (caption.length <= 2) 90.dp else 108.dp
        Row(
            Modifier.absoluteOffset {
                    IntOffset(
                        (focusAt.x - bodyWidth.toPx() / 2f).roundToInt(),
                        (focusAt.y - 23.dp.toPx()).roundToInt(),
                    )
                }
                .size(bodyWidth, 46.dp)
                .graphicsLayer {
                    val f = strength.value.coerceIn(0f, 1f)
                    alpha = f * opening.value.coerceIn(0f, 1f) * (1f - burst.value)
                    val slide = (field.slots[target] - focusAt) * (1f - f)
                    translationX = slide.x
                    translationY = slide.y
                    scaleX = .54f + .46f * f
                    scaleY = scaleX
                }
                .clearAndSetSemantics {}
                .drawWithCache {
                    val shade =
                        Brush.radialGradient(
                            listOf(paper, paper.copy(.91f), Color.Transparent),
                            size.center,
                            size.width * .54f,
                        )
                    onDrawBehind { drawOval(shade) }
                },
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                glyph,
                null,
                Modifier.size(26.dp).drawWithContent {
                    drawContent()
                    if (!still) markAction(action.effect, tone, clock.value, strength.value)
                },
                tint = tone,
            )
            Text(
                caption,
                color = tone,
                style =
                    Infoset.type.title.copy(
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
