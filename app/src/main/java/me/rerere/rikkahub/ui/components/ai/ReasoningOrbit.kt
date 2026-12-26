package me.rerere.rikkahub.ui.components.ai

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.aireCore
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.halo
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds

private val orbitColors = listOf(
    Color(0xFFB2D4F5),
    Color(0xFF78D9FA),
    Color(0xFF6F9FFF),
    Color(0xFF9C86FF),
    Color(0xFFD795FF),
    Color(0xFFFFA1B8),
    Color(0xFFFFD290),
)

// One cached stroke per ring. The fade follows the label on the upper arc only.
private class OrbitMarks(orbit: ReasoningOrbit, index: Int, column: OrbitColumn) {
    val path = Path()
    private val radius = orbit.radius(index)
    private val label = Offset(column.dx, -column.rise(radius))
    private val fade = column.width * .5f + 10f * orbit.unit
    private val color = orbitColors[index.coerceAtMost(orbitColors.lastIndex)]
    val ink = Brush.radialGradient(
        0f to color.copy(alpha = 0f),
        .48f to color.copy(alpha = .06f),
        1f to color,
        center = label,
        radius = fade,
    )
    val stars = mutableListOf<Offset>()
    val dust = mutableListOf<Offset>()

    init {
        repeat(ORBIT_TICKS) { tick ->
            val angle = orbitTickAngle(tick)
            val axis = Offset(cos(angle), sin(angle))
            val tip = (if (tick % 6 == 0) 4f else 1.5f) * orbit.unit
            val from = axis * (radius - tip)
            val to = axis * (radius + tip)
            path.moveTo(from.x, from.y)
            path.lineTo(to.x, to.y)
            if ((axis * radius - label).getDistance() >= fade) {
                if (tick % 12 == 0) {
                    stars.add(axis * (radius + orbit.step * .26f))
                } else if (tick % 3 == 0) {
                    dust.add(axis * (radius + orbit.step * .22f * sin(index * 7f + tick * 32f)))
                }
            }
        }
    }
}

@Composable
private fun OrbitLabel(
    text: String,
    color: Color,
    active: Boolean,
    backdrop: HazeState?,
    modifier: Modifier,
) {
    val shape = RoundedCornerShape(50)
    val base = Color(0xFF09193E)
    val lens = if (backdrop != null) {
        val recipe = LocalSettings.current.displaySetting.glassLab.resolve(GlassSurface.Lens)
        Modifier.chatSurfaceGlass(
            backdrop, base, shape, GlassSurface.Lens,
            recipe.copy(
                rim = minOf(2.5f, recipe.rim),
                displacement = minOf(3.5f, recipe.displacement),
                blur = minOf(1.25f, recipe.blur),
                light = recipe.light * .60f,
                dispersion = recipe.dispersion * .5f,
            ),
            lensPressed = active,
        )
    } else {
        Modifier
    }
    val fill = remember(active, color) {
        Brush.verticalGradient(
            if (active) {
                listOf(Color.White.copy(.90f), color.copy(.93f), color.copy(.80f))
            } else {
                listOf(Color(0xCE243960), base.copy(.84f), Color(0xD0182D54))
            }
        )
    }
    val rim = remember(color) {
        Brush.linearGradient(
            0f to Color.White.copy(.86f),
            .32f to color.copy(.35f),
            .63f to Color.White.copy(.16f),
            1f to color.copy(.80f),
        )
    }
    Box(
        modifier.clip(shape).border(.75.dp, rim, shape).then(lens).background(fill),
        contentAlignment = Alignment.Center,
    ) {
        IText(text, Infoset.type.label, color = if (active) Color(0xFF07183A) else Color.White, maxLines = 1)
    }
}

@Composable
internal fun OrbitPicker(
    orbit: ReasoningOrbit,
    labels: List<String>,
    selected: Int,
    hover: Int?,
    holding: Boolean,
    finger: () -> Offset,
    anchor: Offset,
) {
    val p = Infoset.palette
    val env = Infoset.env
    val still = env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active
    val reveal = animateFloatAsState(
        if (holding) 1f else 0f,
        if (still) snap() else if (holding) InfosetMotion.release() else InfosetMotion.cancel(),
        label = "Orbit expansion",
    )
    if (!holding && reveal.value < .005f) return
    val time = rememberAmbientSeconds(paused = still)
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val choice = (hover ?: selected).coerceIn(labels.indices)
    val measurer = rememberTextMeasurer()
    val style = Infoset.type.label
    val textSize = remember(measurer, style, labels) {
        labels.map { measurer.measure(it, style = style, maxLines = 1).size }
    }
    val column = orbit.column(anchor.x, window.width.toFloat(), textSize.maxOf { it.width }.toFloat())
    val labelHeight = minOf(orbit.step - 2f * orbit.unit, textSize.maxOf { it.height } + 4f * orbit.unit)
    val marks = remember(orbit, column) { List(orbit.count) { OrbitMarks(orbit, it, column) } }
    val ticks = remember(orbit) { Stroke(.56f * orbit.unit, cap = StrokeCap.Round) }
    val backdrop = if (!still && android.os.Build.VERSION.SDK_INT >= 33) rememberHazeState() else null
    val focus = animateFloatAsState(
        orbit.radius(choice),
        if (still) snap() else androidx.compose.animation.core.spring(dampingRatio = .78f, stiffness = 360f),
        label = "Orbit highlight"
    )
    val ink by animateColorAsState(
        orbitColors[choice.coerceAtMost(orbitColors.lastIndex)],
        if (still) snap() else androidx.compose.animation.core.tween(185),
        label = "Orbit spectrum",
    )
    val lock = animateFloatAsState(
        if (hover == null) 0f else 1f,
        if (still) snap() else if (hover == null) InfosetMotion.cancel() else InfosetMotion.press(),
        label = "Orbit lock",
    )
    Popup(
        alignment = androidx.compose.ui.AbsoluteAlignment.TopLeft,
        offset = IntOffset((24f * orbit.unit - anchor.x).roundToInt(), (24f * orbit.unit - anchor.y).roundToInt()),
        properties = PopupProperties(
            focusable = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            clippingEnabled = false,
        ),
    ) {
        Box(Modifier.size(with(density) { window.width.toDp() }, with(density) { window.height.toDp() }).testTag("chat.reasoning.orbits"),
            contentAlignment = androidx.compose.ui.AbsoluteAlignment.TopLeft,
        ) {
            Canvas(Modifier.matchParentSize().drawWithCache {
                val veil = Brush.radialGradient(
                    0f to Color(0xF008194A),
                    .8f to Color(0xDF101B43),
                    1f to Color.Transparent,
                    center = anchor,
                    radius = orbit.extent + 18.dp.toPx(),
                )
                val bloom = Brush.radialGradient(
                    listOf(Color.White, ink, Color.Transparent),
                    anchor,
                    42.dp.toPx()
                )
                onDrawBehind {
                    val progress = reveal.value.coerceIn(0f, 1f)
                    drawRect(veil, alpha = progress)
                    drawCircle(bloom, 42.dp.toPx(), anchor, alpha = .72f * progress)
                }
            }) {}
            Canvas(
                Modifier.matchParentSize()
                    .then(if (backdrop != null) Modifier.hazeSource(backdrop) else Modifier)
                    .graphicsLayer { alpha = reveal.value.coerceIn(0f, 1f) }
            ) {
                val progress = reveal.value.coerceIn(0f, 1f)
                val clock = time.value
                val touch = finger()
                val tilt = if (still) 0f else (touch.x / orbit.extent).coerceIn(-1f, 1f)
                val pitch = if (still) 0f else (-touch.y / orbit.extent).coerceIn(0f, 1f)
                val sweep = 360f
                for (i in labels.indices) {
                    val radius = orbit.radius(i) * (.80f + .20f * progress)
                    val color = orbitColors[i.coerceAtMost(orbitColors.lastIndex)]
                    val start = anchor - Offset(radius, radius)
                    val bounds = Size(radius * 2f, radius * 2f)
                    val appear = ((progress * 1.45f - .45f * i / labels.lastIndex)).coerceIn(0f, 1f)
                    drawArc(
                        color,
                        -96f,
                        sweep,
                        false,
                        start,
                        bounds,
                        alpha = appear * .12f,
                        style = Stroke(orbit.step * .83f)
                    )
                    drawArc(
                        color,
                        -96f,
                        sweep,
                        false,
                        start,
                        bounds,
                        alpha = appear * .72f,
                        style = Stroke(.75.dp.toPx())
                    )
                    val phase = clock * (.27f + i * .043f) + i * 2.37f + .4f * tilt
                    val angle = -.79f + .69f * sin(phase)
                    val bead = anchor + Offset(cos(angle), sin(angle)) * radius
                    val shine = .65f + .35f * sin(clock * 2.8f + i)
                    val depth = .5f + .5f * cos(phase)
                    val width = (2.6f + 3f * shine + 1.8f * depth).dp.toPx()
                    val strength = (.46f + .54f * depth) * appear
                    if (i==choice) {
                        halo(bead, width*3.4f,color,.5f*strength)
                        fourStar(bead,width*1.37f,Color.White,strength)
                    }
                    for (k in 1..12) {
                        val back = -.79f + .69f * sin(phase - k * .022f)
                        val at = anchor + Offset(cos(back), sin(back)) * radius
                        drawCircle(color, width * .24f, at, alpha = strength * (1f - k / 13f))
                    }
                    twinkle(bead, color, width, strength)
                }
                val grip = lock.value.coerceIn(0f, 1f)
                val r = focus.value * (.80f + .20f * progress)
                val corner = anchor - Offset(r, r)
                val box = Size(2f * r, 2f * r)
                drawArc(
                    ink,
                    -96f,
                    sweep,
                    false,
                    corner,
                    box,
                    alpha = .41f * progress,
                    style = Stroke(orbit.step * .76f, cap = StrokeCap.Round)
                )
                drawArc(
                    Color.White,
                    -96f,
                    sweep,
                    false,
                    corner,
                    box,
                    alpha = .92f * progress,
                    style = Stroke(1.6.dp.toPx())
                )
                // Draw over the selected band as well. Keep the side and lower arcs fully marked.
                val expansion = .80f + .20f * progress
                withTransform({
                    translate(anchor.x, anchor.y)
                    scale(expansion, expansion, pivot = Offset.Zero)
                }) {
                    marks.forEachIndexed { i, ring ->
                        val appear = (progress * 1.45f - .45f * i / labels.lastIndex).coerceIn(0f, 1f)
                        val color = orbitColors[i.coerceAtMost(orbitColors.lastIndex)]
                        val depth = .5f + .5f * cos(clock * (.27f + i * .043f) + i * 2.37f + .4f * tilt)
                        drawPath(ring.path, ring.ink, alpha = (.40f + .28f * depth) * appear, style = ticks)
                        ring.stars.forEach { at ->
                            fourStar(at, (1.7f + depth * 1.7f).dp.toPx(), color, appear * .70f)
                        }
                        ring.dust.forEachIndexed { dot, at ->
                            val opacity = .42f + .32f * sin(clock * 1.72f + i * 2f + dot * 12f)
                            drawCircle(color, (if (dot % 5 == 0) .94f else .52f).dp.toPx(), at, opacity * appear)
                        }
                    }
                }
                if (grip > .001f) {
                    val direction = touch
                    val axis = direction / direction.getDistance().coerceAtLeast(1f)
                    val point = anchor + axis * r
                    // A short parallax trail links the moving finger to the settling band.
                    val depth = direction.getDistance().coerceIn(orbit.core, orbit.extent)
                    val flare = anchor + axis * (r + (depth - r) * grip)
                    drawLine(ink, anchor, point, 1.dp.toPx(), alpha = .73f * progress * grip)
                    drawLine(Color.White, point, flare, 2.dp.toPx(), alpha = .82f * grip)
                    halo(flare, 19.dp.toPx(), ink, .74f * grip)
                    drawCircle(ink, orbit.step * .42f, point, alpha = grip, style = Stroke(1.5.dp.toPx()))
                    fourStar(flare, 9.dp.toPx(), Color.White, grip)
                }
                val globe = (9.5f + 13f * progress + 2f * pitch).dp.toPx()
                rotate(-15f * tilt, anchor) {
                    aireCore(
                        anchor,
                        globe,
                        p,
                        spin = .5f + clock * .23f + tilt,
                        ringTilt = -.32f + .33f * pitch,
                        starAlpha = .94f,
                        detail = if (env.lowGpu) .7f else 1f,
                    )
                    val a = .17f + .18f * pitch
                    val h = globe * a
                    drawArc(
                        ink,
                        0f,
                        180f,
                        false,
                        anchor - Offset(globe * 1.5f, h),
                        Size(3f * globe, 2f * h),
                        alpha = progress,
                        style = Stroke(1.3.dp.toPx())
                    )
                    twinkle(
                        anchor + Offset(-.4f + tilt * .46f, -.45f) * globe,
                        Color.White,
                        globe * .35f,
                        progress
                    )
                }
            }
            for (i in labels.indices) {
                val rise = column.rise(orbit.radius(i))
                OrbitLabel(
                    labels[i],
                    orbitColors[i.coerceAtMost(orbitColors.lastIndex)],
                    i == choice,
                    backdrop,
                    Modifier.absoluteOffset {
                        val expansion = .80f + .20f * reveal.value.coerceIn(0f, 1f)
                        IntOffset(
                            (column.centerX - column.width * .5f).roundToInt(),
                            (anchor.y - rise * expansion - labelHeight * .5f).roundToInt(),
                        )
                    }.size(with(density) { column.width.toDp() }, with(density) { labelHeight.toDp() })
                        .graphicsLayer {
                            alpha = (reveal.value * 1.45f - .45f * i / labels.lastIndex).coerceIn(0f, 1f)
                        }.testTag("chat.reasoning.level.$i"),
                )
            }
        }
    }
}

private fun DrawScope.twinkle(at: Offset, color: Color, r: Float, alpha: Float) {
    val x = Offset(r, 0f)
    val y = Offset(0f, r)
    drawCircle(color, r, at, alpha = .15f * alpha)
    drawLine(color, at - x, at + x, .8.dp.toPx(), alpha = alpha)
    drawLine(Color.White, at - y, at + y, .8.dp.toPx(), alpha = alpha)
    drawCircle(Color.White, r * .24f, at, alpha = alpha)
}

/** Observe the whole capsule before clipping. Text selection, send and attachment gestures own consumption. */
@Composable
internal fun Modifier.composerLight(enabled: Boolean): Modifier {
    if (!enabled) return this
    val p = Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere || !Infoset.env.active
    var pressed by remember { mutableStateOf(false) }
    var point by remember { mutableStateOf(Offset.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val pull = animateFloatAsState(
        if (pressed &&
            !still) {
            (point.y - origin.y).coerceIn(
                -22f * LocalDensity.current.density,
                22f * LocalDensity.current.density
            )
        } else {
            0f
        },
        if (still) snap() else if (pressed) InfosetMotion.press() else InfosetMotion.release(),
        label = "Composer pull",
    )
    val lift = animateFloatAsState(
        if (pressed) 1f else 0f,
        if (still) snap() else if (pressed) InfosetMotion.press() else InfosetMotion.release(),
        label = "Composer light"
    )
    val time = rememberAmbientSeconds(paused = !pressed || still)
    return pointerInput(Unit) {
        try {
            awaitEachGesture {
                val down = awaitFirstDown(false, PointerEventPass.Initial)
                pressed = true
                origin = down.position
                point = origin
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val current = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!current.pressed) break
                    point = current.position
                }
                pressed = false
            }
        } finally {
            pressed = false
        }
    }.drawWithCache {
        val inset = minOf(1.dp.toPx(), size.minDimension * .1f)
        val sparkScale = (size.minDimension / 52.dp.toPx()).coerceIn(.55f, .85f)
        val path = Path().apply {
            addRoundRect(RoundRect(Rect(inset, inset, size.width - inset, size.height - inset),
                CornerRadius(minOf(24.dp.toPx(), size.minDimension * .5f) - inset)))
        }
        val rim = PathMeasure().apply { setPath(path, true) }
        onDrawWithContent {
            val amount = lift.value.coerceIn(0f, 1f)
            if (amount <= .001f) {
                drawContent()
            } else {
                val glow = Offset(point.x.coerceIn(0f, size.width), point.y.coerceIn(0f, size.height))
                val force = if (still) 0f else amount
                // Transform the clipped body and its optical border together. All pointer hit boxes stay still.
                withTransform({
                    // The transformed top/bottom stay within the original bounds, even on a
                    // clipped parent. Put the pull into the light and the pivot, not overscroll.
                    val pivotY = (glow.y + pull.value).coerceIn(0f, size.height)
                    scale(1f - force * .006f, 1f - force * .014f, Offset(glow.x, pivotY))
                }) {
                    this@onDrawWithContent.drawContent()
                    val progress = time.value * .23f
                    val source = Offset(glow.x.coerceIn(inset, size.width - inset), glow.y.coerceIn(inset, size.height - inset))
                    halo(source, 42.dp.toPx(), p.glow, .24f * amount)
                    if (rim.length > 0f) {
                        for (side in 0..1) {
                            val phase = (progress + side * .5f) % 1f
                            val at = rim.getPosition(phase * rim.length)
                            val proximity = 1f - ((source - at).getDistance() / 90.dp.toPx()).coerceIn(0f, 1f)
                            val ink = if (side % 2 == 0) p.glow else p.gold
                            halo(at, 7.dp.toPx(), ink, .6f * amount)
                            for (i in 1..9) {
                                val tail = rim.getPosition(((phase + 1f - i * .003f) % 1f) * rim.length)
                                drawCircle(ink, (1.6f - i * .13f).dp.toPx(), tail, alpha = amount * (10 - i) / 12f)
                            }
                            drawCircle(Color.White, 2.dp.toPx(), at, alpha = amount)
                            fourStar(at, (if (side == 0) 9.dp else 6.dp).toPx() * sparkScale *
                                (1f + .15f * proximity), Color.White, amount, ink)
                        }
                    }
                }
            }
        }
    }
}
