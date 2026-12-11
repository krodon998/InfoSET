package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import me.rerere.rikkahub.ui.pages.software.universe.events.ExtinguishVisual
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaHitIndex
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaRenderer
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaStaticMarker
import me.rerere.rikkahub.ui.pages.software.universe.events.drawExtinguish
import me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette
import me.rerere.rikkahub.ui.pages.software.visual.ShaderFactory
import kotlin.collections.AbstractList
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

@Immutable
data class UniverseRenderPalette(
    val base: Color,
    val ink: Color,
    val ink2: Color,
    val lineFaint: Color,
    val accent: Color,
    val steel: Color,
    val gold: Color,
)

fun InfosetPalette.toUniverseRenderPalette() =
    UniverseRenderPalette(
        base = base,
        ink = ink,
        ink2 = ink2,
        lineFaint = lineFaint,
        accent = accent,
        steel = steel,
        gold = gold,
    )

fun Modifier.universeRenderer(
    scene: Scene,
    camera: UniverseCamera,
    hitIndex: HitIndex,
    palette: UniverseRenderPalette,
    budget: RenderBudget,
    selectedAtomId: () -> String? = { null },
    moving: () -> Boolean = { false },
    lowGpu: Boolean = false,
    phenomenaHitIndex: PhenomenaHitIndex? = null,
    nebulaHitIndex: NebulaHitIndex? = null,
    activePhenomenon: UniverseEvent? = null,
    eventProgress: () -> Float = { 1f },
    staticPhenomena: List<UniverseEvent> = emptyList(),
    nebulae: List<NebulaVisual> = emptyList(),
    extinguishVisuals: () -> List<ExtinguishVisual> = { emptyList() },
    shaders: ShaderFactory? = null,
    night: Boolean = false,
): Modifier =
    drawWithCache {
        val frameProjector = UniverseFrameProjector(scene, hitIndex)
        val sprites = StarSprites.create(palette.accent, palette.ink)
        val starBuckets =
            Array(COLOR_BUCKETS * SIZE_BUCKETS * ALPHA_BUCKETS) {
                ReusableOffsetBucket(scene.starWorldX.size)
            }
        val dustBuckets =
            Array(GALAXY_COLOR_BUCKETS * SIZE_BUCKETS) {
                ReusableOffsetBucket(scene.dustWorldX.size)
            }
        val armPaths = Array(scene.galaxyIds.size * 2) { Path() }
        val railPaths = Array(scene.galaxyIds.size) { Path() }
        val armRadius = FloatArray(ARM_STEPS + 1)
        val armCos = Array(2) { FloatArray(ARM_STEPS + 1) }
        val armSin = Array(2) { FloatArray(ARM_STEPS + 1) }
        for (arm in 0..1) {
            for (step in 0..ARM_STEPS) {
                val progress = step.toFloat() / ARM_STEPS
                val angle = progress * ARM_TURN + arm * PI.toFloat()
                armRadius[step] = kotlin.math.exp(0.22f * ARM_TURN * (progress - 1f))
                armCos[arm][step] = cos(angle)
                armSin[arm][step] = sin(angle)
            }
        }
        val backgroundBrush =
            Brush.radialGradient(
                colors =
                listOf(
                    palette.accent.copy(alpha = if (scene.mode == UniverseSceneMode.OVERVIEW) 0.095f else 0.12f),
                    palette.steel.copy(alpha = 0.025f),
                    palette.accent.copy(alpha = 0f),
                ),
                center = Offset(size.width / 2f, size.height / 2f),
                radius = min(size.width, size.height) * 0.46f,
            )
        val cellSizePx = 48.dp.toPx()
        val thinStroke = 0.58.dp.toPx()
        val relationStroke = 0.82.dp.toPx()
        val pointScratch = ProjectionScratch()
        val worldScratch = WorldScratch()
        val phenomenonMarkers = ArrayList<PhenomenaStaticMarker>(24)

        onDrawBehind {
            val yaw = camera.yaw
            val pitch = camera.pitch
            val zoom = camera.zoom
            val targetX = camera.targetX
            val targetY = camera.targetY
            val targetZ = camera.targetZ

            val projection =
                frameProjector.project(
                    scene = scene,
                    width = size.width,
                    height = size.height,
                    cellSizePx = cellSizePx,
                    yaw = yaw,
                    pitch = pitch,
                    zoom = zoom,
                    targetX = targetX,
                    targetY = targetY,
                    targetZ = targetZ,
                )

            drawUniverseBackground(
                palette = palette,
                backgroundBrush = backgroundBrush,
                thinStroke = thinStroke,
                overview = scene.mode == UniverseSceneMode.OVERVIEW,
            )
            with(NebulaLayer) {
                draw(
                    nebulae = nebulae,
                    scene = scene,
                    projection = projection,
                    budget = budget,
                    palette = palette,
                    shaders = shaders,
                    night = night,
                    lowGpu = lowGpu,
                    hitIndex = nebulaHitIndex,
                )
            }
            drawGalaxies(
                scene = scene,
                projection = projection,
                palette = palette,
                sprites = sprites,
                armPaths = armPaths,
                railPaths = railPaths,
                armRadius = armRadius,
                armCos = armCos,
                armSin = armSin,
                yaw = yaw,
                pitch = pitch,
                zoom = zoom,
                targetX = targetX,
                targetY = targetY,
                targetZ = targetZ,
                thinStroke = thinStroke,
                pointScratch = pointScratch,
                worldScratch = worldScratch,
            )
            drawTidalBridges(
                scene = scene,
                projection = projection,
                palette = palette,
                strokeWidth = relationStroke,
                lowGpu = lowGpu,
            )
            drawDust(
                scene = scene,
                projection = projection,
                palette = palette,
                buckets = dustBuckets,
                maxDust = budget.maxDust,
            )
            val selected = selectedAtomId()
            val cameraMoving = moving()
            if (scene.mode == UniverseSceneMode.FOCUSED) {
                drawRelations(
                    scene = scene,
                    projection = projection,
                    palette = palette,
                    strokeWidth = relationStroke,
                    maxLines = budget.maxLines,
                    selectedAtomId = selected,
                    moving = cameraMoving,
                )
            }
            if (!cameraMoving) {
                drawSecondaryMemberships(
                    scene = scene,
                    projection = projection,
                    palette = palette,
                    strokeWidth = relationStroke,
                    maxLines = budget.maxLines,
                )
            }
            drawStars(
                scene = scene,
                projection = projection,
                palette = palette,
                sprites = sprites,
                buckets = starBuckets,
                selectedAtomId = selected,
                maxVisibleStars = budget.maxVisibleStars,
                maxHalos = budget.maxHalos,
                lowGpu = lowGpu,
            )
            phenomenonMarkers.clear()
            staticPhenomena.forEach { event ->
                with(PhenomenaRenderer) {
                    drawStaticMarker(
                        event = event,
                        scene = scene,
                        projection = projection,
                        budget = budget,
                        palette = palette,
                        lowGpu = lowGpu,
                    )
                }?.let(phenomenonMarkers::add)
            }
            activePhenomenon?.let { event ->
                with(PhenomenaRenderer) {
                    render(
                        event = event,
                        progress = eventProgress(),
                        scene = scene,
                        projection = projection,
                        budget = budget,
                        palette = palette,
                        lowGpu = lowGpu,
                    )
                    staticMarker(event, scene, projection)
                }?.let(phenomenonMarkers::add)
            }
            extinguishVisuals().forEach { visual ->
                drawExtinguish(visual, palette)
            }
            phenomenaHitIndex?.rebuild(phenomenonMarkers)
        }
    }

private fun DrawScope.drawUniverseBackground(
    palette: UniverseRenderPalette,
    backgroundBrush: Brush,
    thinStroke: Float,
    overview: Boolean,
) {
    drawRect(palette.base)
    val center = Offset(size.width / 2f, size.height / 2f)
    val fieldRadius = min(size.width, size.height) * 0.46f
    drawCircle(backgroundBrush, radius = fieldRadius, center = center)
    if (!overview) return
    drawCircle(
        color = palette.lineFaint.copy(alpha = 0.42f),
        radius = fieldRadius * 0.34f,
        center = center,
        style = Stroke(thinStroke),
    )
    drawCircle(
        color = palette.lineFaint.copy(alpha = 0.34f),
        radius = fieldRadius * 0.60f,
        center = center,
        style = Stroke(thinStroke),
    )
    drawCircle(
        color = palette.lineFaint.copy(alpha = 0.26f),
        radius = fieldRadius * 0.86f,
        center = center,
        style = Stroke(thinStroke),
    )
    drawLine(
        palette.lineFaint.copy(alpha = 0.38f),
        Offset(center.x, 0f),
        Offset(center.x, size.height),
        thinStroke,
    )
    drawLine(
        palette.lineFaint.copy(alpha = 0.28f),
        Offset(0f, center.y),
        Offset(size.width, center.y),
        thinStroke,
    )
}

private fun DrawScope.drawGalaxies(
    scene: Scene,
    projection: ProjectionBuffer,
    palette: UniverseRenderPalette,
    sprites: StarSprites,
    armPaths: Array<Path>,
    railPaths: Array<Path>,
    armRadius: FloatArray,
    armCos: Array<FloatArray>,
    armSin: Array<FloatArray>,
    yaw: Float,
    pitch: Float,
    zoom: Float,
    targetX: Float,
    targetY: Float,
    targetZ: Float,
    thinStroke: Float,
    pointScratch: ProjectionScratch,
    worldScratch: WorldScratch,
) {
    scene.galaxyIds.indices.forEach { galaxyIndex ->
        if (projection.galaxyVisible[galaxyIndex].toInt() == 0) return@forEach
        val flags = scene.galaxyFlags[galaxyIndex]
        val morphology = scene.galaxyMorphology[galaxyIndex]
        val baseTint = galaxyColor(scene.galaxyColorBuckets[galaxyIndex].toInt(), palette)
        val tint =
            when {
                flags and GalaxySceneFlags.DORMANT != 0 ->
                    lerp(baseTint, Color(0xFF8B7180), .46f)
                flags and GalaxySceneFlags.NEAR_FIELD != 0 ->
                    lerp(baseTint, Color(0xFFE0CFA9), .12f)
                flags and GalaxySceneFlags.FAR_FIELD != 0 ->
                    lerp(baseTint, Color(0xFF6B8AB8), .28f)
                else -> baseTint
            }
        val layerAlpha =
            when {
                flags and GalaxySceneFlags.FAR_FIELD != 0 -> .54f
                flags and GalaxySceneFlags.DORMANT != 0 -> .64f
                flags and GalaxySceneFlags.NEAR_FIELD != 0 -> 1f
                else -> .86f
            }
        val extent = scene.galaxyExtent[galaxyIndex]
        val nucleus = Offset(projection.galaxyX[galaxyIndex], projection.galaxyY[galaxyIndex])
        val glow =
            (
                size.minDimension *
                    extent *
                    zoom *
                    if (scene.mode == UniverseSceneMode.OVERVIEW) 0.38f else 0.50f
                ).coerceAtLeast(1f)
        val spriteSize = (glow * 2f).roundToInt().coerceAtLeast(2)
        drawImage(
            image = sprites.get(scene.galaxyColorBuckets[galaxyIndex].toInt(), 2),
            dstOffset = IntOffset((nucleus.x - glow).roundToInt(), (nucleus.y - glow).roundToInt()),
            dstSize = IntSize(spriteSize, spriteSize),
            alpha =
            (if (scene.mode == UniverseSceneMode.OVERVIEW) 0.55f else 0.72f) *
                layerAlpha,
        )

        val drawSpiral =
            scene.mode == UniverseSceneMode.FOCUSED ||
                morphology == GalaxyMorphologyCode.SPIRAL ||
                morphology == GalaxyMorphologyCode.DWARF
        if (drawSpiral) {
            for (arm in 0..1) {
                val path = armPaths[galaxyIndex * 2 + arm]
                path.reset()
                for (step in 0..ARM_STEPS) {
                    val localRadius = armRadius[step] * extent
                    val localX = armCos[arm][step] * localRadius
                    val localZ = armSin[arm][step] * localRadius
                    localToWorld(
                        scene.galaxyIds[galaxyIndex],
                        scene.galaxyWorldX[galaxyIndex],
                        scene.galaxyWorldY[galaxyIndex],
                        scene.galaxyWorldZ[galaxyIndex],
                        localX,
                        0f,
                        localZ,
                        worldScratch,
                    )
                    UniverseProjection.projectPoint(
                        worldScratch.x - targetX,
                        worldScratch.y - targetY,
                        worldScratch.z - targetZ,
                        size.width,
                        size.height,
                        yaw,
                        pitch,
                        zoom,
                        pointScratch,
                        scene.galaxyDepthBias[galaxyIndex],
                    )
                    if (step == 0) {
                        path.moveTo(pointScratch.x, pointScratch.y)
                    } else {
                        path.lineTo(pointScratch.x, pointScratch.y)
                    }
                }
                val armAlpha =
                    when {
                        scene.mode == UniverseSceneMode.FOCUSED -> .25f
                        flags and GalaxySceneFlags.DORMANT != 0 -> .055f
                        morphology == GalaxyMorphologyCode.DWARF -> .10f
                        else -> .15f
                    } * layerAlpha
                drawPath(
                    path = path,
                    color = tint.copy(alpha = armAlpha),
                    style =
                    Stroke(
                        if (scene.mode == UniverseSceneMode.OVERVIEW) {
                            thinStroke
                        } else {
                            thinStroke * 1.45f
                        },
                    ),
                )
            }
        }

        if (scene.mode == UniverseSceneMode.OVERVIEW && !drawSpiral) {
            val shape = railPaths[galaxyIndex]
            shape.reset()
            for (step in 0..ARM_STEPS) {
                val angle = step.toFloat() / ARM_STEPS * PI.toFloat() * 2f
                val irregularRadius =
                    .62f +
                        sin(angle * 3f + galaxyIndex * .37f) * .10f +
                        sin(angle * 5f + galaxyIndex * .19f) * .06f
                val localX =
                    when (morphology) {
                        GalaxyMorphologyCode.ELLIPTICAL -> cos(angle) * extent * .88f
                        GalaxyMorphologyCode.IRREGULAR -> cos(angle) * extent * irregularRadius
                        else -> cos(angle) * extent * .82f
                    }
                val localZ =
                    when (morphology) {
                        GalaxyMorphologyCode.ELLIPTICAL -> sin(angle) * extent * .55f
                        GalaxyMorphologyCode.IRREGULAR -> sin(angle) * extent * irregularRadius
                        else -> sin(angle) * extent * .82f
                    }
                localToWorld(
                    scene.galaxyIds[galaxyIndex],
                    scene.galaxyWorldX[galaxyIndex],
                    scene.galaxyWorldY[galaxyIndex],
                    scene.galaxyWorldZ[galaxyIndex],
                    localX,
                    0f,
                    localZ,
                    worldScratch,
                )
                UniverseProjection.projectPoint(
                    worldScratch.x - targetX,
                    worldScratch.y - targetY,
                    worldScratch.z - targetZ,
                    size.width,
                    size.height,
                    yaw,
                    pitch,
                    zoom,
                    pointScratch,
                    scene.galaxyDepthBias[galaxyIndex],
                )
                if (step == 0) {
                    shape.moveTo(pointScratch.x, pointScratch.y)
                } else {
                    shape.lineTo(pointScratch.x, pointScratch.y)
                }
            }
            shape.close()
            val shapeAlpha =
                if (morphology == GalaxyMorphologyCode.RING) .34f else .16f
            if (morphology == GalaxyMorphologyCode.RING) {
                drawPath(
                    shape,
                    tint.copy(alpha = .10f * layerAlpha),
                    style = Stroke(thinStroke * 4.2f),
                )
            }
            drawPath(
                shape,
                tint.copy(alpha = shapeAlpha * layerAlpha),
                style =
                Stroke(
                    if (morphology == GalaxyMorphologyCode.RING) {
                        thinStroke * 1.55f
                    } else {
                        thinStroke
                    },
                ),
            )
        }

        if (scene.mode == UniverseSceneMode.FOCUSED) {
            val rail = railPaths[galaxyIndex]
            rail.reset()
            for (step in 0..ARM_STEPS) {
                val angle = step.toFloat() / ARM_STEPS * PI.toFloat() * 2f
                localToWorld(
                    scene.galaxyIds[galaxyIndex],
                    scene.galaxyWorldX[galaxyIndex],
                    scene.galaxyWorldY[galaxyIndex],
                    scene.galaxyWorldZ[galaxyIndex],
                    cos(angle) * extent * 0.96f,
                    0f,
                    sin(angle) * extent * 0.96f,
                    worldScratch,
                )
                UniverseProjection.projectPoint(
                    worldScratch.x - targetX,
                    worldScratch.y - targetY,
                    worldScratch.z - targetZ,
                    size.width,
                    size.height,
                    yaw,
                    pitch,
                    zoom,
                    pointScratch,
                    scene.galaxyDepthBias[galaxyIndex],
                )
                if (step == 0) {
                    rail.moveTo(pointScratch.x, pointScratch.y)
                } else {
                    rail.lineTo(pointScratch.x, pointScratch.y)
                }
            }
            drawPath(
                rail,
                palette.gold.copy(alpha = 0.22f),
                style = Stroke(thinStroke * 1.2f),
            )
        }

        val core =
            (glow * if (scene.mode == UniverseSceneMode.OVERVIEW) 0.085f else 0.060f)
                .coerceAtLeast(2.dp.toPx())
        val coreAlpha =
            (
                if (flags and GalaxySceneFlags.CURRENT_FOCUS != 0) {
                    .78f
                } else if (scene.mode == UniverseSceneMode.OVERVIEW) {
                    .58f
                } else {
                    .76f
                }
                ) * layerAlpha
        drawCircle(
            color = tint.copy(alpha = coreAlpha),
            radius = core * 1.45f,
            center = nucleus,
            style = Stroke(thinStroke * 1.2f),
        )
    }
}

private fun DrawScope.drawTidalBridges(
    scene: Scene,
    projection: ProjectionBuffer,
    palette: UniverseRenderPalette,
    strokeWidth: Float,
    lowGpu: Boolean,
) {
    if (scene.mode != UniverseSceneMode.OVERVIEW) return
    scene.bridgeFromGalaxy.indices.forEach { bridgeIndex ->
        val from = scene.bridgeFromGalaxy[bridgeIndex]
        val to = scene.bridgeToGalaxy[bridgeIndex]
        if (
            from !in projection.galaxyX.indices ||
            to !in projection.galaxyX.indices ||
            projection.galaxyVisible[from].toInt() == 0 ||
            projection.galaxyVisible[to].toInt() == 0
        ) {
            return@forEach
        }
        val strength = scene.bridgeStrength[bridgeIndex].coerceIn(0f, 1f)
        val start = Offset(projection.galaxyX[from], projection.galaxyY[from])
        val end = Offset(projection.galaxyX[to], projection.galaxyY[to])
        if (!lowGpu) {
            drawLine(
                color = palette.accent.copy(alpha = .035f + strength * .055f),
                start = start,
                end = end,
                strokeWidth = strokeWidth * 4.2f,
            )
        }
        drawLine(
            color = palette.ink2.copy(alpha = .12f + strength * .18f),
            start = start,
            end = end,
            strokeWidth = if (lowGpu) strokeWidth * .72f else strokeWidth,
        )
    }

    if (lowGpu) return
    scene.bridgeEvidenceStar.indices.forEach { evidenceIndex ->
        val star = scene.bridgeEvidenceStar[evidenceIndex]
        val bridge = scene.bridgeEvidenceBridge[evidenceIndex]
        if (
            bridge !in scene.bridgeStrength.indices ||
            star !in projection.starX.indices ||
            projection.starVisible[star].toInt() == 0
        ) {
            return@forEach
        }
        drawCircle(
            color = palette.ink.copy(alpha = .46f),
            radius = 1.15.dp.toPx(),
            center = Offset(projection.starX[star], projection.starY[star]),
        )
    }
}

private fun DrawScope.drawDust(
    scene: Scene,
    projection: ProjectionBuffer,
    palette: UniverseRenderPalette,
    buckets: Array<ReusableOffsetBucket>,
    maxDust: Int,
) {
    buckets.forEach(ReusableOffsetBucket::clear)
    var acceptedDust = 0
    scene.dustWorldX.indices.forEach { index ->
        if (acceptedDust >= maxDust) return@forEach
        if (projection.dustVisible[index].toInt() == 0) return@forEach
        val galaxy = scene.dustGalaxyIndex[index]
        if (galaxy !in scene.galaxyColorBuckets.indices) return@forEach
        val color = scene.galaxyColorBuckets[galaxy].toInt().coerceIn(0, GALAXY_COLOR_BUCKETS - 1)
        val sizeBucket = scene.dustSizeBuckets[index].toInt().coerceIn(0, SIZE_BUCKETS - 1)
        buckets[color * SIZE_BUCKETS + sizeBucket].add(projection.dustX[index], projection.dustY[index])
        acceptedDust += 1
    }
    buckets.forEachIndexed { index, bucket ->
        if (bucket.isEmpty()) return@forEachIndexed
        val colorBucket = index / SIZE_BUCKETS
        val sizeBucket = index % SIZE_BUCKETS
        drawPoints(
            points = bucket,
            pointMode = PointMode.Points,
            color = galaxyColor(colorBucket, palette).copy(
                alpha = if (scene.mode == UniverseSceneMode.OVERVIEW) 0.22f else 0.38f
            ),
            strokeWidth = when (sizeBucket) {
                2 -> 2.24.dp.toPx()
                1 -> 1.52.dp.toPx()
                else -> 0.96.dp.toPx()
            },
            cap = StrokeCap.Round,
        )
    }
}

private fun DrawScope.drawRelations(
    scene: Scene,
    projection: ProjectionBuffer,
    palette: UniverseRenderPalette,
    strokeWidth: Float,
    maxLines: Int,
    selectedAtomId: String?,
    moving: Boolean,
) {
    var regularLines = 0
    val regularLimit = minOf(P9_RELATION_TOP_LIMIT, maxLines.coerceAtLeast(0))
    scene.relationFromStar.indices.forEach { relationIndex ->
        val from = scene.relationFromStar[relationIndex]
        val to = scene.relationToStar[relationIndex]
        if (
            from !in projection.starX.indices ||
            to !in projection.starX.indices ||
            projection.starVisible[from].toInt() == 0 ||
            projection.starVisible[to].toInt() == 0
        ) {
            return@forEach
        }

        val flags = scene.relationFlags.getOrElse(relationIndex) { 0 }
        val selectedRelation =
            selectedAtomId != null &&
                (
                    scene.starAtomIds.getOrNull(from) == selectedAtomId ||
                        scene.starAtomIds.getOrNull(to) == selectedAtomId
                    )
        val pinned = flags and RelationSceneFlags.PINNED != 0
        val stellarSystem = flags and RelationSceneFlags.STELLAR_SYSTEM != 0
        val essential = selectedRelation || pinned || stellarSystem
        if (moving && !essential) return@forEach
        if (!essential) {
            if (regularLines >= regularLimit) return@forEach
            regularLines += 1
        }

        val galaxyIndex = scene.starGalaxyIndex[from]
        val galaxyTint =
            if (galaxyIndex in scene.galaxyColorBuckets.indices) {
                galaxyColor(scene.galaxyColorBuckets[galaxyIndex].toInt(), palette)
            } else {
                palette.ink2
            }
        val weight = scene.relationWeight.getOrElse(relationIndex) { .5f }.coerceIn(0f, 1.7f)
        val color =
            when {
                selectedRelation -> palette.gold
                pinned -> palette.gold
                stellarSystem -> palette.ink
                else -> galaxyTint
            }
        val alpha =
            when {
                selectedRelation -> .78f
                pinned -> .66f
                stellarSystem -> .52f
                else -> (.14f + weight * .16f).coerceAtMost(.38f)
            }
        val width =
            strokeWidth *
                when {
                    selectedRelation -> 1.55f
                    pinned -> 1.35f
                    stellarSystem -> 1.16f
                    else -> .86f + weight * .22f
                }

        drawLine(
            color = color.copy(alpha = alpha),
            start = Offset(projection.starX[from], projection.starY[from]),
            end = Offset(projection.starX[to], projection.starY[to]),
            strokeWidth = width,
        )
    }
}

private fun DrawScope.drawSecondaryMemberships(
    scene: Scene,
    projection: ProjectionBuffer,
    palette: UniverseRenderPalette,
    strokeWidth: Float,
    maxLines: Int,
) {
    var drawnLines = 0
    scene.secondaryMembershipStar.indices.forEach { index ->
        if (drawnLines >= maxLines) return@forEach
        val star = scene.secondaryMembershipStar[index]
        val galaxy = scene.secondaryMembershipGalaxy[index]
        if (
            star !in projection.starX.indices ||
            galaxy !in projection.galaxyX.indices ||
            projection.starVisible[star].toInt() == 0
        ) {
            return@forEach
        }
        drawLine(
            color = palette.gold.copy(alpha = 0.34f),
            start = Offset(projection.starX[star], projection.starY[star]),
            end = Offset(projection.galaxyX[galaxy], projection.galaxyY[galaxy]),
            strokeWidth = strokeWidth * 0.82f,
        )
        drawnLines += 1
    }
}

private fun DrawScope.drawStars(
    scene: Scene,
    projection: ProjectionBuffer,
    palette: UniverseRenderPalette,
    sprites: StarSprites,
    buckets: Array<ReusableOffsetBucket>,
    selectedAtomId: String?,
    maxVisibleStars: Int,
    maxHalos: Int,
    lowGpu: Boolean,
) {
    buckets.forEach(ReusableOffsetBucket::clear)

    var acceptedStars = 0
    projection.starOrder.forEach { starIndex ->
        if (acceptedStars >= maxVisibleStars) return@forEach
        if (projection.starVisible[starIndex].toInt() == 0) return@forEach
        val rawColor = scene.starColorBuckets[starIndex].toInt()
        val colorIndex =
            if (rawColor < 0) {
                ACCENT_COLOR_INDEX
            } else {
                rawColor.coerceIn(0, GALAXY_COLOR_BUCKETS - 1)
            }
        val radius = projection.starRadius[starIndex]
        val sizeBucket =
            when {
                radius >= 6f -> 2
                radius >= 3.5f -> 1
                else -> 0
            }
        val alphaBucket =
            when {
                scene.starAlpha[starIndex] < .44f -> 0
                scene.starAlpha[starIndex] < .72f -> 1
                else -> 2
            }
        buckets[(colorIndex * SIZE_BUCKETS + sizeBucket) * ALPHA_BUCKETS + alphaBucket].add(
            projection.starX[starIndex],
            projection.starY[starIndex],
        )
        acceptedStars += 1
    }

    buckets.forEachIndexed { index, bucket ->
        if (bucket.isEmpty()) return@forEachIndexed
        val colorAndSize = index / ALPHA_BUCKETS
        val alphaBucket = index % ALPHA_BUCKETS
        val colorIndex = colorAndSize / SIZE_BUCKETS
        val sizeBucket = colorAndSize % SIZE_BUCKETS
        val color =
            if (colorIndex == ACCENT_COLOR_INDEX) palette.accent else galaxyColor(colorIndex, palette)
        drawPoints(
            points = bucket,
            pointMode = PointMode.Points,
            color = color.copy(alpha = STAR_ALPHA_LEVELS[alphaBucket]),
            strokeWidth =
            when (sizeBucket) {
                2 -> 10f
                1 -> 7f
                else -> 4f
            },
            cap = StrokeCap.Round,
        )
    }

    projection.starOrder.forEach { starIndex ->
        if (projection.starVisible[starIndex].toInt() == 0) return@forEach
        val center = Offset(projection.starX[starIndex], projection.starY[starIndex])
        val radius = projection.starRadius[starIndex].coerceAtLeast(.8f)
        val flags = scene.starFlags[starIndex]
        val alpha = scene.starAlpha[starIndex].coerceIn(.10f, 1f)
        val lifecycle = scene.starLifecycle.getOrElse(starIndex) { StarLifecycleCode.ACTIVE }

        when (lifecycle) {
            StarLifecycleCode.COOLING -> {
                drawCircle(
                    color = P9_COOLING.copy(alpha = (.50f + alpha * .34f).coerceAtMost(.82f)),
                    radius = radius * .86f,
                    center = center,
                )
            }
            StarLifecycleCode.DORMANT -> {
                drawCircle(
                    color = P9_DORMANT.copy(alpha = (.42f + alpha * .28f).coerceAtMost(.70f)),
                    radius = radius * .74f,
                    center = center,
                )
            }
            StarLifecycleCode.WHITE_DWARF -> {
                drawCircle(
                    color = P9_WHITE_DWARF.copy(alpha = .94f),
                    radius = radius * .78f,
                    center = center,
                )
                drawCircle(
                    color = Color.White.copy(alpha = .70f),
                    radius = radius + 1.4.dp.toPx(),
                    center = center,
                    style = Stroke(.62.dp.toPx()),
                )
            }
        }

        if (flags and SceneStarFlags.MARKDOWN != 0) {
            val half = radius * .58f
            val stampColor =
                when (lifecycle) {
                    StarLifecycleCode.COOLING -> P9_COOLING
                    StarLifecycleCode.DORMANT -> P9_DORMANT
                    StarLifecycleCode.WHITE_DWARF -> P9_WHITE_DWARF
                    else -> palette.ink
                }
            drawRect(
                color = stampColor.copy(alpha = .72f),
                topLeft = Offset(center.x - half, center.y - half),
                size = Size(half * 2f, half * 2f),
            )
        }

        if (flags and SceneStarFlags.ACCRETION != 0) {
            val evidenceThickness =
                scene.starAccretionThickness.getOrElse(starIndex) { 0f }.coerceAtLeast(1f)
            val ringRadius = radius * 1.85f + 2.2.dp.toPx()
            val ringHeight = ringRadius * .54f
            val galaxyIndex = scene.starGalaxyIndex.getOrElse(starIndex) { -1 }
            val rotation =
                if (galaxyIndex in scene.galaxyIds.indices) {
                    hash01(scene.galaxyIds[galaxyIndex], 0x73B9C5D) * 360f
                } else {
                    0f
                }
            rotate(degrees = rotation, pivot = center) {
                if (!lowGpu) {
                    drawOval(
                        color = palette.ink.copy(alpha = .10f),
                        topLeft = Offset(center.x - ringRadius, center.y - ringHeight),
                        size = Size(ringRadius * 2f, ringHeight * 2f),
                        style =
                        Stroke(
                            (0.55f + evidenceThickness * .23f)
                                .coerceAtMost(1.8f)
                                .dp
                                .toPx(),
                        ),
                    )
                }
                drawOval(
                    color = palette.ink.copy(alpha = if (lowGpu) .44f else .32f),
                    topLeft = Offset(center.x - ringRadius, center.y - ringHeight),
                    size = Size(ringRadius * 2f, ringHeight * 2f),
                    style = Stroke(if (lowGpu) .55.dp.toPx() else .72.dp.toPx()),
                )
            }
        }

        if (flags and SceneStarFlags.PINNED != 0) {
            drawCircle(
                color = palette.gold.copy(alpha = .74f),
                radius = radius + 2.0.dp.toPx(),
                center = center,
                style = Stroke(.72.dp.toPx()),
            )
        }

        if (flags and SceneStarFlags.REVIEW_ONLY != 0) {
            drawCircle(
                color = palette.steel.copy(alpha = .52f),
                radius = radius + 2.4.dp.toPx(),
                center = center,
                style = Stroke(.62.dp.toPx()),
            )
        }
    }

    scene.companionOwnerStar.indices.forEach { companionIndex ->
        val owner = scene.companionOwnerStar[companionIndex]
        if (
            owner !in projection.starX.indices ||
            projection.starVisible[owner].toInt() == 0
        ) {
            return@forEach
        }
        val ownerCenter = Offset(projection.starX[owner], projection.starY[owner])
        val ownerRadius = projection.starRadius[owner].coerceAtLeast(1f)
        val dx = scene.companionOffsetX.getOrElse(companionIndex) { 1f }
        val dy = scene.companionOffsetY.getOrElse(companionIndex) { 0f }
        val distance = ownerRadius * 2.5f + 3.0.dp.toPx()
        val companionCenter =
            Offset(
                ownerCenter.x + dx * distance,
                ownerCenter.y + dy * distance,
            )
        val color =
            galaxyColor(
                scene.companionColorBuckets.getOrElse(companionIndex) { 0 }.toInt(),
                palette,
            )
        drawCircle(
            color = color.copy(alpha = .90f),
            radius = (ownerRadius * .30f).coerceAtLeast(1.15.dp.toPx()),
            center = companionCenter,
        )

        if (scene.starAtomIds.getOrNull(owner) == selectedAtomId) {
            val rayLength = min(size.width, size.height) * .17f
            drawLine(
                color = palette.gold.copy(alpha = .40f),
                start = companionCenter,
                end =
                Offset(
                    ownerCenter.x + dx * rayLength,
                    ownerCenter.y + dy * rayLength,
                ),
                strokeWidth = .62.dp.toPx(),
            )
        }
    }

    var drawnHalos = 0
    projection.starOrder.forEach { starIndex ->
        if (projection.starVisible[starIndex].toInt() == 0) return@forEach
        val selected = scene.starAtomIds[starIndex] == selectedAtomId
        val special =
            selected ||
                scene.starFlags[starIndex] and SceneStarFlags.CORE != 0 ||
                scene.starFlags[starIndex] and SceneStarFlags.PINNED != 0 ||
                scene.starFlags[starIndex] and SceneStarFlags.WHITE_DWARF != 0
        if (!special) return@forEach
        if (!selected && drawnHalos >= maxHalos) return@forEach
        val radius = projection.starRadius[starIndex]
        val glowRatio = scene.starGlowRatio.getOrElse(starIndex) { 1f }.coerceIn(.8f, 2f)
        val sharpness = scene.starSharpness.getOrElse(starIndex) { 1f }.coerceIn(.3f, 1f)
        val halo =
            radius *
                (
                    if (selected) {
                        5f
                    } else if (scene.mode == UniverseSceneMode.OVERVIEW) {
                        3.2f
                    } else {
                        4.1f
                    }
                    ) *
                glowRatio
        val side = (halo * 2f).roundToInt().coerceAtLeast(2)
        drawImage(
            image =
            sprites.get(
                scene.starColorBuckets[starIndex].toInt(),
                when {
                    radius >= 6f -> 2
                    radius >= 3.5f -> 1
                    else -> 0
                },
            ),
            dstOffset =
            IntOffset(
                (projection.starX[starIndex] - halo).roundToInt(),
                (projection.starY[starIndex] - halo).roundToInt(),
            ),
            dstSize = IntSize(side, side),
            alpha =
            (if (selected) .82f else .58f) *
                (.68f + sharpness * .32f),
        )
        if (!selected) drawnHalos += 1
        if (selected) {
            drawCircle(
                color = palette.gold.copy(alpha = 0.78f),
                radius = radius + 5.dp.toPx(),
                center = Offset(projection.starX[starIndex], projection.starY[starIndex]),
                style = Stroke(1.dp.toPx()),
            )
        }
    }
}

private class ReusableOffsetBucket(
    capacity: Int,
) : AbstractList<Offset>() {
    private var xs = FloatArray(capacity.coerceAtLeast(1))
    private var ys = FloatArray(capacity.coerceAtLeast(1))
    private var count = 0

    override val size: Int
        get() = count

    override fun get(index: Int): Offset {
        if (index !in 0 until count) throw IndexOutOfBoundsException(index)
        return Offset(xs[index], ys[index])
    }

    fun add(
        x: Float,
        y: Float,
    ) {
        if (count == xs.size) {
            val nextSize = xs.size * 2
            xs = xs.copyOf(nextSize)
            ys = ys.copyOf(nextSize)
        }
        xs[count] = x
        ys[count] = y
        count += 1
    }

    fun clear() {
        count = 0
    }
}

private fun galaxyColor(
    bucket: Int,
    palette: UniverseRenderPalette,
): Color =
    when (bucket) {
        0 -> Color(0xFF6F9CFF)
        1 -> Color(0xFF75B6D7)
        2 -> Color(0xFFA5B8E8)
        3 -> Color(0xFFC8AE6A)
        4 -> Color(0xFF7FA4C4)
        5 -> Color(0xFFB0A7D5)
        else -> palette.accent
    }

private fun localToWorld(
    galaxyId: String,
    originX: Float,
    originY: Float,
    originZ: Float,
    localX: Float,
    localY: Float,
    localZ: Float,
    out: WorldScratch,
) {
    val inclination = 0.48f + hash01(galaxyId, 0x2156A33) * 0.62f
    val rotation = hash01(galaxyId, 0x73B9C5D) * PI.toFloat() * 2f
    val y1 = localY * cos(inclination) - localZ * sin(inclination)
    val z1 = localY * sin(inclination) + localZ * cos(inclination)
    val x2 = localX * cos(rotation) - z1 * sin(rotation)
    val z2 = localX * sin(rotation) + z1 * cos(rotation)
    out.x = originX + x2
    out.y = originY + y1
    out.z = originZ + z2
}

private class WorldScratch {
    var x: Float = 0f
    var y: Float = 0f
    var z: Float = 0f
}

private fun hash01(
    value: String,
    salt: Int,
): Float {
    var x = value.hashCode() xor salt
    x = x xor (x ushr 16)
    x *= -0x7a143595
    x = x xor (x ushr 13)
    x *= -0x3d4d51cb
    x = x xor (x ushr 16)
    return (x ushr 1).toFloat() / Int.MAX_VALUE.toFloat()
}

private const val ARM_TURN = 10.053096f
private const val ARM_STEPS = 96
private const val GALAXY_COLOR_BUCKETS = 6
private const val ACCENT_COLOR_INDEX = 6
private const val COLOR_BUCKETS = 7
private const val SIZE_BUCKETS = 3
private const val ALPHA_BUCKETS = 3
private const val P9_RELATION_TOP_LIMIT = 40
private val STAR_ALPHA_LEVELS = floatArrayOf(.36f, .60f, .88f)
private val P9_COOLING = Color(0xFFE0A05B)
private val P9_DORMANT = Color(0xFF8D3E43)
private val P9_WHITE_DWARF = Color(0xFFDDEBFF)
