package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.ui.geometry.Offset
import kotlin.math.cos
import kotlin.math.sin

enum class HomeOrbit(val radius: Float, val periodSeconds: Float, val tilt: Float, val bearing: Float) {
    Chat(.45f, 66f, 68f, -26f),
    Memory(.59f, 88f, 43f, 28f),
    Moment(.74f, 112f, 55f, -49f),
    Mail(.89f, 144f, 35f, -14f),
    Habitat(1f, 180f, 49f, 13f);

    val bodyRadiusDp get() = if (this == Habitat) 8.2f else 6.6f
    val silhouetteRadiusDp get() = bodyRadiusDp * when (this) {
        Memory -> 1.85f
        Moment -> 1.93f
        Chat, Habitat -> 1.33f
        Mail -> 1f
    }
}

internal data class HomePlanet(val position: Offset, val depth: Float, val scale: Float)
internal data class SkyPoint(val x: Float, val y: Float, val z: Float)

/** Rotation represented by its three basis columns. Multiplication composes local → camera frames. */
internal class SkyRotation(val x: SkyPoint, val y: SkyPoint, val z: SkyPoint) {
    fun apply(v: SkyPoint) = SkyPoint(
        x.x * v.x + y.x * v.y + z.x * v.z, x.y * v.x + y.y * v.y + z.y * v.z, x.z * v.x + y.z * v.y + z.z * v.z)
    operator fun times(b: SkyRotation) = SkyRotation(apply(b.x), apply(b.y), apply(b.z))
    companion object {
        fun roll(a: Float) = SkyRotation(SkyPoint(cos(a), sin(a), 0f), SkyPoint(-sin(a), cos(a), 0f), SkyPoint(0f, 0f, 1f))
        fun pitch(a: Float) = SkyRotation(SkyPoint(1f, 0f, 0f), SkyPoint(0f, cos(a), sin(a)), SkyPoint(0f, -sin(a), cos(a)))
        fun yaw(a: Float) = SkyRotation(SkyPoint(cos(a), 0f, -sin(a)), SkyPoint(0f, 1f, 0f), SkyPoint(sin(a), 0f, cos(a)))
    }
}

internal fun phase(seconds: Float, period: Float) = TAU * ((seconds % period) / period)
internal fun perspective(z: Float, reveal: Float) = 4.8f / (4.8f - z * reveal)

/** Orbit and planet are sampled from the same animated plane and perspective camera. */
internal class OrbitPlane(val g: HeroGeometry, val orbit: HomeOrbit, initialRadius: Float, val reveal: Float, val seconds: Float) {
    val radius = mix(initialRadius / g.farR, orbit.radius, reveal)
    private val index = orbit.ordinal
    private val precession = phase(seconds, 75f + index * 16f)
    val camera = SkyRotation.yaw(.21f * sin(phase(seconds, 42f)) * reveal) *
        SkyRotation.pitch(.11f * sin(phase(seconds, 61f)) * reveal)
    val basis = camera * SkyRotation.roll((orbit.bearing * TAU / 360f + .14f * sin(precession)) * reveal) *
        SkyRotation.pitch((orbit.tilt * TAU / 360f + .10f * sin(precession)) * reveal)
    fun center(degrees: Float): SkyPoint {
        val angle = degrees * TAU / 360f + phase(seconds, orbit.periodSeconds)
        return basis.apply(SkyPoint(radius * cos(angle), radius * sin(angle), 0f))
    }
    fun planet(degrees: Float): HomePlanet {
        val c = center(degrees)
        val scale = perspective(c.z, reveal)
        return HomePlanet(g.center + Offset(c.x, c.y) * (g.farR * scale), c.z, scale)
    }
}
