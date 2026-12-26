package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.pages.software.visual.mix
import me.rerere.rikkahub.ui.pages.software.visual.window
import kotlin.math.min
import kotlin.math.roundToInt

/** P14 M3. First follow the optical push, then peel away towards the fixed registration mark. */
internal fun specimenPoint(projected: Offset, mark: Offset, progress: Float, lift: Float): Offset {
    val t = window(progress, .12f, .86f)
    if (t == 0f) return projected
    if (t == 1f) return mark
    val span = mark - projected
    val bow = min(lift, span.getDistance() * .14f) * 4f * t * (1f - t)
    return projected + span * t + Offset(bow, 0f)
}

/**
 * A private camera samples the same playhead as the ink. The sky camera stays at the exact
 * pre-tap pose. No pixels, accessible nodes or mutable renderer buffers are transferred.
 */
internal class SpecimenFlight private constructor(
    val scene: Scene,
    val index: Int,
    pose: CameraPose,
    val verticalShiftY: Float,
) {
    val atomId = scene.starAtomIds[index]
    val camera = UniverseCamera().also { it.applyPose(pose) }
    val progress = Animatable(0f)
    var returning by mutableStateOf(false)
    var mark: LayoutCoordinates? = null
    var overlay: LayoutCoordinates? = null
    private val point = ProjectionScratch()
    private val lens = CameraFlight(
        pose,
        pose.copy(
            zoom = maxOf(pose.zoom, 2.16f),
            targetX = scene.starWorldX[index],
            targetY = scene.starWorldY[index],
            targetZ = scene.starWorldZ[index],
        ),
    )

    val origin = project()

    fun aim(p: Float) {
        if (scene.mode == UniverseSceneMode.FOCUSED) {
            camera.applyPose(lens.sample((window(p, 0f, .74f) * lens.durationMs).toLong()).pose)
        }
    }

    fun project(): Offset {
        UniverseProjection.projectPoint(
            scene.starWorldX[index] - camera.targetX,
            scene.starWorldY[index] - camera.targetY,
            scene.starWorldZ[index] - camera.targetZ,
            scene.viewport.widthPx, scene.viewport.heightPx,
            camera.yaw, camera.pitch, camera.zoom, point, scene.starDepthBias[index],
        )
        return Offset(point.x, point.y + verticalShiftY)
    }

    fun landing(): Offset? {
        val frame = overlay?.takeIf { it.isAttached } ?: return null
        val target = mark?.takeIf { it.isAttached } ?: return null
        return frame.localPositionOf(target, Offset(target.size.width / 2f, target.size.height / 2f))
    }

    companion object {
        fun from(scene: Scene, atomId: String, pose: CameraPose, verticalShiftY: Float = 0f): SpecimenFlight? {
            if (scene.viewport.widthPx <= 0f || scene.viewport.heightPx <= 0f) return null
            val index = scene.starAtomIds.indexOf(atomId)
            if (index < 0) return null
            val flight = SpecimenFlight(scene, index, pose, verticalShiftY)
            val origin = flight.origin
            return flight.takeIf {
                origin.x in 0f..scene.viewport.widthPx && origin.y in 0f..scene.viewport.heightPx
            }
        }
    }
}

internal fun Modifier.specimenReveal(flight: SpecimenFlight?, text: Boolean = false): Modifier {
    if (flight == null) return this
    if (text) {
        return graphicsLayer {
            alpha = window(flight.progress.value, .52f, 1f)
            translationY = (1f - alpha) * 8.dp.toPx()
        }
    }
    // Keep the destination mark laid out at its final coordinates. Only the aperture moves,
    // so a reversal midway closes onto the exact star and never chases a moving header.
    return graphicsLayer {
        alpha = window(flight.progress.value, .12f, .66f)
    }.drawWithCache {
        val aperture = Path()
        val origin = flight.origin
        val extent = kotlin.math.hypot(
            maxOf(origin.x, size.width - origin.x),
            maxOf(origin.y, size.height - origin.y),
        )
        onDrawWithContent {
            val opened = window(flight.progress.value, .10f, .84f)
            if (opened >= 1f) {
                drawContent()
            } else if (opened > 0f) {
                aperture.reset()
                aperture.addOval(Rect(origin, extent * opened))
                clipPath(aperture) { this@onDrawWithContent.drawContent() }
            }
        }
    }
}

/** Sits outside the scroller so a return from the last paragraph has the same destination. */
@Composable
internal fun SpecimenMark(flight: SpecimenFlight?, pinned: Boolean) {
    val p = Infoset.palette
    Canvas(
        Modifier.size(32.dp).onGloballyPositioned { flight?.mark = it }.clearAndSetSemantics {},
    ) {
        val hair = .75.dp.toPx()
        val r = 10.dp.toPx()
        drawCircle(p.line, r, style = Stroke(hair))
        if (pinned) drawCircle(p.gold, 6.25.dp.toPx(), style = Stroke(1.25.dp.toPx()))
        repeat(4) { quadrant ->
            rotate(quadrant * 90f) {
                drawLine(p.accent, center + Offset(r - 2.dp.toPx(), 0f), center + Offset(r + 4.dp.toPx(), 0f), hair)
            }
        }
        if (flight == null || flight.progress.value >= 1f) drawCircle(p.accent, 3.dp.toPx())
    }
}

@Composable
internal fun SpecimenOverlay(flight: SpecimenFlight, onReturn: () -> Unit) {
    val back = flight.returning
    LaunchedEffect(flight, back) {
        val target = if (back) 0f else 1f
        val travelMs = if (back) InfosetMotion.SHORT else 400
        val duration = (kotlin.math.abs(target - flight.progress.value) * travelMs).roundToInt()
        flight.progress.animateTo(target, tween(duration, easing = LinearEasing)) {
            flight.aim(value)
        }
        if (back) onReturn()
    }
    SpecimenTrace(flight)
}

/** The print and the sky share one position. Only the parent drives time. */
@Composable
internal fun SpecimenTrace(flight: SpecimenFlight) {
    val ink = Infoset.palette.accent
    val back = flight.returning
    // The controls are laid out before the aperture uncovers them. Keep invisible actions
    // out of hit testing, including a quick second tap where the user just saw a star.
    val opening by remember(flight) { derivedStateOf { flight.progress.value < .84f } }
    val shield = if (back || opening) {
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { it.consume() }
            }
        }
    } else {
        Modifier
    }
    Canvas(Modifier.fillMaxSize().then(shield).onGloballyPositioned { flight.overlay = it }.clearAndSetSemantics {}) {
        val p = flight.progress.value
        if (p >= 1f) return@Canvas
        val star = flight.project()
        val landing = flight.landing() ?: star
        val here = specimenPoint(star, landing, p, 28.dp.toPx())
        val light = 1f - window(p, .22f, .86f)
        val facet = window(p, .10f, .38f) * (1f - window(p, .46f, .82f))
        val tint = lerp(NightPalette.ink, ink, 1f - light)
        val radius = mix(2.4f, 3f, 1f - light).dp.toPx()
        if (light > 0f) {
            drawCircle(NightPalette.accent, radius * 4.8f, here, .13f * light)
            drawCircle(NightPalette.ink, radius * 2.2f, here, .26f * light)
        }
        // A single glint folds into the crosshairs. No trail or idle shimmer.
        if (facet > 0f) {
            rotate(90f * window(p, .1f, .82f), here) {
                val x = Offset(16.dp.toPx() * facet, 0f)
                val y = Offset(0f, 8.dp.toPx() * facet)
                drawLine(tint, here - x, here + x, .75.dp.toPx(), alpha = facet)
                drawLine(tint, here - y, here + y, .75.dp.toPx(), alpha = facet)
            }
        }
        drawCircle(tint, radius, here)
    }
}
