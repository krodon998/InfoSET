package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette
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
): Modifier =
    drawWithCache {
        val projection =
            ProjectionBuffer(
                starCapacity = scene.starWorldX.size,
                galaxyCapacity = scene.galaxyWorldX.size,
                dustCapacity = scene.dustWorldX.size,
            )
        val sprites = StarSprites.create(palette.accent, palette.ink)
        val starBuckets =
            Array(COLOR_BUCKETS * SIZE_BUCKETS) {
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

        onDrawBehind {
            val yaw = camera.yaw
            val pitch = camera.pitch
            val zoom = camera.zoom
            val targetX = camera.targetX
            val targetY = camera.targetY
            val targetZ = camera.targetZ

            UniverseProjection.project(
                scene = scene,
                width = size.width,
                height = size.height,
                yaw = yaw,
                pitch = pitch,
                zoom = zoom,
                targetX = targetX,
                targetY = targetY,
                targetZ = targetZ,
                out = projection,
            )
            hitIndex.rebuild(
                width = size.width,
                height = size.height,
                cellSizePx = cellSizePx,
                projection = projection,
            )

            drawUniverseBackground(
                palette = palette,
                backgroundBrush = backgroundBrush,
                thinStroke = thinStroke,
                overview = scene.mode == UniverseSceneMode.OVERVIEW,
            )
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
            drawDust(
                scene = scene,
                projection = projection,
                palette = palette,
                buckets = dustBuckets,
                maxDust = budget.maxDust,
            )
            if (!moving()) {
                drawRelations(
                    scene = scene,
                    projection = projection,
                    palette = palette,
                    strokeWidth = relationStroke,
                    maxLines = budget.maxLines,
                )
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
                selectedAtomId = selectedAtomId(),
                maxVisibleStars = budget.maxVisibleStars,
                maxHalos = budget.maxHalos,
            )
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
        val tint = galaxyColor(scene.galaxyColorBuckets[galaxyIndex].toInt(), palette)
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
            alpha = if (scene.mode == UniverseSceneMode.OVERVIEW) 0.55f else 0.72f,
        )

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
                )
                if (step == 0) path.moveTo(pointScratch.x, pointScratch.y) else path.lineTo(pointScratch.x, pointScratch.y)
            }
            drawPath(
                path = path,
                color = tint.copy(alpha = if (scene.mode == UniverseSceneMode.OVERVIEW) 0.15f else 0.25f),
                style = Stroke(if (scene.mode == UniverseSceneMode.OVERVIEW) thinStroke else thinStroke * 1.45f),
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
                )
                if (step == 0) rail.moveTo(pointScratch.x, pointScratch.y) else rail.lineTo(pointScratch.x, pointScratch.y)
            }
            drawPath(rail, palette.gold.copy(alpha = 0.22f), style = Stroke(thinStroke * 1.2f))
        }

        val core = (glow * if (scene.mode == UniverseSceneMode.OVERVIEW) 0.085f else 0.060f)
            .coerceAtLeast(2.dp.toPx())
        drawCircle(
            color = tint.copy(alpha = if (scene.mode == UniverseSceneMode.OVERVIEW) 0.58f else 0.76f),
            radius = core * 1.45f,
            center = nucleus,
            style = Stroke(thinStroke * 1.2f),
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
) {
    var drawnLines = 0
    scene.relationFromStar.indices.forEach { relationIndex ->
        if (drawnLines >= maxLines) return@forEach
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
        val galaxyIndex = scene.starGalaxyIndex[from]
        val color =
            if (galaxyIndex in scene.galaxyColorBuckets.indices) {
                galaxyColor(scene.galaxyColorBuckets[galaxyIndex].toInt(), palette)
            } else {
                palette.ink2
            }
        drawLine(
            color = color.copy(alpha = if (scene.mode == UniverseSceneMode.OVERVIEW) 0.14f else 0.28f),
            start = Offset(projection.starX[from], projection.starY[from]),
            end = Offset(projection.starX[to], projection.starY[to]),
            strokeWidth = strokeWidth,
        )
        drawnLines += 1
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
) {
    buckets.forEach(ReusableOffsetBucket::clear)

    var acceptedStars = 0
    projection.starOrder.forEach { starIndex ->
        if (acceptedStars >= maxVisibleStars) return@forEach
        if (projection.starVisible[starIndex].toInt() == 0) return@forEach
        val rawColor = scene.starColorBuckets[starIndex].toInt()
        val colorIndex = if (rawColor < 0) ACCENT_COLOR_INDEX else rawColor.coerceIn(0, GALAXY_COLOR_BUCKETS - 1)
        val radius = projection.starRadius[starIndex]
        val sizeBucket =
            when {
                radius >= 6f -> 2
                radius >= 3.5f -> 1
                else -> 0
            }
        buckets[colorIndex * SIZE_BUCKETS + sizeBucket].add(
            projection.starX[starIndex],
            projection.starY[starIndex],
        )
        acceptedStars += 1
    }

    buckets.forEachIndexed { index, bucket ->
        if (bucket.isEmpty()) return@forEachIndexed
        val colorIndex = index / SIZE_BUCKETS
        val sizeBucket = index % SIZE_BUCKETS
        val color =
            if (colorIndex == ACCENT_COLOR_INDEX) palette.accent else galaxyColor(colorIndex, palette)
        drawPoints(
            points = bucket,
            pointMode = PointMode.Points,
            color = color.copy(alpha = 0.88f),
            strokeWidth = when (sizeBucket) {
                2 -> 10f
                1 -> 7f
                else -> 4f
            },
            cap = StrokeCap.Round,
        )
    }

    var drawnHalos = 0
    projection.starOrder.forEach { starIndex ->
        if (projection.starVisible[starIndex].toInt() == 0) return@forEach
        val selected = scene.starAtomIds[starIndex] == selectedAtomId
        val special =
            selected ||
                scene.starFlags[starIndex] and SceneStarFlags.CORE != 0 ||
                scene.starFlags[starIndex] and SceneStarFlags.PINNED != 0
        if (!special) return@forEach
        if (!selected && drawnHalos >= maxHalos) return@forEach
        val radius = projection.starRadius[starIndex]
        val halo = radius * if (selected) 5f else if (scene.mode == UniverseSceneMode.OVERVIEW) 3.2f else 4.1f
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
            alpha = if (selected) 0.82f else 0.58f,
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
