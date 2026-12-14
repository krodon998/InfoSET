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
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import me.rerere.rikkahub.ui.components.ai.GlassSurface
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
import me.rerere.rikkahub.ui.pages.software.visual.focusRing
import me.rerere.rikkahub.ui.pages.software.visual.glassSelection
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import kotlin.math.abs
import kotlin.math.roundToInt

/** The five targets never move. Only the lens and its optical emphasis travel. */
@Composable
internal fun AxisRail(selected: SetAxis, select: (SetAxis) -> Unit, wide: Boolean, backdrop: HazeState? = null) {
    val p = if (selected == SetAxis.CORE && LocalHabitatNight.current?.value == true) NightPalette else Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val count = SetAxis.entries.size
    val scope = rememberCoroutineScope()
    val pulse = remember { Animatable(0f) }
    val travel = rememberLensTravel(selected.ordinal, still)
    val drag = travel.finger
    val position = travel.position
    val held = travel.pressure
    fun activate(tab: SetAxis) {
        if (setAxisMotion(selected, tab, still) == SetAxisMotion.RESELECT) {
            scope.launch {
                pulse.animateTo(1f, tween(70))
                pulse.animateTo(0f, spring(.63f, 520f))
            }
        }
        select(tab)
    }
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
        val compact = maxWidth / count < 55.dp * Infoset.env.fontScale
        if (!wide) {
            GlassTabTrack(
                count = count,
                travel = travel,
                palette = p,
                backdrop = if (still) null else backdrop,
                modifier = Modifier.fillMaxWidth().height(step),
                tag = "software.axis.lens",
                onRelease = { activate(SetAxis.entries[it]) },
                pulse = { pulse.value },
            ) {
                SetAxis.entries.forEach {
                    AxisItem(it, selected, ::activate, position, still, Modifier.weight(1f).height(step), compact)
                }
            }
            return@BoxWithConstraints
        }
        val rail = Modifier.fillMaxWidth()
            .glassSelection(
                drag,
                count,
                vertical = true,
                crossAxis = travel.crossAxis,
                scrubbing = travel.scrubbing
            ) { activate(SetAxis.entries[it]) }
            .selectableGroup().hairlineGlass(shape, p, tint = if (p.night) .56f else .62f, elevation = 0.dp)
        val sheen = Modifier.drawBehind {
            if (size.minDimension <= 0f) return@drawBehind
            val at = position.value.coerceIn(0f, count - 1f)
            val h = size.height / count
            val surge = travel.stretch()
            val pad = 3.dp.toPx() - (held.value + pulse.value) * 1.75.dp.toPx()
            val insetY = pad - surge * 4.dp.toPx()
            val lens = Size(size.width - 2f * pad, h - 2f * insetY)
            if (lens.minDimension <= 0f) return@drawBehind
            val origin = Offset(pad + travel.lean.value * 5.dp.toPx(), h * at + insetY)
            val w = size.width
            val corner = CornerRadius(lens.minDimension / 2f)
            val edge = origin + Offset(lens.width, lens.height)
            drawRoundRect(
                Brush.linearGradient(listOf(
                    p.accent.copy(alpha = if (p.night) .24f else .105f),
                    p.glow.copy(alpha = if (p.night) .08f else .16f),
                    p.accent.copy(alpha = .155f)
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
            // The lower caustic moves in the opposite direction to the upper reflection.
            val bend = (at - at.roundToInt()) * lens.width * .30f
            val caustic = Offset(origin.x + lens.width * .5f - bend, edge.y)
            drawRoundRect(
                Brush.radialGradient(
                    listOf(p.glow.copy(alpha = .26f + .12f * surge), Color.Transparent),
                    caustic,
                    lens.width * .55f,
                ),
                origin,
                lens,
                corner,
            )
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
    val highlighted by remember(position, tab) {
        derivedStateOf { position.value.roundToInt() == tab.ordinal }
    }
    val glyph = when (tab) {
        SetAxis.HOME -> Glyph.Core
        SetAxis.CHAT -> Glyph.River
        SetAxis.MEMORY -> Glyph.Spiral
        SetAxis.CORE -> Glyph.Door
        SetAxis.ARMILLARY -> Glyph.Star
    }
    val label = if (compact && tab == SetAxis.MEMORY) "记忆" else tab.label
    val color = if (highlighted) p.accent else p.ink2
    val large = Infoset.env.fontScale > 1.5f
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(
        modifier.testTag("software.axis." + tab.name.lowercase()).focusRing(focused, RoundedCornerShape(50))
            .selectable(
                current,
                source,
                indication = null,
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
            }, size = 21.dp, filled = highlighted)
        }
        IText(
            label,
            Infoset.type.label.copy(
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                letterSpacing = 0.sp,
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
            ),
            color = color,
            maxLines = 1,
        )
    }
}
