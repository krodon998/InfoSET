package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** A circular orbit viewed obliquely. Tilt controls depth, bearing turns its axis on the page. */
enum class HomeOrbit(val radius: Float, val periodSeconds: Float, val tilt: Float, val bearing: Float) {
    Chat(.45f, 66f, 68f, -26f),
    Memory(.59f, 88f, 43f, 28f),
    Moment(.74f, 112f, 55f, -49f),
    Mail(.89f, 144f, 35f, -14f),
    Habitat(1f, 180f, 49f, 13f),
}

internal data class HomePlanet(val position: Offset, val depth: Float)

/** Orthographic projection shared by the track, planet and hit target. A flat first frame
 * matches the converter, then each plane takes its own inclination during arrival. */
internal class OrbitPlane(g: HeroGeometry, val orbit: HomeOrbit, initialRadius: Float, val reveal: Float) {
    private val origin = g.center
    private val radius = mix(initialRadius, g.farR * orbit.radius, reveal)
    private val tilt = orbit.tilt * (TAU / 360f) * reveal
    private val minor = radius * cos(tilt)
    private val bearing = orbit.bearing * reveal
    private val axis = bearing * (TAU / 360f)
    private val axisX = cos(axis)
    private val axisY = sin(axis)

    fun planet(degrees: Float, seconds: Float): HomePlanet {
        val phase = TAU * (degrees / 360f + seconds % orbit.periodSeconds / orbit.periodSeconds)
        val x = radius * cos(phase)
        val y = minor * sin(phase)
        return HomePlanet(origin + Offset(x * axisX - y * axisY, x * axisY + y * axisX),
            orbit.radius * sin(tilt) * sin(phase))
    }

    fun drawTrack(scope: DrawScope, palette: InfosetPalette, front: Boolean) = with(scope) {
        val gold = orbit == HomeOrbit.Habitat
        val color = if (gold) palette.gold else palette.accent
        val opacity = if (front) (if (gold) .74f else .43f) else (if (gold) .37f else .20f)
        rotate(bearing, origin) {
            drawArc(color.copy(alpha = mix(.36f, opacity, reveal)), if (front) 0f else 180f, 180f,
                false, origin - Offset(radius, minor), Size(radius * 2, minor * 2),
                style = Stroke((if (front && gold) 1.25.dp else .8.dp).toPx()))
        }
    }
}

internal fun DrawScope.drawHomePlanet(planet: HomePlanet, orbit: HomeOrbit, palette: InfosetPalette, reveal: Float) {
    val center = planet.position
    val color = when (orbit) {
        HomeOrbit.Chat -> palette.accent
        HomeOrbit.Memory -> if (palette.night) Color(0xFFABA1F0) else Color(0xFF7976BC)
        HomeOrbit.Moment -> if (palette.night) Color(0xFF78BBD1) else Color(0xFF418DA8)
        HomeOrbit.Mail -> lerp(palette.steel, palette.accent, if (palette.night) .48f else .24f)
        HomeOrbit.Habitat -> palette.gold
    }
    if (reveal < 1f) orbitNode(center, palette, if (orbit == HomeOrbit.Habitat) palette.gold else palette.accent)
    if (reveal <= 0f) return

    val size = if (orbit == HomeOrbit.Habitat) 7.5.dp else 6.dp
    val radius = size.toPx() * (1f + .37f * planet.depth)
    val light = lerp(color, Color.White, .76f)
    val shadow = lerp(color, Color(0xFF16254B), .52f)
    val stroke = Stroke(.95.dp.toPx())
    if (orbit == HomeOrbit.Chat) {
        // Let the chart paper show through the gap between the cobalt ring and its pearl.
        drawCircle(palette.paper, radius, center, alpha = .83f * reveal)
        drawCircle(color, radius, center, alpha = reveal, style = stroke)
    }
    val body = when (orbit) {
        HomeOrbit.Chat -> radius * .47f
        HomeOrbit.Memory -> radius * .78f
        HomeOrbit.Moment -> radius * .74f
        else -> radius
    }
    drawCircle(Brush.radialGradient(
        0f to light, .34f to color, 1f to shadow,
        center = center - Offset(body * .32f, body * .39f), radius = body * 1.48f,
    ), body, center, alpha = reveal)
    when (orbit) {
        HomeOrbit.Memory -> rotate(-25f, center) {
            val corner = center - Offset(radius * 1.50f, radius * .53f)
            val extent = Size(radius * 3f, radius * 1.06f)
            // Only the exposed ends of the far side are visible behind the globe.
            for (start in 180..320 step 140) {
                drawArc(color, start.toFloat(), 40f, false, corner, extent, alpha = .8f * reveal, style = stroke)
            }
            drawArc(lerp(color, light, .40f), 0f, 180f, false, corner, extent, alpha = reveal, style = stroke)
        }
        HomeOrbit.Moment -> drawCircle(color, radius * .31f, center + Offset(radius * .89f, -radius * .74f), alpha = reveal)
        HomeOrbit.Mail -> drawArc(light, 119f, 97f, false, center - Offset(body * .82f, body * .82f),
            Size(body * 1.64f, body * 1.64f), alpha = .9f * reveal, style = stroke)
        HomeOrbit.Habitat -> drawCircle(color, radius * 1.19f, center, alpha = .57f * reveal, style = Stroke(.7.dp.toPx()))
        HomeOrbit.Chat -> Unit
    }
}
