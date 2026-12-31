package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.interaction.collectIsPressedAsState
import dev.chrisbanes.haze.HazeState
import me.rerere.rikkahub.ui.components.ai.GlassSurface
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ui.pages.software.visual.*
import me.rerere.rikkahub.ui.theme.LocalDarkMode

/** Measure consumed drag distance. Row offsets wrap at every message boundary. */
internal class TimelineFlick {
    private var started: Long? = null
    private var distance = 0f

    fun drag(deltaDp: Float, timeMs: Long): Boolean {
        if (!deltaDp.isFinite() || deltaDp == 0f) return false
        val elapsed = timeMs - (started ?: timeMs)
        if (elapsed !in 0L..90L || started == null || deltaDp * distance < 0f) {
            started = timeMs
            distance = 0f
        }
        distance += deltaDp
        val span = timeMs - checkNotNull(started)
        // A short flick can finish before the next 48 ms sample. Coalesce high refresh panels.
        val fast = kotlin.math.abs(distance) > span.coerceAtLeast(24L) * 1.15f
        if (fast || span >= 48L) {
            started = timeMs
            distance = 0f
        }
        return fast
    }
}

// The appearance switch and a pure-black chat surface can change independently of the
// software palette. Resolve the entire floating control against the current chat.
internal fun jumpPalette(darkMode: Boolean, surface: Color): InfosetPalette =
    if (darkMode || surface.luminance() < .4f) NightPalette else DayPalette

@Composable
internal fun chatJumpPalette() = jumpPalette(LocalDarkMode.current, MaterialTheme.colorScheme.surface)

internal val InfosetPalette.jumpTint get() = if (night) .76f else .70f

internal val InfosetPalette.railTint get() = if (night) .29f else .23f
internal val InfosetPalette.arrowBacking get() = (jumpTint - railTint) / (1f - railTint)

@Composable
internal fun Modifier.jumpGlass(p: InfosetPalette, backdrop: HazeState, pressed: Boolean): Modifier {
    val shape = RoundedCornerShape(50)
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val pane = if (still) this else clip(shape).chatSurfaceGlass(
        backdrop, p.sheet, shape, GlassSurface.Lens, lensPressed = pressed,
    )
    return pane.hairlineGlass(shape, p, p.railTint, if (still) 4.dp else 0.dp).drawWithContent {
        drawContent()
        val glow = Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(
            if (pressed) .92f else if (p.night) .48f else .78f), Color.Transparent))
        for (y in listOf(2.dp.toPx(), size.height - 2.dp.toPx())) {
            drawLine(glow, Offset(size.width * .12f, y), Offset(size.width * .88f, y),
                1.2.dp.toPx(), StrokeCap.Round)
        }
    }
}

// Keep a custom Material surface if the arrows stay readable even over a contrasting bubble.
internal fun InfosetPalette.jumpButton(elevated: Color): Color {
    val button = elevated.copy(alpha = jumpTint)
    val worst = button.compositeOver(if (night) Color.White else Color.Black).luminance() + .05f
    val foreground = ink.luminance() + .05f
    val ratio = if (night) foreground / worst else worst / foreground
    return if (ratio >= 4.5f) button else sheet.copy(alpha = jumpTint)
}

internal fun InfosetPalette.jumpArrow(available: Boolean): Color =
    when {
        !available -> ink.copy(alpha = .73f)
        night -> Color(0xFFD3DFFF)
        else -> Color(0xFF142652)
    }

@Composable
internal fun BoxScope.TimelineCompass(show: Boolean, onLeft: Boolean, state: LazyListState, backdrop: HazeState, onLatest: () -> Unit, readingPosition: ReadingPosition, newest: Boolean) {
    val p = chatJumpPalette()
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val scope = rememberCoroutineScope()
    val specs = if (still) snap<Float>() else tween<Float>(165)
    AnimatedVisibility(
        visible = show,
        modifier = Modifier.align(if (onLeft) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 8.dp),
        enter = fadeIn(specs) + scaleIn(specs, initialScale = .91f),
        exit = fadeOut(specs) + scaleOut(specs, targetScale = .94f),
    ) {
        val up = remember { MutableInteractionSource() }
        val down = remember { MutableInteractionSource() }
        val upHeld = up.collectIsPressedAsState()
        val downHeld = down.collectIsPressedAsState()
        val surface = Modifier.jumpGlass(p, backdrop, upHeld.value || downHeld.value)
        Column(surface.padding(vertical = 3.dp)) {
            listOf("最上方", "最下方").forEachIndexed { i, label ->
                val press = if (i == 0) up else down
                val dir = if (i == 0) -1f else 1f
                val available = if (i == 0) state.canScrollBackward else state.canScrollForward || !newest
                Box(
                    Modifier.size(48.dp).semantics { contentDescription = label }
                        .clickable(press, null, enabled = available, role = Role.Button) {
                            if (i == 1) onLatest()
                            else {
                                readingPosition.beginReaderScroll()
                                scope.launch {
                                    if (still) state.scrollToItem(0) else state.animateScrollToItem(0)
                                }.invokeOnCompletion { readingPosition.endReaderScroll() }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(36.dp).indication(press, GlassPress(still, p.accent))) {
                        val ink = p.jumpArrow(available)
                        val d = 6.dp.toPx()
                        // Reserve contrast behind the glyphs only. Keep the surrounding glass clear.
                        val base = if (p.night) Color(0xFF0B1124) else Color(0xFFF2F5FC)
                        drawCircle(Brush.radialGradient(
                            0f to base.copy(p.arrowBacking), .72f to base.copy(p.arrowBacking),
                            1f to base.copy(0f), radius = size.minDimension / 2f,
                        ))
                        drawCircle(ink.copy(alpha = if (available) .075f else .035f))
                        val apex = center + Offset(0f, dir * d * .45f)
                        for (side in listOf(-1f, 1f)) {
                            drawLine(ink, apex, apex + Offset(side * d, -dir * d), 1.55.dp.toPx(), StrokeCap.Round)
                        }
                        fourStar(center + Offset(0f, dir * d * 1.5f), 3.dp.toPx(), if (available) p.gold else ink)
                    }
                }
            }
        }
    }
}
