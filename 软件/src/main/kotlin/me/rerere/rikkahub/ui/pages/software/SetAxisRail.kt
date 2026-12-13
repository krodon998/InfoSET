package me.rerere.rikkahub.ui.pages.software

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.LocalHabitatNight
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.pages.software.visual.axisLensIndex
import me.rerere.rikkahub.ui.pages.software.visual.dockPreview
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import kotlin.math.abs
import kotlin.math.roundToInt

/** The five targets never move. Only the lens and its optical emphasis travel. */
@Composable
internal fun AxisRail(selected: SetAxis, select: (SetAxis) -> Unit, wide: Boolean, backdrop: HazeState? = null) {
    val p = if (selected == SetAxis.CORE && LocalHabitatNight.current?.value == true) NightPalette else Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val count = SetAxis.entries.size
    val scope = rememberCoroutineScope()
    val pulse = remember { Animatable(0f) }
    val drag = remember(wide, selected, rtl) { mutableFloatStateOf(Float.NaN) }
    val dragging = drag.floatValue.isFinite()
    val position = animateFloatAsState(
        if (dragging) drag.floatValue else selected.ordinal.toFloat(),
        if (still || dragging) snap() else spring(.78f, 520f),
        label = "SET navigation lens",
    )
    val held = animateFloatAsState(if (dragging && !still) 1f else 0f, spring(.82f, 700f), label = "SET lens touch")
    fun activate(tab: SetAxis) {
        if (setAxisMotion(selected, tab, still) == SetAxisMotion.RESELECT) {
            scope.launch {
                pulse.animateTo(1f, tween(70))
                pulse.animateTo(0f, spring(.63f, 520f))
            }
        }
        select(tab)
    }
    val commit by rememberUpdatedState<(SetAxis) -> Unit> { activate(it) }
    val frame = if (wide) {
        Modifier.testTag("software.axis.rail").width(128.dp).fillMaxHeight()
            .background(p.base).statusBarsPadding().navigationBarsPadding().padding(horizontal = 8.dp)
    } else {
        Modifier.navigationBarsPadding().height(FloatingDockHeight)
            .widthIn(max = 570.dp).fillMaxWidth().padding(horizontal = 15.dp, vertical = 9.dp)
    }
    BoxWithConstraints(frame, contentAlignment = Alignment.Center) {
        val step = if (wide) minOf(76.dp, maxHeight / count) else 60.dp
        val shape = RoundedCornerShape(if (wide) 28.dp else 30.dp)
        val mirrored = rtl && !wide
        val gesture = if (wide) {
            Modifier
        } else {
            Modifier.pointerInput(rtl, selected) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val first = axisLensIndex(down.position.x, size.width.toFloat(), count, rtl).roundToInt()
                    var moved = false
                    var cancelled = false
                    drag.floatValue = first.toFloat()
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val point = change.position
                            val delta = point - down.position
                            val preview =
                                dockPreview(point.x, point.y, size.width.toFloat(), size.height.toFloat(), count, rtl)
                            if (event.changes.size > 1 || change.isConsumed || !preview.isFinite()) {
                                cancelled = true
                            }
                            if (!moved && delta.getDistance() > viewConfiguration.touchSlop) {
                                moved = true
                                if (abs(delta.y) > abs(delta.x)) cancelled = true
                            }
                            // Let the accessible selectable handle normal taps. A scrub owns its
                            // release, including when the user leaves the rail and comes back.
                            if (moved || cancelled) change.consume()
                            drag.floatValue = when {
                                cancelled -> Float.NaN
                                moved -> preview
                                else -> first.toFloat()
                            }
                            if (!change.pressed) {
                                if (moved && !cancelled) commit(SetAxis.entries[preview.roundToInt()])
                                break
                            }
                        }
                    } finally {
                        drag.floatValue = Float.NaN
                    }
                }
            }
        }
        val rail = Modifier.fillMaxWidth().then(gesture).selectableGroup()
            .hairlineGlass(
                shape,
                p,
                tint = if (p.night) .68f else .74f,
                elevation = if (still) 0.dp else 10.dp,
            )
        val sheen = Modifier.drawBehind {
            if (size.minDimension <= 0f) return@drawBehind
            val at = position.value.coerceIn(0f, count - 1f)
            val slot = if (mirrored) count - 1f - at else at
            val w = if (wide) size.width else size.width / count
            val h = if (wide) size.height / count else size.height
            val surge = if (still) 0f else abs(at - at.roundToInt()) * 2f
            val pad = 4.dp.toPx() - (held.value + pulse.value) * 2.5.dp.toPx()
            val insetX = pad - if (wide) 0f else surge * 5.dp.toPx()
            val insetY = pad - if (!wide) 0f else surge * 5.dp.toPx()
            val lens = Size(w - 2f * insetX, h - 2f * insetY)
            if (lens.minDimension <= 0f) return@drawBehind
            val origin = if (wide) Offset(insetX, h * slot + insetY) else Offset(w * slot + insetX, insetY)
            val corner = CornerRadius(lens.minDimension / 2f)
            val edge = origin + Offset(lens.width, lens.height)
            drawRoundRect(
                Brush.linearGradient(listOf(
                    p.accent.copy(alpha = if (p.night) .33f else .16f),
                    p.glow.copy(alpha = if (p.night) .14f else .39f),
                    p.accent.copy(alpha = .22f)
                ), origin, edge),
                origin,
                lens,
                corner,
            )
            drawRoundRect(
                Brush.linearGradient(listOf(
                    Color.White.copy(alpha = if (p.night) .65f else 1f),
                    p.accent.copy(alpha = .12f),
                    p.accent.copy(alpha = .36f)
                ), origin, edge),
                origin,
                lens,
                corner,
                style = Stroke(.9.dp.toPx()),
            )
            // Oblique, moving caustic inside the real refractive layer. Keep the
            // silhouette legible even when the platform only draws the tinted fallback.
            if (held.value > .01f) {
                val gleam = origin + Offset(lens.width * (.32f + .28f * surge), lens.height * .18f)
                drawRoundRect(
                    Brush.radialGradient(
                        listOf(Color.White.copy(.38f * held.value), Color.Transparent),
                        gleam,
                        lens.width * .62f,
                    ),
                    origin,
                    lens,
                    corner,
                )
            }
            val x = origin.x + lens.width * .5f
            val y = origin.y + 2.dp.toPx()
            drawLine(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = .75f), Color.Transparent),
                    x - w * .21f,
                    x + w * .21f
                ),
                Offset(x - w * .21f, y),
                Offset(x + w * .21f, y),
                .8.dp.toPx()
            )
        }
        val compact = maxWidth / count < 55.dp * Infoset.env.fontScale
        if (wide) {
            Column(rail.then(sheen)) {
                SetAxis.entries.forEach {
                    AxisItem(
                        it,
                        selected,
                        ::activate,
                        position,
                        still,
                        Modifier.fillMaxWidth().height(step),
                        compact = false
                    )
                }
            }
        } else {
            val slotWidth = maxWidth / count
            Box(rail.height(step)) {
                if (backdrop != null && !still) {
                    // This is a sibling of the five targets. It samples only the page behind
                    // the Dock, never the labels, and moves in layout space to update sampling.
                    CompositionLocalProvider(LocalDarkMode provides p.night) {
                        Box(
                            Modifier.offset {
                                val at = position.value.coerceIn(0f, count - 1f)
                                IntOffset((slotWidth.toPx() * at).roundToInt(), 0)
                            }.width(slotWidth).height(step).padding(3.dp).graphicsLayer {
                                val travel = abs(position.value - position.value.roundToInt()) * 2f
                                scaleX = 1f + .065f * held.value + .13f * travel
                                scaleY = 1f + .065f * held.value - .04f * travel
                            }.clip(shape).chatSurfaceGlass(backdrop, p.sheet, shape)
                        )
                    }
                }
                Row(Modifier.fillMaxSize().then(sheen)) {
                    SetAxis.entries.forEach {
                        AxisItem(it, selected, ::activate, position, still, Modifier.weight(1f).height(step), compact)
                    }
                }
            }
        }
    }
}

@Composable
private fun AxisItem(
    tab: SetAxis,
    selected: SetAxis,
    select: (SetAxis) -> Unit,
    position: State<Float>,
    still: Boolean,
    modifier: Modifier,
    compact: Boolean,
) {
    val p = if (selected == SetAxis.CORE && LocalHabitatNight.current?.value == true) NightPalette else Infoset.palette
    val current = selected == tab
    val glyph = when (tab) {
        SetAxis.HOME -> Glyph.Core
        SetAxis.CHAT -> Glyph.River
        SetAxis.MEMORY -> Glyph.Spiral
        SetAxis.CORE -> Glyph.Door
        SetAxis.ARMILLARY -> Glyph.Star
    }
    val label = if (compact && tab == SetAxis.MEMORY) "记忆" else tab.label
    val color = if (current) p.accent else p.ink2
    val large = Infoset.env.fontScale > 1.5f
    Column(
        modifier.testTag("software.axis." + tab.name.lowercase())
            .selectable(
                current,
                remember { MutableInteractionSource() },
                GlassPress(still, p.accent, lift = false),
                role = Role.Tab,
                onClick = { select(tab) }
            )
            .then(if (label == tab.label) Modifier else Modifier.semantics { contentDescription = tab.label }),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        if (!large) {
            GlyphIcon(glyph, color, Modifier.graphicsLayer {
                val emphasis = if (still) 0f else (1f - abs(position.value - tab.ordinal)).coerceAtLeast(0f)
                scaleX = 1f + emphasis * .12f
                scaleY = scaleX
                translationY = -emphasis * .75.dp.toPx()
            }, size = 21.dp, filled = current)
        }
        IText(
            label,
            Infoset.type.label.copy(
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                letterSpacing = 0.sp,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
            ),
            color = color,
            maxLines = 1,
        )
    }
}
