package me.rerere.rikkahub.ui.pages.software.universe.events

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import me.rerere.rikkahub.ui.pages.software.universe.ProjectionBuffer
import me.rerere.rikkahub.ui.pages.software.universe.RenderBudget
import me.rerere.rikkahub.ui.pages.software.universe.Scene
import me.rerere.rikkahub.ui.pages.software.universe.UniverseRenderPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

@Immutable
data class PhenomenaStaticMarker(
    val eventId: String,
    val subjectKind: String,
    val subjectId: String,
    val anchor: Offset,
    val hitRadiusPx: Float,
    val label: String?,
)

object PhenomenaRenderer {
    fun DrawScope.render(
        event: UniverseEvent,
        progress: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        budget: RenderBudget,
        palette: UniverseRenderPalette,
        lowGpu: Boolean = false,
    ) {
        val kind = event.kindOrNull() ?: return
        val t = progress.coerceIn(0f, 1f)
        val simple = lowGpu || budget.simplifiedForJank
        when (kind) {
            UniverseEventKind.IGNITE -> drawIgnite(event, t, scene, projection, palette, simple)
            UniverseEventKind.STARBURST -> drawStarburst(event, t, scene, projection, palette, simple)
            UniverseEventKind.GALAXY_BORN -> drawGalaxyBorn(event, t, scene, projection, palette, simple)
            UniverseEventKind.CAPTURE -> drawCapture(event, t, scene, projection, palette, simple)
            UniverseEventKind.COMET -> drawComet(event, t, scene, projection, palette, simple)
            UniverseEventKind.FLARE -> drawFlare(event, t, scene, projection, palette, simple)
            UniverseEventKind.LENS -> drawLens(event, t, scene, projection, palette, simple)
            else -> Unit
        }
    }

    fun DrawScope.drawStaticMarker(
        event: UniverseEvent,
        scene: Scene,
        projection: ProjectionBuffer,
        budget: RenderBudget,
        palette: UniverseRenderPalette,
        lowGpu: Boolean = false,
    ): PhenomenaStaticMarker? {
        val marker = staticMarker(event, scene, projection) ?: return null
        val kind = event.kindOrNull() ?: return marker
        val simple = lowGpu || budget.simplifiedForJank
        val stroke = if (simple) 1.1f else 1.45f
        val radius = (marker.hitRadiusPx * 0.42f).coerceIn(5f, 12f)
        when (kind) {
            UniverseEventKind.IGNITE,
            UniverseEventKind.GALAXY_BORN -> {
                drawCircle(
                    color = palette.gold.copy(alpha = 0.88f),
                    radius = radius,
                    center = marker.anchor,
                    style = Stroke(stroke),
                )
                drawCircle(
                    color = palette.gold.copy(alpha = 0.72f),
                    radius = 1.6f,
                    center = marker.anchor,
                )
            }
            UniverseEventKind.STARBURST -> {
                drawCircle(
                    color = palette.accent.copy(alpha = 0.48f),
                    radius = radius * 1.35f,
                    center = marker.anchor,
                    style = Stroke(stroke),
                )
                drawCircle(
                    color = palette.accent.copy(alpha = 0.82f),
                    radius = radius * 0.56f,
                    center = marker.anchor,
                    style = Stroke(stroke),
                )
            }
            UniverseEventKind.CAPTURE -> {
                drawArc(
                    color = palette.steel.copy(alpha = 0.78f),
                    startAngle = 205f,
                    sweepAngle = 205f,
                    useCenter = false,
                    topLeft = marker.anchor - Offset(radius, radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(stroke),
                )
            }
            UniverseEventKind.COMET -> {
                drawArc(
                    color = palette.accent.copy(alpha = 0.82f),
                    startAngle = 205f,
                    sweepAngle = 235f,
                    useCenter = false,
                    topLeft = marker.anchor - Offset(radius * 1.2f, radius * 0.7f),
                    size = Size(radius * 2.4f, radius * 1.4f),
                    style = Stroke(stroke),
                )
                drawCircle(
                    color = palette.ink.copy(alpha = 0.9f),
                    radius = 1.8f,
                    center = marker.anchor + Offset(radius * 0.75f, -radius * 0.2f),
                )
            }
            UniverseEventKind.FLARE -> {
                drawCircle(
                    color = palette.gold.copy(alpha = 0.48f),
                    radius = radius * 1.35f,
                    center = marker.anchor,
                    style = Stroke(stroke),
                )
                drawArc(
                    color = palette.gold.copy(alpha = 0.9f),
                    startAngle = 300f,
                    sweepAngle = 80f,
                    useCenter = false,
                    topLeft = marker.anchor - Offset(radius * 1.55f, radius * 1.55f),
                    size = Size(radius * 3.1f, radius * 3.1f),
                    style = Stroke(stroke),
                )
            }
            UniverseEventKind.LENS -> {
                val related = event.relatedIds().firstOrNull()
                val other = related?.let { starAnchor(it, scene, projection) }
                if (other != null) {
                    if (simple) {
                        drawLine(
                            color = palette.steel.copy(alpha = 0.62f),
                            start = other,
                            end = marker.anchor,
                            strokeWidth = stroke,
                        )
                    } else {
                        val path = curvedPath(other, marker.anchor, bend = 0.18f)
                        drawPath(
                            path = path,
                            color = palette.steel.copy(alpha = 0.62f),
                            style = Stroke(stroke),
                        )
                    }
                }
                drawCircle(
                    color = palette.steel.copy(alpha = 0.8f),
                    radius = radius,
                    center = marker.anchor,
                    style = Stroke(stroke),
                )
            }
            else -> Unit
        }
        return marker
    }

    fun staticMarker(
        event: UniverseEvent,
        scene: Scene,
        projection: ProjectionBuffer,
    ): PhenomenaStaticMarker? {
        val kind = event.kindOrNull() ?: return null
        val anchor =
            when (kind) {
                UniverseEventKind.STARBURST -> centroid(event.relatedIds(), scene, projection)
                UniverseEventKind.CAPTURE ->
                    event.relatedIds().firstNotNullOfOrNull { starAnchor(it, scene, projection) }
                        ?: galaxyAnchor(event.subjectId, scene, projection)
                else ->
                    when (event.subjectKind.uppercase()) {
                        "ATOM" -> starAnchor(event.subjectId, scene, projection)
                        "GALAXY" -> galaxyAnchor(event.subjectId, scene, projection)
                        "SOURCE" -> centroid(event.relatedIds(), scene, projection)
                        else -> null
                    }
            } ?: return null

        return PhenomenaStaticMarker(
            eventId = event.id,
            subjectKind = event.subjectKind,
            subjectId = event.subjectId,
            anchor = anchor,
            hitRadiusPx =
                when (kind) {
                    UniverseEventKind.STARBURST,
                    UniverseEventKind.GALAXY_BORN -> 28f
                    else -> 22f
                },
            label =
                when (kind) {
                    UniverseEventKind.IGNITE -> "新"
                    UniverseEventKind.STARBURST -> "新增 " + event.relatedIds().size + " 条"
                    UniverseEventKind.GALAXY_BORN -> "新"
                    UniverseEventKind.CAPTURE -> "归入"
                    UniverseEventKind.COMET -> "彗星回归"
                    UniverseEventKind.FLARE -> "耀斑"
                    UniverseEventKind.LENS -> "联想"
                    else -> null
                },
        )
    }

    private fun DrawScope.drawIgnite(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
    ) {
        val index = scene.starAtomIds.indexOf(event.subjectId)
        if (index < 0 || projection.starVisible.getOrNull(index) != 1.toByte()) return
        val center = Offset(projection.starX[index], projection.starY[index])
        val normalRadius = max(2f, projection.starRadius[index])
        val radius = mix(normalRadius * 0.18f, normalRadius, easeOut(t))
        val alpha = mix(0.12f, 0.94f, t)
        if (!simple) {
            drawCircle(
                color = palette.accent.copy(alpha = 0.18f * t),
                radius = radius * 3.2f,
                center = center,
            )
        }
        drawCircle(
            color = palette.ink.copy(alpha = alpha),
            radius = radius,
            center = center,
        )
    }

    private fun DrawScope.drawStarburst(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
    ) {
        val ids = event.relatedIds()
        val visible =
            ids.mapNotNull { id ->
                val index = scene.starAtomIds.indexOf(id)
                if (index < 0 || projection.starVisible.getOrNull(index) != 1.toByte()) null
                else Offset(projection.starX[index], projection.starY[index])
            }
        if (visible.isEmpty()) return
        val center = visible.reduce { a, b -> a + b } / visible.size.toFloat()
        visible.take(8).forEachIndexed { i, point ->
            val phase = ((t * 1.35f) - i * 0.055f).coerceIn(0f, 1f)
            drawCircle(
                color = palette.ink.copy(alpha = 0.38f + phase * 0.58f),
                radius = 1.7f + phase * 2.2f,
                center = point,
            )
        }
        if (!simple) {
            val extent =
                visible.maxOfOrNull { point -> (point - center).getDistance() }
                    ?.coerceAtLeast(16f)
                    ?: 16f
            drawCircle(
                color = palette.accent.copy(alpha = (1f - t) * 0.32f),
                radius = extent + t * 30f,
                center = center,
                style = Stroke(1.25f),
            )
        }
    }

    private fun DrawScope.drawGalaxyBorn(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
    ) {
        val index = scene.galaxyIds.indexOf(event.subjectId)
        if (index < 0 || projection.galaxyVisible.getOrNull(index) != 1.toByte()) return
        val center = Offset(projection.galaxyX[index], projection.galaxyY[index])
        val extent = projection.galaxyHitRadius[index].coerceAtLeast(26f)
        if (simple) {
            drawCircle(
                color = palette.accent.copy(alpha = t * 0.42f),
                radius = extent * 0.34f,
                center = center,
            )
            return
        }
        val cloudRadius = mix(extent * 0.82f, extent * 0.30f, easeOut(t))
        drawCircle(
            color = palette.steel.copy(alpha = 0.12f + (1f - t) * 0.14f),
            radius = cloudRadius,
            center = center,
            style = Stroke(1.2f),
        )
        drawCircle(
            color = palette.accent.copy(alpha = 0.16f + t * 0.32f),
            radius = extent * (0.12f + t * 0.20f),
            center = center,
        )
        val armProgress = ((t - 0.35f) / 0.65f).coerceIn(0f, 1f)
        if (armProgress > 0f) {
            repeat(2) { arm ->
                val path = Path()
                val startAngle = arm * PI.toFloat()
                var first = true
                for (step in 0..20) {
                    val p = step / 20f * armProgress
                    val angle = startAngle + p * PI.toFloat() * 1.5f
                    val radius = extent * (0.08f + p * 0.52f)
                    val point = center + Offset(cos(angle) * radius, sin(angle) * radius * 0.58f)
                    if (first) {
                        path.moveTo(point.x, point.y)
                        first = false
                    } else {
                        path.lineTo(point.x, point.y)
                    }
                }
                drawPath(
                    path = path,
                    color = palette.accent.copy(alpha = 0.34f * armProgress),
                    style = Stroke(1.1f),
                )
            }
        }
    }

    private fun DrawScope.drawCapture(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
    ) {
        val target = galaxyAnchor(event.subjectId, scene, projection) ?: return
        val galaxyIndex = scene.galaxyIds.indexOf(event.subjectId)
        val halo =
            if (galaxyIndex >= 0) projection.galaxyHitRadius[galaxyIndex].coerceAtLeast(36f)
            else 48f
        event.relatedIds().take(6).forEachIndexed { order, atomId ->
            val destination = starAnchor(atomId, scene, projection) ?: return@forEachIndexed
            val delayed = ((t * 1.18f) - order * 0.04f).coerceIn(0f, 1f)
            val angle = stableAngle(atomId)
            val start = target + Offset(cos(angle) * halo, sin(angle) * halo * 0.72f)
            val point =
                if (simple) {
                    mix(start, destination, delayed)
                } else {
                    quadraticPoint(
                        start = start,
                        control = target + Offset(-sin(angle) * halo * 0.56f, cos(angle) * halo * 0.42f),
                        end = destination,
                        t = easeInOut(delayed),
                    )
                }
            drawCircle(
                color = palette.ink.copy(alpha = 0.55f + delayed * 0.4f),
                radius = 2.2f,
                center = point,
            )
            if (!simple) {
                drawLine(
                    color = palette.steel.copy(alpha = 0.16f * (1f - delayed)),
                    start = start,
                    end = point,
                    strokeWidth = 0.8f,
                )
            }
        }
    }

    private fun DrawScope.drawComet(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
    ) {
        val index = scene.starAtomIds.indexOf(event.subjectId)
        if (index < 0 || projection.starVisible.getOrNull(index) != 1.toByte()) return
        val destination = Offset(projection.starX[index], projection.starY[index])
        val galaxyIndex = scene.starGalaxyIndex.getOrNull(index) ?: -1
        val center =
            if (galaxyIndex in scene.galaxyIds.indices) {
                Offset(projection.galaxyX[galaxyIndex], projection.galaxyY[galaxyIndex])
            } else {
                Offset(size.width * 0.5f, size.height * 0.5f)
            }
        val outward = destination - center
        val length = max(52f, outward.getDistance() * 0.7f)
        val direction = normalizedOr(outward, Offset(1f, 0f))
        val normal = Offset(-direction.y, direction.x)
        val start = destination + direction * length + normal * length * 0.32f
        val control = destination - direction * length * 0.14f + normal * length * 0.46f
        val current =
            if (simple) mix(start, destination, t)
            else quadraticPoint(start, control, destination, easeInOut(t))
        val previousT = (t - 0.10f).coerceAtLeast(0f)
        val previous =
            if (simple) mix(start, destination, previousT)
            else quadraticPoint(start, control, destination, easeInOut(previousT))
        drawCircle(
            color = palette.ink.copy(alpha = 0.96f),
            radius = 2.6f,
            center = current,
        )
        if (!simple) {
            drawLine(
                color = palette.accent.copy(alpha = 0.42f * (1f - t * 0.3f)),
                start = previous,
                end = current,
                strokeWidth = 1.4f,
            )
            drawLine(
                color = palette.steel.copy(alpha = 0.18f),
                start = start,
                end = previous,
                strokeWidth = 0.7f,
            )
        }
        if (t > 0.84f) {
            drawCircle(
                color = palette.accent.copy(alpha = (t - 0.84f) / 0.16f * 0.24f),
                radius = max(8f, projection.starRadius[index] * 3.8f),
                center = destination,
            )
        }
    }

    private fun DrawScope.drawFlare(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
    ) {
        val index = scene.starAtomIds.indexOf(event.subjectId)
        if (index < 0 || projection.starVisible.getOrNull(index) != 1.toByte()) return
        val center = Offset(projection.starX[index], projection.starY[index])
        val base = max(3f, projection.starRadius[index])
        val pulse = sin(t * PI.toFloat()).coerceAtLeast(0f)
        drawCircle(
            color = palette.gold.copy(alpha = 0.16f + pulse * 0.30f),
            radius = base * (2.1f + pulse * 1.4f),
            center = center,
        )
        if (!simple) {
            val radius = base * (2.6f + pulse * 2.1f)
            drawArc(
                color = palette.gold.copy(alpha = 0.68f * pulse),
                startAngle = 300f,
                sweepAngle = 82f,
                useCenter = false,
                topLeft = center - Offset(radius, radius),
                size = Size(radius * 2f, radius * 2f),
                style = Stroke(1.2f),
            )
        }
    }

    private fun DrawScope.drawLens(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
    ) {
        val atomA = starAnchor(event.subjectId, scene, projection) ?: return
        val atomBId = event.relatedIds().firstOrNull() ?: return
        val atomB = starAnchor(atomBId, scene, projection) ?: return
        val alpha = sin(t * PI.toFloat()).coerceAtLeast(0f)
        if (simple) {
            drawLine(
                color = palette.steel.copy(alpha = 0.30f + alpha * 0.32f),
                start = atomB,
                end = atomA,
                strokeWidth = 1.0f,
            )
        } else {
            drawPath(
                path = curvedPath(atomB, atomA, bend = 0.24f),
                color = palette.steel.copy(alpha = 0.28f + alpha * 0.40f),
                style = Stroke(1.25f),
            )
            val vector = normalizedOr(atomA - atomB, Offset(1f, 0f))
            val normal = Offset(-vector.y, vector.x)
            drawCircle(
                color = palette.accent.copy(alpha = 0.22f * alpha),
                radius = 4.2f,
                center = atomA + normal * 5.5f,
                style = Stroke(1f),
            )
        }
        drawCircle(
            color = palette.accent.copy(alpha = 0.14f + alpha * 0.20f),
            radius = 8f + alpha * 4f,
            center = atomA,
            style = Stroke(1.1f),
        )
    }

    private fun centroid(
        atomIds: List<String>,
        scene: Scene,
        projection: ProjectionBuffer,
    ): Offset? {
        val points = atomIds.mapNotNull { starAnchor(it, scene, projection) }
        if (points.isEmpty()) return null
        var x = 0f
        var y = 0f
        points.forEach {
            x += it.x
            y += it.y
        }
        return Offset(x / points.size, y / points.size)
    }

    private fun starAnchor(
        atomId: String,
        scene: Scene,
        projection: ProjectionBuffer,
    ): Offset? {
        val index = scene.starAtomIds.indexOf(atomId)
        if (index < 0 || projection.starVisible.getOrNull(index) != 1.toByte()) return null
        return Offset(projection.starX[index], projection.starY[index])
    }

    private fun galaxyAnchor(
        galaxyId: String,
        scene: Scene,
        projection: ProjectionBuffer,
    ): Offset? {
        val index = scene.galaxyIds.indexOf(galaxyId)
        if (index < 0 || projection.galaxyVisible.getOrNull(index) != 1.toByte()) return null
        return Offset(projection.galaxyX[index], projection.galaxyY[index])
    }

    private fun UniverseEvent.kindOrNull(): UniverseEventKind? =
        runCatching { UniverseEventKind.valueOf(kind) }.getOrNull()

    private fun UniverseEvent.relatedIds(): List<String> {
        val raw = relatedIdsJson.trim()
        if (raw.length < 2 || raw.first() != '[' || raw.last() != ']') return emptyList()
        return raw
            .removePrefix("[")
            .removeSuffix("]")
            .split(',')
            .map { it.trim().removeSurrounding("\"") }
            .filter(String::isNotBlank)
    }

    private fun curvedPath(
        start: Offset,
        end: Offset,
        bend: Float,
    ): Path {
        val delta = end - start
        val normal = normalizedOr(Offset(-delta.y, delta.x), Offset(0f, 1f))
        val control = (start + end) / 2f + normal * delta.getDistance() * bend
        return Path().apply {
            moveTo(start.x, start.y)
            quadraticBezierTo(control.x, control.y, end.x, end.y)
        }
    }

    private fun quadraticPoint(
        start: Offset,
        control: Offset,
        end: Offset,
        t: Float,
    ): Offset {
        val u = 1f - t
        return start * (u * u) + control * (2f * u * t) + end * (t * t)
    }

    private fun stableAngle(value: String): Float {
        val fraction = ((value.hashCode().toLong() and 0x7fffffffL) % 10_000L) / 10_000f
        return fraction * 2f * PI.toFloat()
    }

    private fun normalizedOr(
        value: Offset,
        fallback: Offset,
    ): Offset {
        val d = value.getDistance()
        return if (d < 0.001f) fallback else value / d
    }

    private fun mix(
        a: Float,
        b: Float,
        t: Float,
    ): Float = a + (b - a) * t

    private fun mix(
        a: Offset,
        b: Offset,
        t: Float,
    ): Offset = a + (b - a) * t

    private fun easeOut(t: Float): Float = 1f - (1f - t) * (1f - t)

    private fun easeInOut(t: Float): Float =
        if (t < 0.5f) 2f * t * t else 1f - ((-2f * t + 2f) * (-2f * t + 2f)) / 2f
}
