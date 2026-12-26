package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.VertexMode
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import java.util.Arrays
import kotlin.math.cos
import kotlin.math.sin

private data class SurfaceVertex(val point: SkyPoint, val normal: SkyPoint, val mark: Float)
private class Surface(val slices: Int, val stacks: Int, includeSlice: (Int) -> Boolean = { true }, sample: (Int, Int) -> SurfaceVertex) {
    val vertices = Array((slices + 1) * (stacks + 1)) { sample(it % (slices + 1), it / (slices + 1)) }
    val indices = IntArray((0 until slices).count(includeSlice) * stacks * 6)
    init {
        var i = 0
        for (v in 0 until stacks) for (u in 0 until slices) {
            if (!includeSlice(u)) continue
            val a = v * (slices + 1) + u
            val b = a + slices + 1
            indices[i++] = a
            indices[i++] = a + 1
            indices[i++] = b
            indices[i++] = a + 1
            indices[i++] = b + 1
            indices[i++] = b
        }
    }
}

private fun sphere(slices: Int, stacks: Int) = Surface(slices, stacks) { u, v ->
    val lon = TAU * u / slices
    val lat = TAU * (v.toFloat() / stacks - .5f) / 2
    val n = SkyPoint(cos(lon) * cos(lat), sin(lat), -sin(lon) * cos(lat))
    // A pale mineral seam wraps around the globe. Its longitude follows axial spin.
    val band = (.5f + .5f * cos(lon + 3f * lat)).let { it * it * it * it }
    val crescent = (1f - 3.8f * kotlin.math.abs(sin(lon - .65f * cos(lat)))).coerceAtLeast(0f)
    SurfaceVertex(n, n, .18f * band + .29f * crescent)
}

private fun torus(slices: Int, tube: Float, sides: Int = 6) = Surface(slices, sides) { u, v ->
    val angle = TAU * u / slices
    val section = TAU * v / sides
    val normal = SkyPoint(cos(angle) * cos(section), sin(angle) * cos(section), sin(section))
    val point = SkyPoint(cos(angle) + tube * normal.x, sin(angle) + tube * normal.y, tube * normal.z)
    // Four short polished sections make the rail's own turn readable.
    val mark = if (u % (slices / 4) in 1..2) .34f else 0f
    SurfaceVertex(point, normal, mark)
}

// Segment topology is fixed when the mesh is built. All rails use the same camera and occlusion as the globes.
private fun orbitRail(orbit: HomeOrbit, economical: Boolean, strand: Int = 0): Surface {
    val slices = if (economical) 120 else 240
    val step = slices / 120
    val sides = 4
    return Surface(slices, sides, includeSlice = { u ->
        val tick = u / step
        when (orbit) {
            HomeOrbit.Chat -> tick % 20 < 16
            HomeOrbit.Memory -> tick % 6 < 4
            HomeOrbit.Mail -> tick % 15 in 0..7 || tick % 15 in 10..11
            else -> true
        }
    }) { u, v ->
        val a = TAU * u / slices
        val section = TAU * v / sides
        val tube = (if (orbit == HomeOrbit.Habitat) .008f else .005f) / orbit.radius
        val braid = if (orbit == HomeOrbit.Moment) .016f * cos(a * 7f + strand * TAU / 2f) else 0f
        val lift = if (orbit == HomeOrbit.Moment) .016f * sin(a * 7f + strand * TAU / 2f) else 0f
        val tick = if (orbit == HomeOrbit.Habitat && u % (5 * step) == 0) {
            if (u % (15 * step) == 0) .029f else .014f
        } else 0f
        val normal = SkyPoint(cos(a) * cos(section), sin(a) * cos(section), sin(section))
        val wave = if (orbit == HomeOrbit.Memory) .012f * sin(8f * a) else 0f
        val r = 1f + braid + wave + tick + tube * cos(section)
        SurfaceVertex(SkyPoint(r * cos(a), r * sin(a), lift + tube * normal.z), normal, tick * 8f)
    }
}

// Each tick is a separate inward-facing strip. Odd slices are gaps, so no faces join adjacent marks.
private fun habitatTicks(): Surface {
    val count = 40
    return Surface(count * 2, 1, includeSlice = { it % 2 == 0 }) { u, v ->
        val index = u / 2
        val angle = TAU * index / count + if (u % 2 == 0) -.004f else .004f
        val length = if (index % 5 == 0) .044f else .029f
        val radius = .945f - v * length
        SurfaceVertex(SkyPoint(radius * cos(angle), radius * sin(angle), 0f), SkyPoint(0f, 0f, 1f), 0f)
    }
}

private val origin = SkyPoint(0f, 0f, 0f)
private enum class Piece { Rail, HabitatTicks, Globe, Ring, Companion }
private class Part(val orbit: HomeOrbit, val piece: Piece, val mesh: Surface, val ramp: IntArray)

/** Static topology and reusable vertex/index buffers. Geometry is lit in camera space, projected
 * once, and depth-sorted for the two draws around the existing Aire core. */
internal class HomeOrbitMesh(p: InfosetPalette, economical: Boolean) {
    private val globe = sphere(if (economical) 12 else 20, if (economical) 8 else 12)
    private val band = torus(if (economical) 28 else 48, .075f)
    private val parts = buildList {
        HomeOrbit.entries.forEach { orbit ->
            val color = when (orbit) {
                HomeOrbit.Chat -> p.accent
                HomeOrbit.Memory -> if (p.night) Color(0xFFABA1F0) else Color(0xFF7976BC)
                HomeOrbit.Moment -> if (p.night) Color(0xFF78BBD1) else Color(0xFF418DA8)
                HomeOrbit.Mail -> lerp(p.steel, p.accent, if (p.night) .48f else .24f)
                HomeOrbit.Habitat -> p.gold
            }
            fun ramp(base: Color, rail: Boolean): IntArray {
                val dark = if (rail) lerp(p.base, base, .36f) else lerp(base, Color(0xFF071131), .78f)
                val mid = if (rail) lerp(base, p.base, .21f) else base
                val shine = lerp(base, Color.White, if (rail) .76f else .94f)
                return IntArray(256) { i ->
                    if (i < 150) lerp(dark, mid, i / 150f).toArgb() else lerp(mid, shine,(i - 150) / 105f).toArgb()
                }
            }
            val pigment = ramp(color, false)
            val railRamp = ramp(color, true)
            add(Part(orbit, Piece.Rail, orbitRail(orbit, economical), railRamp))
            if (orbit == HomeOrbit.Habitat) add(Part(orbit, Piece.HabitatTicks, habitatTicks(), railRamp))
            if (orbit == HomeOrbit.Moment) add(Part(orbit, Piece.Rail, orbitRail(orbit, economical, 1), railRamp))
            add(Part(orbit, Piece.Globe, globe, pigment))
            if (orbit == HomeOrbit.Moment) add(Part(orbit, Piece.Companion, globe, pigment))
            else if (orbit != HomeOrbit.Mail) add(Part(orbit, Piece.Ring, band, pigment))
        }
    }
    private val n = parts.sumOf { it.mesh.vertices.size }
    private val faceCount = parts.sumOf { it.mesh.indices.size / 3 }
    private fun buffer() = Vertices(VertexMode.Triangles, List(n){Offset.Zero}, List(n){Offset.Zero},
        List(n){Color.White}, List(faceCount * 3){0})
    // Compose Vertices exposes primitive arrays. Assemble each mesh once and replace only
    // frame data; unused index slots form zero-area triangles.
    private val back = buffer()
    private val front = buffer()
    private val depths = FloatArray(n)
    private val faces = ShortArray(faceCount * 3)
    private val order = LongArray(faceCount)
    private val paint = Paint().apply { color = Color.White; isAntiAlias = true }
    private var vertex = 0
    private var face = 0

    fun update(planes: List<OrbitPlane>, nodes: List<HomeNode>, dp: Float) {
        vertex = 0
        face = 0
        for (part in parts) {
            val plane = planes[part.orbit.ordinal]
            val node = nodes.firstOrNull { it.orbit == part.orbit } ?: continue
            val spin = phase(plane.seconds, 9f + part.orbit.ordinal * 2.7f)
            val globeRadius = part.orbit.bodyRadiusDp * dp / plane.g.farR
            val tilt = plane.camera * SkyRotation.roll(part.orbit.bearing * TAU / 360f + .25f * sin(spin))
            val center = plane.center(node.angleDeg)
            when (part.piece) {
                Piece.Rail -> write(part, plane, origin, plane.basis * SkyRotation.roll(phase(plane.seconds, 35f + part.orbit.ordinal * 9f)), plane.radius)
                Piece.HabitatTicks -> {
                    val hover = 1f + .006f * sin(phase(plane.seconds, 3.6f))
                    write(part, plane, origin, plane.basis, plane.radius * hover)
                }
                Piece.Globe -> {
                    val scale = when (part.orbit) {
                        HomeOrbit.Chat -> .55f
                        HomeOrbit.Moment -> .8f
                        else -> 1f
                    }
                    write(part, plane, center, tilt * SkyRotation.yaw(spin), globeRadius * scale)
                }
                Piece.Ring -> {
                    val inclination = when (part.orbit) {
                        HomeOrbit.Chat -> .35f
                        HomeOrbit.Memory -> 1.12f
                        else -> .85f
                    }
                    val ring = tilt * SkyRotation.pitch(inclination + .28f * sin(spin))
                    write(part, plane, center, ring * SkyRotation.roll(spin), globeRadius * if (part.orbit == HomeOrbit.Memory) 1.72f else 1.23f)
                }
                Piece.Companion -> {
                    val local = (tilt * SkyRotation.pitch(.98f)).apply(SkyPoint(cos(spin) * globeRadius * 1.55f, sin(spin) * globeRadius * 1.55f, 0f))
                    write(part, plane, SkyPoint(center.x + local.x, center.y + local.y, center.z + local.z), tilt, globeRadius * .38f)
                }
            }
        }
        Arrays.sort(order, 0, face)
        var near = 0
        var far = 0
        for (i in 0 until face) {
            val key = order[i]
            val start = key.toInt() * 3
            val target = if (key < 0L) back.indices else front.indices
            val offset = if (key < 0L) far else near
            if (key < 0L) far += 3 else near += 3
            target[offset] = faces[start]
            target[offset + 1] = faces[start + 1]
            target[offset + 2] = faces[start + 2]
        }
        Arrays.fill(back.indices, far, back.indices.size, 0.toShort())
        Arrays.fill(front.indices, near, front.indices.size, 0.toShort())
        back.positions.copyInto(front.positions)
        back.colors.copyInto(front.colors)
    }

    private fun write(part: Part, plane: OrbitPlane, at: SkyPoint, rotation: SkyRotation, scale: Float) {
        val start = vertex
        val pos = back.positions
        val bx = rotation.x
        val by = rotation.y
        val bz = rotation.z
        val railOpacity = when (part.piece) {
            Piece.Rail, Piece.HabitatTicks -> when (part.orbit) {
                HomeOrbit.Chat -> .76f
                HomeOrbit.Memory -> .66f
                HomeOrbit.Moment -> .50f
                HomeOrbit.Mail -> .43f + .05f * sin(phase(plane.seconds, 8f))
                HomeOrbit.Habitat -> .72f
            }
            else -> 1f
        }
        val filament = part.piece == Piece.Rail || part.piece == Piece.HabitatTicks
        val tickLight = if (part.piece == Piece.Rail && part.orbit == HomeOrbit.Habitat) {
            1f + .7f * sin(phase(plane.seconds, 5f))
        } else 1f
        for (v in part.mesh.vertices) {
            val a = v.point
            val x = at.x + scale * (bx.x * a.x + by.x * a.y + bz.x * a.z)
            val y = at.y + scale * (bx.y * a.x + by.y * a.y + bz.y * a.z)
            val z = at.z + scale * (bx.z * a.x + by.z * a.y + bz.z * a.z)
            val screen = plane.g.farR * perspective(z, plane.reveal)
            pos[vertex * 2] = plane.g.center.x + x * screen
            pos[vertex * 2 + 1] = plane.g.center.y + y * screen
            depths[vertex] = z
            val n = v.normal
            val nx = bx.x * n.x + by.x * n.y + bz.x * n.z
            val ny = bx.y * n.x + by.y * n.y + bz.y * n.z
            val nz = bx.z * n.x + by.z * n.y + bz.z * n.z
            val sun = -.44f * nx - .62f * ny + .65f * nz
            // Blinn highlight and grazing rim on the actual normals. Keep the
            // terminator soft enough to read small planets on the dark theme.
            val halfDot = (-.242f * nx - .341f * ny + .908f * nz).coerceIn(0f, 1f)
            val h2 = halfDot * halfDot
            val h4 = h2 * h2
            val h8 = h4 * h4
            val rim = 1f - kotlin.math.abs(nz).coerceAtMost(1f)
            val light = if (filament) {
                .46f + .18f * z + .23f * sun + .34f * h8
            } else {
                .13f + .64f * (.22f + .78f * sun).coerceAtLeast(0f) + .53f * h8 * h8 + .26f * rim * rim
            }
            val transmission = if (filament) (.78f + z * .38f).coerceIn(.36f, 1f) else 1f
            val railAlpha = (railOpacity * transmission * 255).toInt() shl 24
            back.colors[vertex] = (part.ramp[((light + v.mark * tickLight).coerceIn(0f, 1f) * 255).toInt()] and 0x00ffffff) or railAlpha
            vertex++
        }
        val triangles = part.mesh.indices
        for (i in triangles.indices step 3) {
            val a = start + triangles[i]
            val b = start + triangles[i + 1]
            val c = start + triangles[i + 2]
            val cross = (pos[b * 2] - pos[a * 2]) * (pos[c * 2 + 1] - pos[a * 2 + 1]) - (pos[b * 2 + 1] - pos[a * 2 + 1]) * (pos[c * 2] - pos[a * 2])
            if (cross <= 0f) continue
            faces[face * 3] = a.toShort()
            faces[face * 3 + 1] = b.toShort()
            faces[face * 3 + 2] = c.toShort()
            val depth = ((depths[a] + depths[b] + depths[c]) * 100000f).toLong()
            order[face] = (depth shl 32) or face.toLong()
            face++
        }
    }

    fun draw(scope: DrawScope, near: Boolean, alpha: Float) {
        if (alpha <= 0f) return
        paint.alpha = alpha
        scope.drawIntoCanvas { it.drawVertices(if (near) front else back, BlendMode.Modulate, paint) }
    }
}
