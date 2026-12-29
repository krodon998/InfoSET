package me.rerere.rikkahub.ui.pages.software.universe.events

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import me.rerere.rikkahub.ui.pages.software.universe.ProjectionBuffer
import me.rerere.rikkahub.ui.pages.software.universe.RenderBudget
import me.rerere.rikkahub.ui.pages.software.universe.Scene
import me.rerere.rikkahub.ui.pages.software.universe.UniverseRenderPalette
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    // One contract for both scheduler and painter. Static marks can survive a
    // missing secondary anchor, but they are not permission to animate.
    fun animationReady(event: UniverseEvent, scene: Scene, projection: ProjectionBuffer): Boolean {
        val related = event.relatedIds()
        fun star(id: String) = starAnchor(id, scene, projection) != null
        fun galaxy(id: String) = galaxyAnchor(id, scene, projection) != null
        return when (event.kindOrNull()) {
            UniverseEventKind.IGNITE, UniverseEventKind.COMET, UniverseEventKind.FLARE,
            UniverseEventKind.ANNIVERSARY -> star(event.subjectId)
            UniverseEventKind.STARBURST -> related.any(::star)
            UniverseEventKind.GALAXY_BORN -> galaxy(event.subjectId)
            UniverseEventKind.CAPTURE -> captureDestinations(event, scene, projection).isNotEmpty()
            UniverseEventKind.LENS -> star(event.subjectId) &&
                related.firstOrNull()?.let { it != event.subjectId && star(it) } == true
            UniverseEventKind.GALAXY_MERGE, UniverseEventKind.GALAXY_UNMERGE,
            UniverseEventKind.GALAXY_SPLIT, UniverseEventKind.GALAXY_UNSPLIT ->
                galaxy(event.subjectId) || related.any(::galaxy)
            UniverseEventKind.ATOM_SPLIT, UniverseEventKind.ATOM_MERGE ->
                star(event.subjectId) || related.any(::star)
            null -> false
        }
    }

    fun referencedStarIndices(events: List<UniverseEvent>, scene: Scene): IntArray {
        if (events.isEmpty()) return intArrayOf()
        val ids = buildSet {
            events.forEach { event ->
                if (event.subjectKind.equals("ATOM", ignoreCase = true)) add(event.subjectId)
                when (event.kindOrNull()) {
                    UniverseEventKind.STARBURST, UniverseEventKind.CAPTURE, UniverseEventKind.LENS,
                    UniverseEventKind.ATOM_SPLIT, UniverseEventKind.ATOM_MERGE -> addAll(event.relatedIds())
                    else -> Unit
                }
            }
        }
        return scene.starAtomIds.indices.filter { scene.starAtomIds[it] in ids }.toIntArray()
    }

    fun DrawScope.render(
        event: UniverseEvent,
        progress: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        budget: RenderBudget,
        palette: UniverseRenderPalette,
        lowGpu: Boolean = false,
    ): Boolean {
        val kind = event.kindOrNull() ?: return false
        if (!animationReady(event, scene, projection)) return false
        val t = progress.coerceIn(0f, 1f)
        val simple = lowGpu || budget.particleTrailDetail <= 0 || budget.simplifiedForJank
        when (kind) {
            UniverseEventKind.IGNITE -> drawIgnite(event, t, scene, projection, palette, simple)
            UniverseEventKind.STARBURST -> drawStarburst(event, t, scene, projection, palette, simple)
            UniverseEventKind.GALAXY_BORN -> drawGalaxyBorn(event, t, scene, projection, palette, simple)
            UniverseEventKind.CAPTURE -> drawCapture(event, t, scene, projection, palette, simple)
            UniverseEventKind.COMET -> drawComet(event, t, scene, projection, palette, simple)
            UniverseEventKind.FLARE -> drawFlare(event, t, scene, projection, palette, simple)
            UniverseEventKind.LENS -> drawLens(event, t, scene, projection, palette, simple)
            UniverseEventKind.GALAXY_MERGE -> drawGalaxyMerge(
                event,
                t,
                scene,
                projection,
                palette,
                simple,
                reverse = false
            )
            UniverseEventKind.GALAXY_UNMERGE -> drawGalaxyMerge(
                event,
                t,
                scene,
                projection,
                palette,
                simple,
                reverse = true
            )
            UniverseEventKind.GALAXY_SPLIT -> drawGalaxySplit(
                event,
                t,
                scene,
                projection,
                palette,
                simple,
                reverse = false
            )
            UniverseEventKind.GALAXY_UNSPLIT -> drawGalaxySplit(
                event,
                t,
                scene,
                projection,
                palette,
                simple,
                reverse = true
            )
            UniverseEventKind.ATOM_SPLIT -> drawAtomSplit(event, t, scene, projection, palette, simple)
            UniverseEventKind.ATOM_MERGE -> drawAtomMerge(event, t, scene, projection, palette, simple)
            UniverseEventKind.ANNIVERSARY -> drawAnniversary(event, t, scene, projection, palette, simple)
        }
        return true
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
        val simple = lowGpu || budget.particleTrailDetail <= 0 || budget.simplifiedForJank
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
                    color = palette.accent.copy(alpha = 0.48f),
                    radius = radius * 1.35f,
                    center = marker.anchor,
                    style = Stroke(stroke),
                )
                drawArc(
                    color = palette.accent.copy(alpha = 0.9f),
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
            UniverseEventKind.GALAXY_MERGE,
            UniverseEventKind.GALAXY_UNMERGE,
            UniverseEventKind.GALAXY_SPLIT,
            UniverseEventKind.GALAXY_UNSPLIT -> {
                drawCircle(
                    color = palette.accent.copy(alpha = 0.72f),
                    radius = radius * 1.22f,
                    center = marker.anchor,
                    style = Stroke(stroke),
                )
                event.relatedIds()
                    .mapNotNull { galaxyAnchor(it, scene, projection) }
                    .take(3)
                    .forEach { other ->
                        drawLine(
                            color = palette.lineFaint.copy(alpha = 0.58f),
                            start = other,
                            end = marker.anchor,
                            strokeWidth = stroke,
                        )
                    }
            }
            UniverseEventKind.ATOM_SPLIT,
            UniverseEventKind.ATOM_MERGE -> {
                drawCircle(
                    color = palette.ink.copy(alpha = 0.86f),
                    radius = radius,
                    center = marker.anchor,
                    style = Stroke(stroke),
                )
                event.relatedIds()
                    .mapNotNull { starAnchor(it, scene, projection) }
                    .take(4)
                    .forEach { other ->
                        drawLine(
                            color = palette.lineFaint.copy(alpha = 0.62f),
                            start = other,
                            end = marker.anchor,
                            strokeWidth = stroke,
                        )
                    }
            }
            UniverseEventKind.ANNIVERSARY -> {
                drawCircle(
                    color = palette.gold.copy(alpha = 0.84f),
                    radius = radius * 1.28f,
                    center = marker.anchor,
                    style = Stroke(stroke),
                )
                drawCircle(
                    color = palette.gold.copy(alpha = 0.45f),
                    radius = radius * 0.66f,
                    center = marker.anchor,
                    style = Stroke(stroke),
                )
            }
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
                    captureDestinations(event, scene, projection).firstOrNull()?.destination
                        ?: galaxyAnchor(event.subjectId, scene, projection)
                UniverseEventKind.GALAXY_MERGE,
                UniverseEventKind.GALAXY_UNMERGE ->
                    galaxyAnchor(event.subjectId, scene, projection)
                        ?: galaxyCentroid(event.relatedIds(), scene, projection)
                UniverseEventKind.GALAXY_SPLIT,
                UniverseEventKind.GALAXY_UNSPLIT ->
                    galaxyAnchor(event.subjectId, scene, projection)
                        ?: galaxyCentroid(event.relatedIds(), scene, projection)
                UniverseEventKind.ATOM_SPLIT,
                UniverseEventKind.ATOM_MERGE ->
                    starAnchor(event.subjectId, scene, projection)
                        ?: centroid(event.relatedIds(), scene, projection)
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
                UniverseEventKind.GALAXY_MERGE -> "并合"
                UniverseEventKind.GALAXY_UNMERGE -> "分开"
                UniverseEventKind.GALAXY_SPLIT -> "分离"
                UniverseEventKind.GALAXY_UNSPLIT -> "重新合拢"
                UniverseEventKind.ATOM_SPLIT -> "由 1 条拆分"
                UniverseEventKind.ATOM_MERGE -> "恒星并合"
                UniverseEventKind.ANNIVERSARY -> "周年"
                else -> null
            },
        )
    }

    private fun DrawScope.radiance(point: Offset, span: Float, tint: Color, light: Float) {
        if (light <= 0f || span <= 0f) return
        val gradient = Brush.radialGradient(
            0f to Color.White,
            .09f to tint.copy(alpha = .96f),
            .28f to tint.copy(alpha = .40f),
            .60f to tint.copy(alpha = .10f),
            1f to tint.copy(alpha = 0f),
            center = point,
            radius = span,
        )
        drawCircle(gradient, span, point, light.coerceIn(0f, 1f))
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
            val gleam = sin(t * PI.toFloat()).coerceAtLeast(0f)
            radiance(center, size.minDimension * (.04f + .15f * gleam), Color(0xFF81D7FF), gleam)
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
                if (index < 0 || projection.starVisible.getOrNull(index) != 1.toByte()) {
                    null
                } else {
                    Offset(projection.starX[index], projection.starY[index])
                }
            }
        if (visible.isEmpty()) return
        val center = visible.reduce { a, b -> a + b } / visible.size.toFloat()
        visible.take(8).forEachIndexed { i, point ->
            val phase = ((t * 1.4f) - i * .055f).coerceIn(0f, 1f)
            if (!simple) {
                val pulse = sin(phase * PI.toFloat()).coerceAtLeast(0f)
                val hue = if (i % 2 == 0) Color(0xFFC19BFF) else Color(0xFF83CFFF)
                val reach = size.minDimension * (.04f + .11f * easeOut(phase))
                radiance(point, reach, hue, pulse)
                drawCircle(hue, reach * .65f, point, pulse * .45f, style = Stroke(density))
                for (ray in 0..5) {
                    val a = ray * PI.toFloat() / 3f + i
                    val d = Offset(cos(a), sin(a)) * reach
                    drawLine(hue, point, point + d * (.45f * pulse), density, alpha = pulse * .75f)
                }
            }
            drawCircle(
                color = palette.ink.copy(alpha = 0.38f + phase * 0.58f),
                radius = 1.7f + phase * 2.2f,
                center = point,
            )
        }
        if (simple) {
            val pulse = sin(t * PI.toFloat()).coerceAtLeast(0f)
            visible.take(8).forEach { point ->
                drawCircle(palette.accent, radius = (5f + 12f * t) * density,
                    center = point, alpha = .65f * pulse, style = Stroke(density))
            }
        } else {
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

    private data class CaptureDestination(val atomId: String, val destination: Offset, val galaxyIndex: Int)

    private fun captureDestinations(
        event: UniverseEvent,
        scene: Scene,
        projection: ProjectionBuffer,
    ): List<CaptureDestination> {
        val targets = buildSet {
            add(event.subjectId)
            runCatching {
                Json.parseToJsonElement(event.payloadJson).jsonObject["galaxyIds"]?.jsonArray
                    ?.map { it.jsonPrimitive.content }.orEmpty()
            }.getOrDefault(emptyList()).let { addAll(it) }
        }
        return event.relatedIds().take(6).mapNotNull { atomId ->
            val point = starAnchor(atomId, scene, projection) ?: return@mapNotNull null
            val index = scene.starAtomIds.indexOf(atomId)
            val galaxyIndex = scene.starGalaxyIndex.getOrNull(index) ?: return@mapNotNull null
            val galaxyId = scene.galaxyIds.getOrNull(galaxyIndex) ?: return@mapNotNull null
            if (galaxyId !in targets || galaxyAnchor(galaxyId, scene, projection) == null) return@mapNotNull null
            CaptureDestination(atomId, point, galaxyIndex)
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
        captureDestinations(event, scene, projection).forEachIndexed { order, destinationInfo ->
            val (atomId, destination, targetIndex) = destinationInfo
            val target = Offset(projection.galaxyX[targetIndex], projection.galaxyY[targetIndex])
            val halo = projection.galaxyHitRadius[targetIndex].coerceAtLeast(36f)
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
                radius = max(2.2f, 1.85f * density),
                center = point,
            )
            // The economical path must be a visible transfer too, not an
            // almost invisible dot. Keep the same source-to-destination travel.
            drawLine(
                color = palette.steel.copy(alpha = (if (simple) 0.44f else 0.28f) * (1f - delayed)),
                start = start,
                end = point,
                strokeWidth = if (simple) density else .8f * density,
            )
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
        val length = max(size.minDimension * .52f, outward.getDistance() * .85f)
        val direction = normalizedOr(outward, Offset(1f, 0f))
        val normal = Offset(-direction.y, direction.x)
        val sign = if (destination.x > size.width / 2f) -1f else 1f
        val start = if (simple) {
            destination + direction * 24f * density
        } else {
            destination + Offset(length * sign, length * if (destination.y < size.height / 2f) .68f else -.68f)
        }
        val control = (destination + start) * .5f + normal * length * .56f
        val current =
            if (simple) {
                mix(start, destination, t)
            } else {
                quadraticPoint(start, control, destination, easeInOut(t))
            }
        if (!simple) {
            val ice = Color(0xFF87D7FF)
            var head = current
            var dustHead = current
            val intensity = ((1f - t) * 6f).coerceIn(0f, 1f)
            for (segment in 1..24) {
                val at = (t - segment * .015f).coerceAtLeast(0f)
                val tail = quadraticPoint(start, control, destination, easeInOut(at))
                val strength = (25 - segment) / 24f
                val light = strength * intensity
                val width = (.25f + 1.55f * strength) * density
                drawLine(ice, tail, head, width * 5f, StrokeCap.Round, alpha = light * .12f)
                drawLine(ice, tail, head, width * 2f, StrokeCap.Round, alpha = light * .44f)
                drawLine(Color.White, tail, head, width, StrokeCap.Round, alpha = light * .92f)
                // A warm, slower dust fan separates from the collimated ion tail.
                val age = 1f - strength
                val dust = tail - normal * (length * .082f * age * age)
                val amber = Color(0xFFFFDBAC)
                drawLine(amber, dustHead, dust, density * (2f + 10f * age), StrokeCap.Round, alpha = .12f * light)
                drawLine(amber, dustHead, dust, density * (.5f + age), StrokeCap.Round, alpha = .55f * light)
                dustHead = dust
                val drift = sin(segment * 8.13f + t * 12f) * age * 12f * density
                drawCircle(ice, density * .75f, tail + normal * drift, light)
                head = tail
                if (at == 0f) break
            }
            radiance(current, size.minDimension * .12f, ice, intensity)
            if (t > .72f) {
                val phase = (t - .72f) / .28f
                val radius = size.minDimension * (.025f + easeOut(phase) * .16f)
                val pulse = sin(phase * PI.toFloat()).coerceAtLeast(0f)
                radiance(destination, radius, Color(0xFFFFD9A0), pulse)
                drawCircle(ice, radius, destination, pulse * .52f, style = Stroke(density))
            }
        }
        drawCircle(palette.ink, 2.6f * density, current, .96f)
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
            color = palette.accent.copy(alpha = 0.10f + pulse * 0.22f),
            radius = base * (2.1f + pulse * 1.4f),
            center = center,
        )
        if (!simple) {
            val radius = max(base * 2.6f, size.minDimension * .055f) * (1f + pulse * .9f)
            val amber = Color(0xFFFFA25B)
            radiance(center, radius * 2.6f, Color(0xFFFF764C), pulse * .85f)
            for (arc in 0..6) {
                val angle = arc * 2.4f + t * .68f
                val radial = Offset(cos(angle), sin(angle))
                val side = Offset(-radial.y, radial.x)
                val inner = center + radial * radius * .25f
                val foot = side * radius * .19f
                val reach = radius * (.53f + .42f * sin(arc * 5f + t * 4f))
                val apex = inner + radial * reach + side * radius * .23f
                val loop = Path().apply {
                    moveTo(inner.x - foot.x, inner.y - foot.y)
                    quadraticBezierTo(apex.x, apex.y, inner.x + foot.x, inner.y + foot.y)
                }
                drawPath(loop, amber, alpha = .20f * pulse, style = Stroke(density * 3.8f))
                drawPath(loop, Color(0xFFFFE8AD), alpha = .90f * pulse, style = Stroke(density * .85f))
            }
            radiance(center, radius * .71f, Color(0xFFFFE8B9), pulse)
            drawArc(
                color = palette.ink.copy(alpha = 0.68f * pulse),
                startAngle = 276f + t * 48f,
                sweepAngle = 92f * pulse,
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
            val span = (atomA - atomB).getDistance()
            val axis = normalizedOr(atomA - atomB, Offset(1f, 0f))
            val across = Offset(-axis.y, axis.x)
            val radius = minOf(span * .3f, size.minDimension * .10f)
            // The pair stays fixed. The two images travel around opposite sides
            // of the lens, converging back onto the source at both endpoints.
            for (side in -1..1 step 2) {
                val primary = side == 1
                val ink = if (primary) palette.accent else palette.steel
                val control = (atomA + atomB) * .5f + across * (side * radius * 1.8f * alpha)
                val at = if (primary) easeInOut(t) else t
                val path = Path().apply {
                    moveTo(atomB.x, atomB.y)
                    quadraticBezierTo(control.x, control.y, atomA.x, atomA.y)
                }
                drawPath(path, ink, alpha = .09f * alpha, style = Stroke(5f * density))
                drawPath(path, ink, alpha = .62f * alpha, style = Stroke(.8f * density))
                if (radius > 1f) radiance(quadraticPoint(atomB, control, atomA, at),
                    radius * (if (primary) .54f else .37f), ink, alpha)
            }
        }
        drawCircle(
            color = palette.accent.copy(alpha = 0.14f + alpha * 0.20f),
            radius = 8f + alpha * 4f,
            center = atomA,
            style = Stroke(1.1f),
        )
    }

    private fun DrawScope.drawGalaxyMerge(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
        reverse: Boolean,
    ) {
        val target =
            galaxyAnchor(event.subjectId, scene, projection)
                ?: galaxyCentroid(event.relatedIds(), scene, projection)
                ?: return
        val targetIndex = scene.galaxyIds.indexOf(event.subjectId)
        val extent =
            if (targetIndex >= 0) {
                projection.galaxyHitRadius[targetIndex].coerceAtLeast(34f)
            } else {
                44f
            }
        val phase = if (reverse) 1f - t else t
        val related = event.relatedIds().mapNotNull { galaxyAnchor(it, scene, projection) }
        if (simple || related.isEmpty()) {
            drawCircle(
                color = palette.accent.copy(alpha = 0.14f + phase * 0.28f),
                radius = extent * (0.38f + phase * 0.16f),
                center = target,
            )
            drawCircle(
                color = palette.gold.copy(alpha = 0.18f + phase * 0.34f),
                radius = extent * 0.72f,
                center = target,
                style = Stroke(1.2f),
            )
            return
        }
        related.take(3).forEachIndexed { index, source ->
            val local = ((phase * 1.12f) - index * 0.06f).coerceIn(0f, 1f)
            val delta = target - source
            val normal = normalizedOr(Offset(-delta.y, delta.x), Offset(0f, 1f))
            val control = (source + target) / 2f + normal * delta.getDistance() * 0.18f
            val point = quadraticPoint(source, control, target, easeInOut(local))
            drawLine(
                color = palette.lineFaint.copy(alpha = 0.14f + 0.34f * (1f - local)),
                start = source,
                end = point,
                strokeWidth = 1.1f,
            )
            drawCircle(
                color = palette.accent.copy(alpha = 0.28f + 0.54f * (1f - local)),
                radius = 4f + 3f * (1f - local),
                center = point,
            )
        }
        drawCircle(
            color = palette.gold.copy(alpha = 0.18f + phase * 0.44f),
            radius = extent * (0.56f + phase * 0.16f),
            center = target,
            style = Stroke(1.35f),
        )
    }

    private fun DrawScope.drawGalaxySplit(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
        reverse: Boolean,
    ) {
        val children = event.relatedIds().mapNotNull { galaxyAnchor(it, scene, projection) }
        val source =
            galaxyAnchor(event.subjectId, scene, projection)
                ?: if (children.isNotEmpty()) {
                    children.reduce { a, b -> a + b } / children.size.toFloat()
                } else {
                    null
                        ?: return
                }
        val phase = if (reverse) 1f - t else t
        if (children.isEmpty()) {
            drawCircle(
                color = palette.accent.copy(alpha = 0.16f + phase * 0.26f),
                radius = 24f + 16f * phase,
                center = source,
                style = Stroke(1.2f),
            )
            return
        }
        children.take(4).forEachIndexed { index, child ->
            val local = ((phase * 1.15f) - index * 0.05f).coerceIn(0f, 1f)
            val point =
                if (simple) {
                    mix(source, child, local)
                } else {
                    val delta = child - source
                    val normal = normalizedOr(Offset(-delta.y, delta.x), Offset(0f, 1f))
                    quadraticPoint(
                        source,
                        (source + child) / 2f + normal * delta.getDistance() * 0.20f,
                        child,
                        easeInOut(local),
                    )
                }
            if (!simple) {
                drawLine(
                    color = palette.steel.copy(alpha = 0.12f + (1f - local) * 0.28f),
                    start = source,
                    end = point,
                    strokeWidth = 1.0f,
                )
            }
            drawCircle(
                color = palette.accent.copy(alpha = 0.30f + local * 0.46f),
                radius = 3f + local * 3f,
                center = point,
            )
        }
    }

    private fun DrawScope.drawAtomSplit(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
    ) {
        val children = event.relatedIds().mapNotNull { starAnchor(it, scene, projection) }
        val source =
            starAnchor(event.subjectId, scene, projection)
                ?: if (children.isNotEmpty()) {
                    children.reduce { a, b -> a + b } / children.size.toFloat()
                } else {
                    null
                        ?: return
                }
        if (children.isEmpty()) {
            drawCircle(
                color = palette.ink.copy(alpha = 0.72f),
                radius = 3f + 4f * t,
                center = source,
            )
            return
        }
        val stretch = sin(t.coerceIn(0f, 0.45f) / 0.45f * PI.toFloat()).coerceAtLeast(0f)
        if (!simple && stretch > 0f) {
            drawOval(
                color = palette.ink.copy(alpha = 0.50f * stretch),
                topLeft = source - Offset(10f * stretch, 2.5f),
                size = Size(20f * stretch, 5f),
            )
        }
        val splitPhase = ((t - 0.25f) / 0.75f).coerceIn(0f, 1f)
        children.take(5).forEachIndexed { index, child ->
            val local = ((splitPhase * 1.12f) - index * 0.035f).coerceIn(0f, 1f)
            val point = mix(source, child, easeOut(local))
            drawCircle(
                color = palette.ink.copy(alpha = 0.36f + local * 0.58f),
                radius = 2.2f + local * 1.8f,
                center = point,
            )
        }
    }

    private fun DrawScope.drawAtomMerge(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
    ) {
        val target =
            starAnchor(event.subjectId, scene, projection)
                ?: centroid(event.relatedIds(), scene, projection)
                ?: return
        val donors = event.relatedIds().mapNotNull { starAnchor(it, scene, projection) }
        donors.take(5).forEachIndexed { index, donor ->
            val local = ((t * 1.12f) - index * 0.04f).coerceIn(0f, 1f)
            val point =
                if (simple) {
                    mix(donor, target, local)
                } else {
                    val delta = target - donor
                    val normal = normalizedOr(Offset(-delta.y, delta.x), Offset(0f, 1f))
                    quadraticPoint(
                        donor,
                        (donor + target) / 2f + normal * delta.getDistance() * 0.15f,
                        target,
                        easeInOut(local),
                    )
                }
            drawCircle(
                color = palette.ink.copy(alpha = 0.62f * (1f - local)),
                radius = 2.6f,
                center = point,
            )
        }
        drawCircle(
            color = palette.accent.copy(alpha = 0.14f + t * 0.28f),
            radius = 7f + t * 5f,
            center = target,
        )
        drawCircle(
            color = palette.ink.copy(alpha = 0.78f + t * 0.18f),
            radius = 2.8f + t * 1.4f,
            center = target,
        )
    }

    private fun DrawScope.drawAnniversary(
        event: UniverseEvent,
        t: Float,
        scene: Scene,
        projection: ProjectionBuffer,
        palette: UniverseRenderPalette,
        simple: Boolean,
    ) {
        val center = starAnchor(event.subjectId, scene, projection) ?: return
        val pulse = if (simple) 1f else (0.5f - 0.5f * cos(t * 2f * PI.toFloat()))
        drawCircle(
            color = palette.gold.copy(alpha = 0.32f + pulse * 0.34f),
            radius = 8f + pulse * 4f,
            center = center,
            style = Stroke(1.2f),
        )
        if (!simple) {
            drawCircle(
                color = palette.gold.copy(alpha = 0.10f + pulse * 0.16f),
                radius = 14f + pulse * 7f,
                center = center,
                style = Stroke(0.9f),
            )
        }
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

    private fun galaxyCentroid(
        galaxyIds: List<String>,
        scene: Scene,
        projection: ProjectionBuffer,
    ): Offset? {
        val points = galaxyIds.mapNotNull { galaxyAnchor(it, scene, projection) }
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
        return Offset(projection.starX[index], projection.starY[index]).takeIf { it.x.isFinite() && it.y.isFinite() }
    }

    private fun galaxyAnchor(
        galaxyId: String,
        scene: Scene,
        projection: ProjectionBuffer,
    ): Offset? {
        val index = scene.galaxyIds.indexOf(galaxyId)
        if (index < 0 || projection.galaxyVisible.getOrNull(index) != 1.toByte()) return null
        return Offset(projection.galaxyX[index], projection.galaxyY[index]).takeIf { it.x.isFinite() && it.y.isFinite() }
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
