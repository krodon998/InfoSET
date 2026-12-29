package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import me.rerere.rikkahub.ui.pages.software.universe.events.ExtinguishVisual
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaHitIndex
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaRenderer
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaFrameVisibility
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaStaticMarker
import me.rerere.rikkahub.ui.pages.software.universe.events.drawExtinguish
import me.rerere.rikkahub.ui.pages.software.visual.InfosetPalette
import me.rerere.rikkahub.ui.pages.software.visual.ShaderFactory
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import kotlin.collections.AbstractList
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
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
    phenomenonCandidates: List<UniverseEvent> = emptyList(),
    onPhenomenaVisibility: ((PhenomenaFrameVisibility) -> Unit)? = null,
    onPhenomenonPainted: ((String, Float) -> Unit)? = null,
    nebulae: List<NebulaVisual> = emptyList(),
    extinguishVisuals: () -> List<ExtinguishVisual> = { emptyList() },
    shaders: ShaderFactory? = null,
    night: Boolean = false,
    frameTopPx: Int = 0,
    frameBottomPx: Int = 0,
    carriedStar: Int = -1,
    neighbours: List<SkyNeighbour> = emptyList(),
    galaxyPassage: GalaxyPassage? = null,
    lightClock: State<Float>? = null,
    skyCamera: UniverseCamera = camera,
    backgroundCompensationY: Float = 0f,
    backgroundCompensationX: Float = 0f,
    opticalShift: Offset = Offset.Zero,
    recordAperture: Boolean = false,
    instrument: (DrawScope.(UniverseCamera, Boolean) -> Unit)? = null,
): Modifier =
    drawWithCache {
        val frameProjector = UniverseFrameProjector(scene, hitIndex, galaxyPassage)
        val catalogue = if (scene.mode == UniverseSceneMode.OVERVIEW) {
            CatalogueLight(scene, palette, night, lowGpu || budget.simplifiedForJank)
        } else null
        val sprites = StarSprites.create(palette.accent, palette.ink)
        val galaxyPhases = FloatArray(scene.galaxyIds.size) { hash01(scene.galaxyIds[it], 0x6295) }
        val phases = FloatArray(scene.starAtomIds.size) { hash01(scene.starAtomIds[it], 0x273B) * 6.283185f }
        val starBuckets =
            Array(COLOR_BUCKETS * SIZE_BUCKETS * STAR_ALPHA_BUCKETS) {
                ReusableOffsetBucket(minOf(32, scene.starWorldX.size))
            }
        val dustBuckets =
            Array(GALAXY_COLOR_BUCKETS * SIZE_BUCKETS * DUST_DEPTH_BANDS) {
                ReusableOffsetBucket(minOf(64, scene.dustWorldX.size))
            }
        val armPaths = Array(scene.galaxyIds.size * 2) { Path() }
        val railPaths = Array(scene.galaxyIds.size) { Path() }
        val frontRail = Path()
        val planes = Array(scene.galaxyIds.size) { index ->
            val tint = galaxyColor(scene.galaxyColorBuckets[index].toInt(), palette)
            Brush.radialGradient(
                0f to lerp(tint, palette.ink, .42f),
                .09f to tint.copy(alpha = .64f),
                .28f to tint.copy(alpha = .29f),
                .60f to tint.copy(alpha = .10f),
                1f to tint.copy(alpha = 0f),
                center = Offset.Zero,
                radius = 1f,
            )
        }
        val clouds = SpiralClouds()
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
        val thinStroke = .75.dp.toPx()
        val relationStroke = .75.dp.toPx()
        val field = observationFrame(
            size,
            12.dp.toPx(),
            frameTopPx + 6.dp.toPx(),
            size.height - frameBottomPx - 6.dp.toPx(),
            horizon = if (recordAperture) (size.height + frameTopPx - frameBottomPx) * .5f else size.height * .5f,
        )
        val hairline = Stroke(thinStroke)
        val rim = Stroke(1.25.dp.toPx())
        val penumbra = Stroke(4.5.dp.toPx(), cap = StrokeCap.Round)
        val pointScratch = ProjectionScratch()
        val worldScratch = WorldScratch()
        val occultation = Brush.radialGradient(
            listOf(palette.base, palette.base.copy(.61f), palette.base.copy(0f)), Offset.Zero, 1f,
        )
        val skyDepth = SkyDepth(scene.galaxyIds.size)
        val discs = Array(scene.galaxyIds.size) { GalaxyPlane(scene.galaxyIds[it]) }
        val starlight = FocusedGalaxyLight(
            economical = lowGpu,
            galaxyId = scene.focusedGalaxyId.orEmpty(),
            tint = galaxyColor(scene.galaxyColorBuckets.firstOrNull()?.toInt() ?: 0, palette).toArgb(),
        )
        val atmosphere = if (scene.localDisc && scene.starAtomIds.isNotEmpty() &&
            shaders != null && !lowGpu && budget.nebulaDetail == 2 && !budget.simplifiedForJank
        ) {
            discAtmosphere(discs[0], galaxyColor(scene.galaxyColorBuckets[0].toInt(), palette), night)
        } else null
        val neighbourScratch = ProjectionScratch()
        val phenomenonMarkers = ArrayList<PhenomenaStaticMarker>(24)
        val projectedEventStars = PhenomenaRenderer.referencedStarIndices(
            (phenomenonCandidates + staticPhenomena + listOfNotNull(activePhenomenon)).distinctBy { it.id },
            scene,
        )

        // Eligibility only changes when a referenced point enters/leaves the
        // projected view. Reuse the checked event set during continuous motion.
        val priorStars = ByteArray(projectedEventStars.size) { -1 }
        val priorGalaxies = ByteArray(scene.galaxyIds.size) { -1 }
        var checkedFrame: PhenomenaFrameVisibility? = null
        fun frameVisibility(projection: ProjectionBuffer): PhenomenaFrameVisibility {
            var changed = checkedFrame == null
            projectedEventStars.forEachIndexed { i, index ->
                val visible: Byte = if (projection.phenomenonStarVisible(index)) 1 else 0
                if (priorStars[i] != visible) changed = true
                priorStars[i] = visible
            }
            projection.galaxyVisible.indices.forEach { i ->
                val visible: Byte = if (projection.phenomenonGalaxyVisible(i)) 1 else 0
                if (priorGalaxies[i] != visible) changed = true
                priorGalaxies[i] = visible
            }
            if (changed) {
                val markerIds = linkedSetOf<String>()
                val renderableIds = linkedSetOf<String>()
                phenomenonCandidates.forEach { event ->
                    if (PhenomenaRenderer.staticMarker(event, scene, projection) != null) markerIds += event.id
                    if (PhenomenaRenderer.animationReady(event, scene, projection)) renderableIds += event.id
                }
                checkedFrame = PhenomenaFrameVisibility(scene, phenomenonCandidates, markerIds, renderableIds)
            }
            return checkNotNull(checkedFrame)
        }

        fun DrawScope.drawPhenomena(projection: ProjectionBuffer, catalogueMode: Boolean) {
            // Catalogue and local disc share the same overlay. Only the local
            // disc gives these markers separate hit targets; the overview remains
            // a galaxy picker, with the full history reachable from Recent.
            phenomenonMarkers.clear()
            staticPhenomena.forEach { event ->
                if (catalogueMode) {
                    // Do not reintroduce a persistent layer of visible atoms.
                    // A galaxy-level sign is appropriate even with reduced motion.
                    if (!event.subjectKind.equals("GALAXY", ignoreCase = true)) return@forEach
                }
                with(PhenomenaRenderer) {
                    drawStaticMarker(event, scene, projection, budget, palette, lowGpu)
                }?.let(phenomenonMarkers::add)
            }
            activePhenomenon?.let { event ->
                val progress = eventProgress()
                with(PhenomenaRenderer) {
                    if (render(event, progress, scene, projection, budget, palette, lowGpu)) {
                        onPhenomenonPainted?.invoke(event.id, progress)
                        staticMarker(event, scene, projection)?.let(phenomenonMarkers::add)
                    }
                }
            }
            phenomenaHitIndex?.rebuild(if (catalogueMode) emptyList() else phenomenonMarkers)
        }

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
                    shiftX = opticalShift.x, shiftY = opticalShift.y,
                    phenomenaStarIndices = projectedEventStars,
                )
            projection.clipPhenomenaTo(frameTopPx.toFloat(), size.height - frameBottomPx)
            onPhenomenaVisibility?.invoke(frameVisibility(projection))

            val selected = selectedAtomId()?.let { scene.starAtomIds.indexOf(it) } ?: -1
            val seconds = if (lowGpu) 0f else lightClock?.value ?: 0f
            // The projected disc moves as one hit-tested layer; compensate only the full sky
            // background so the outer star field stays put and reaches behind the lyrics/footer.
            translate(left = backgroundCompensationX, top = backgroundCompensationY) {
                drawUniverseBackground(
                    palette = palette,
                    backgroundBrush = backgroundBrush,
                    field = field,
                    hairline = hairline,
                    showCentre = scene.mode == UniverseSceneMode.OVERVIEW && selected < 0,
                )
                starlight.drawSky(this, skyCamera.sky, zoom, seconds)
                if (!lowGpu && scene.mode == UniverseSceneMode.OVERVIEW) {
                    drawCelestialMeridian(palette, yaw, pitch, seconds)
                }
            }
            translate(opticalShift.x, opticalShift.y) {
                if (catalogue != null) {
                    // The sky is a galaxy picker. Keep point evidence in the archive and in
                    // the matched flight, never paint another layer of full-sized atom discs.
                    drawTidalBridges(seconds, scene, projection, palette, relationStroke, lowGpu)
                    catalogue.draw(this, camera, projection, skyDepth.backToFront(projection.galaxyDepth), seconds)
                    // The old early return discarded even scheduled galaxy events.
                    drawPhenomena(projection, catalogueMode = true)
                    extinguishVisuals().forEach { visual -> drawExtinguish(visual, palette) }
                    return@translate
                }
                if (scene.localDisc) {
                    drawNeighbours(neighbours, camera, neighbourScratch, sprites, palette, opticalShift)
                    instrument?.invoke(this, camera, false)
                }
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
                if (scene.localDisc && scene.starAtomIds.isNotEmpty()) {
                    starlight.draw(this, camera, scene.galaxyExtent[0], seconds, opticalShift)
                    atmosphere?.draw(this, camera, scene.galaxyExtent[0], seconds, opticalShift)
                }
                drawGalaxies(
                    seconds = seconds,
                    phases = galaxyPhases,
                    clouds = clouds,
                    scene = scene,
                    projection = projection,
                    palette = palette,
                    sprites = sprites,
                    planes = planes,
                    discs = discs,
                    depthOrder = skyDepth.backToFront(projection.galaxyDepth),
                    occultation = occultation,
                    frontRail = frontRail,
                    hairline = hairline,
                    rim = rim,
                    penumbra = penumbra,
                    lowGpu = lowGpu,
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
                val cameraMoving = moving()
                if (scene.mode == UniverseSceneMode.FOCUSED) {
                    drawRelations(
                        scene = scene,
                        projection = projection,
                        palette = palette,
                        strokeWidth = relationStroke,
                        maxLines = budget.maxLines,
                        selectedStar = selected,
                        moving = cameraMoving,
                    )
                }
                // Memberships stay in the data and archive labels; a star occupies its primary position.
                if (galaxyPassage != null && galaxyPassage.incoming === scene && !lowGpu) {
                    galaxyPassage.forEachTrail { x0, y0, x1, y1, intensity ->
                        val a = Offset(x0, y0)
                        val b = Offset(x1, y1)
                        drawLine(palette.accent, a, b, 2.dp.toPx(), alpha = intensity * .16f)
                        drawLine(palette.ink, a, b, .65.dp.toPx(), alpha = intensity * .54f)
                    }
                }
                drawStars(
                    carriedStar = carriedStar, scene = scene,
                    projection = projection,
                    palette = palette,
                    sprites = sprites,
                    buckets = starBuckets,
                    selectedStar = selected,
                    maxVisibleStars = budget.maxVisibleStars,
                    maxHalos = budget.maxHalos,
                    phases = phases,
                    seconds = seconds,
                    zoom = zoom,
                    lowGpu = lowGpu,
                )
                if (scene.localDisc) instrument?.invoke(this, camera, true)
                drawPhenomena(projection, catalogueMode = false)
                extinguishVisuals().forEach { visual ->
                    drawExtinguish(visual, palette)
                }
            }
        }
    }

/** A measured aperture. The centre notch follows the optical centre, not the toolbar. */
private fun observationFrame(size: Size, inset: Float, top: Float, bottom: Float, horizon: Float): Path {
    val path = Path()
    if (bottom - top < inset * 3f || size.width < inset * 4f) return path
    for (side in -1..1 step 2) {
        val x = if (side < 0) inset else size.width - inset
        for (edge in -1..1 step 2) {
            val y = if (edge < 0) top else bottom
            path.moveTo(x - side * inset, y)
            path.lineTo(x, y)
            path.lineTo(x, y - edge * inset)
        }
        if (horizon > top + inset * 2 && horizon < bottom - inset * 2) {
            for (tick in -2..2) {
                val y = horizon + tick * inset * .5f
                path.moveTo(x, y)
                path.lineTo(x - side * inset * (if (tick == 0) .72f else .22f), y)
            }
        }
    }
    return path
}

// Other galaxies are distant lights from the actual overview. They never enter the atom hit index.
private fun DrawScope.drawNeighbours(
    neighbours: List<SkyNeighbour>,
    camera: UniverseCamera,
    scratch: ProjectionScratch,
    sprites: StarSprites,
    palette: UniverseRenderPalette,
    opticalShift: Offset,
) {
    for (other in neighbours) {
        UniverseProjection.projectPoint(
            other.x - camera.targetX * other.parentScale,
            other.y - camera.targetY * other.parentScale,
            other.z - camera.targetZ * other.parentScale,
            size.width, size.height, camera.yaw, camera.pitch,
            camera.zoom / other.parentMagnification, scratch, other.depthBias,
        )
        val x = scratch.x
        val y = scratch.y
        if (scratch.depthScale <= 0f || (x + opticalShift.x) !in 0f..size.width || (y + opticalShift.y) !in 0f..size.height) continue
        val point = Offset(x, y)
        val radius = (other.extent * size.minDimension * .15f * scratch.depthScale)
            .coerceIn(3.dp.toPx(), 30.dp.toPx())
        val side = (radius * 2f).roundToInt()
        val opacity = starDepthOpacity(scratch.depth)
        drawImage(
            image = sprites.get(other.color, 2),
            dstOffset = IntOffset((x - radius).roundToInt(), (y - radius).roundToInt()),
            dstSize = IntSize(side, side),
            alpha = (if (other.populated) .62f else .26f) * opacity
        )
        drawCircle(palette.steel, radius * .54f, point, alpha = .38f * opacity, style = Stroke(.5.dp.toPx()))
        if (other.populated) drawCircle(palette.ink, 1.1.dp.toPx(), point, alpha = .68f * opacity)
    }
}

private fun DrawScope.drawUniverseBackground(
    palette: UniverseRenderPalette,
    backgroundBrush: Brush,
    field: Path,
    hairline: Stroke,
    showCentre: Boolean,
) {
    drawRect(palette.base)
    drawCircle(backgroundBrush, radius = size.minDimension * .46f)
    drawPath(field, palette.steel.copy(alpha = .72f), style = hairline)
    if (!showCentre) return
    val tint = palette.ink.copy(alpha = .4f)
    for (sign in -1..1 step 2) {
        val inner = 5.dp.toPx() * sign
        val outer = 10.dp.toPx() * sign
        drawLine(tint, center + Offset(inner, 0f), center + Offset(outer, 0f), hairline.width)
        drawLine(tint, center + Offset(0f, inner), center + Offset(0f, outer), hairline.width)
    }
}

private fun DrawScope.drawGalaxies(
    seconds: Float,
    clouds: SpiralClouds,
    phases: FloatArray,
    scene: Scene,
    projection: ProjectionBuffer,
    palette: UniverseRenderPalette,
    sprites: StarSprites,
    planes: Array<Brush>,
    discs: Array<GalaxyPlane>,
    depthOrder: IntArray,
    occultation: Brush,
    frontRail: Path,
    hairline: Stroke,
    rim: Stroke,
    penumbra: Stroke,
    lowGpu: Boolean,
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
    depthOrder.forEach { galaxyIndex ->
        if (projection.galaxyVisible[galaxyIndex].toInt() == 0) return@forEach
        val flags = scene.galaxyFlags[galaxyIndex]
        val morphology = scene.galaxyMorphology[galaxyIndex]
        val baseTint = galaxyColor(scene.galaxyColorBuckets[galaxyIndex].toInt(), palette)
        val tint =
            when {
                flags and GalaxySceneFlags.DORMANT != 0 ->
                    lerp(baseTint, Color(0xFF8B7180), .46f)
                flags and GalaxySceneFlags.NEAR_FIELD != 0 ->
                    lerp(baseTint, palette.ink, .16f)
                flags and GalaxySceneFlags.FAR_FIELD != 0 ->
                    lerp(baseTint, palette.steel, .42f)
                else -> baseTint
            }
        val baseAlpha =
            when {
                flags and GalaxySceneFlags.FAR_FIELD != 0 -> .40f
                flags and GalaxySceneFlags.DORMANT != 0 -> .55f
                flags and GalaxySceneFlags.NEAR_FIELD != 0 -> 1f
                else -> .86f
            }
        val layerAlpha = baseAlpha * starDepthOpacity(projection.galaxyDepth[galaxyIndex])
        val extent = scene.galaxyExtent[galaxyIndex]
        val nucleus = Offset(projection.galaxyX[galaxyIndex], projection.galaxyY[galaxyIndex])
        val focused = scene.mode == UniverseSceneMode.FOCUSED
        val populated = scene.galaxyMemberCounts[galaxyIndex] != 0
        val luminous = !lowGpu && populated && flags and GalaxySceneFlags.DORMANT == 0 && seconds > 0f
        val phase = phases[galaxyIndex]
        val heartbeat = if (luminous) sin(seconds * (.73f + phase * .44f) + phase * 6.2831855f) else 0f
        val extentPx = size.minDimension * .43f * extent * zoom * projection.galaxyDepthScale[galaxyIndex]
        val glow = (extentPx * .32f).coerceIn(4.dp.toPx(), size.minDimension.coerceAtLeast(24.dp.toPx()) * .17f)
        var opening = 0f
        if (populated && !lowGpu) {
            // Project the normal of the same inclined plane used by the arms. A face-on disc
            // rounds out, an edge-on disc keeps a narrow luminous seam through the bulge.
            localToWorld(discs[galaxyIndex], 0f, 0f, 0f, 0f, 1f, 0f, worldScratch)
            val nx = worldScratch.x * cos(yaw) + worldScratch.z * sin(yaw)
            val z = -worldScratch.x * sin(yaw) + worldScratch.z * cos(yaw)
            val ny = worldScratch.y * cos(pitch) - z * sin(pitch)
            val nz = worldScratch.y * sin(pitch) + z * cos(pitch)
            val angle = atan2(-nx, ny) * (180f / PI.toFloat())
            val major = (extentPx * .94f).coerceIn(1f, size.minDimension.coerceAtLeast(1f))
            opening = abs(nz).coerceIn(.13f, 1f)
            val minor = major * opening
            if (!focused && major > 18.dp.toPx()) {
                // A galaxy eclipses the light behind its bulge, not the label or touch layer.
                withTransform({
                    translate(nucleus.x, nucleus.y)
                    rotate(angle, Offset.Zero)
                    scale(major * .68f, minor * .74f, Offset.Zero)
                }) {
                    drawCircle(occultation, 1f, Offset.Zero, alpha = layerAlpha * .79f)
                }
            }
            withTransform({
                translate(nucleus.x, nucleus.y)
                rotate(angle, Offset.Zero)
                scale(major, minor, Offset.Zero)
            }) {
                val opacity = if (scene.localDisc) {
                    .30f
                } else if (focused) {
                    .66f
                } else {
                    .56f
                }
                drawCircle(planes[galaxyIndex], 1f, Offset.Zero, alpha = layerAlpha * opacity)
            }
            val flare = glow * (1f + heartbeat * .11f)
            val spriteSize = (flare * 2f).roundToInt().coerceAtLeast(2)
            drawImage(
                image = sprites.get(scene.galaxyColorBuckets[galaxyIndex].toInt(), 2),
                dstOffset = IntOffset((nucleus.x - flare).roundToInt(), (nucleus.y - flare).roundToInt()),
                dstSize = IntSize(spriteSize, spriteSize),
                alpha = ((if (focused) .50f else .40f) + .10f * heartbeat) * layerAlpha,
            )
        }

        val drawSpiral =
            scene.mode == UniverseSceneMode.FOCUSED ||
                morphology == GalaxyMorphologyCode.SPIRAL ||
                morphology == GalaxyMorphologyCode.DWARF
        if (drawSpiral && populated) {
            for (arm in 0..1) {
                // A short crest travels on the *projected* arm. Fade it at both ends
                // so the wrap is invisible. Memory centres and hit testing stay untouched.
                val wave = if (luminous && extentPx > 24.dp.toPx()) {
                    ((seconds * (.092f + phase * .029f) + phase + arm * .46f) % 1f) * (ARM_STEPS + 20f)
                } else {
                    -1f
                }
                var previous = nucleus
                val path = armPaths[galaxyIndex * 2 + arm]
                path.reset()
                for (step in 0..ARM_STEPS) {
                    val localRadius = armRadius[step] * extent
                    val localX = armCos[arm][step] * localRadius
                    val localZ = armSin[arm][step] * localRadius
                    localToWorld(
                        discs[galaxyIndex],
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
                    val at = Offset(pointScratch.x, pointScratch.y)
                    if (step == 0) {
                        path.moveTo(at.x, at.y)
                    } else {
                        path.lineTo(at.x, at.y)
                        // The same projected tangent carries gas, an inner dust lane and
                        // a few warmer emission knots. Edge-on clouds flatten into a seam.
                        val armLight = baseAlpha * starDepthOpacity(pointScratch.depth)
                        if (!lowGpu && extentPx >= 32.dp.toPx() &&
                            step % (if (focused) 4 else 12) == 0 && step < ARM_STEPS
                        ) {
                            clouds.draw(
                                this, previous, at, nucleus, extentPx, opening, armLight,
                                step, arm, phase, if (luminous) seconds else 0f, focused,
                            )
                        }
                        // Tiny companion knots ride each arm's projected tangent and flatten with the disc.
                        if (luminous && extentPx > 34.dp.toPx() && step % (if (focused) 3 else 9) == 0) {
                            val seed = phase * 17f + step * 1.477f + arm * 2.87f
                            val pulse = .5f + .5f * sin(seconds * 1.4f - step * .18f + seed)
                            val tangent = at - previous
                            val side = Offset(-tangent.y, tangent.x) * (opening * sin(seed) * .92f)
                            val mote = at + side + tangent * (pulse - .5f)
                            val color = if (step % 2 == 0) tint else Color(0xFFFFDCC4)
                            drawCircle(color, (.54f + pulse * .44f).dp.toPx(), mote, alpha = .75f * armLight)
                            if (pulse > .64f) {
                                drawCircle(color, 3.6.dp.toPx(), mote, alpha = (pulse - .64f) * .4f * armLight)
                            }
                        }
                        val power = spiralLight(wave, step)
                        if (power > 0f) {
                            val light = armLight * power
                            drawLine(tint, previous, at, thinStroke * 5f, alpha = .11f * light, cap = StrokeCap.Round)
                            drawLine(
                                lerp(tint, palette.ink, .52f),
                                previous,
                                at,
                                thinStroke * 1.28f,
                                alpha = .46f * light,
                                cap = StrokeCap.Round
                            )
                        }
                    }
                    previous = at
                }
                val armAlpha =
                    when {
                        scene.mode == UniverseSceneMode.FOCUSED -> if (lowGpu) .15f else .045f
                        flags and GalaxySceneFlags.DORMANT != 0 -> .055f
                        morphology == GalaxyMorphologyCode.DWARF -> .10f
                        else -> .15f
                    } * layerAlpha
                if (focused && !lowGpu) {
                    drawPath(path, tint.copy(alpha = .057f * layerAlpha), style = penumbra)
                }
                drawPath(path, tint.copy(alpha = armAlpha), style = hairline)
            }
        }

        if (scene.mode == UniverseSceneMode.OVERVIEW && (!drawSpiral || !populated)) {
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
                    discs[galaxyIndex],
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
            frontRail.reset()
            var near = false
            for (step in 0..ARM_STEPS) {
                val angle = step.toFloat() / ARM_STEPS * PI.toFloat() * 2f
                localToWorld(
                    discs[galaxyIndex],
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
                val inFront = pointScratch.depth > projection.galaxyDepth[galaxyIndex] + extent * .18f
                if (inFront) {
                    if (near) {
                        frontRail.lineTo(
                            pointScratch.x,
                            pointScratch.y
                        )
                    } else {
                        frontRail.moveTo(pointScratch.x, pointScratch.y)
                    }
                }
                near = inFront
            }
            rail.close()
            if (!lowGpu && populated) drawPath(rail, tint.copy(alpha = .033f))
            val rimColor = if (scene.localDisc) palette.gold else tint
            drawPath(rail, rimColor.copy(alpha = if (scene.localDisc) .11f else .18f), style = hairline)
            if (!lowGpu && populated) drawPath(frontRail, tint.copy(alpha = .085f), style = penumbra)
            if (scene.localDisc) {
                drawPath(frontRail, rimColor.copy(alpha = .24f), style = hairline)
            } else {
                drawPath(frontRail, tint.copy(alpha = .47f), style = rim)
            }
        }

        val core = (glow * .115f).coerceIn(2.dp.toPx(), 6.dp.toPx())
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
            style = hairline,
        )
        if (populated) {
            drawCircle(lerp(tint, palette.ink, .72f), core * .60f, nucleus, alpha = coreAlpha)
        }
    }
}

private fun DrawScope.drawTidalBridges(
    seconds: Float,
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
        val opacity = (starDepthOpacity(projection.galaxyDepth[from]) +
            starDepthOpacity(projection.galaxyDepth[to])) * .5f
        val start = Offset(projection.galaxyX[from], projection.galaxyY[from])
        val end = Offset(projection.galaxyX[to], projection.galaxyY[to])
        if (!lowGpu) {
            drawLine(
                color = palette.accent.copy(alpha = (.012f + strength * .026f) * opacity),
                start = start,
                end = end,
                strokeWidth = strokeWidth * 4.2f,
            )
        }
        if (!lowGpu && seconds > 0f && (end - start).getDistance() > 32.dp.toPx()) {
            // Light breathes out from both ends of actual bridges. A one-way pulse
            // would imply a direction of recall that the relationship does not have.
            val cycle = (seconds * (.11f + .045f * strength) + bridgeIndex * .381966f) % 1f
            val glow = sin(PI.toFloat() * cycle).coerceIn(0f, 1f) * opacity
            val delta = (end - start) * .5f
            for (side in 0..1) {
                val origin = if (side == 0) start else end
                val span = if (side == 0) delta else -delta
                val head = origin + span * cycle
                val tail = origin + span * (cycle - .22f).coerceAtLeast(0f)
                drawLine(palette.accent, tail, head, strokeWidth * 3.4f, alpha = .15f * glow, cap = StrokeCap.Round)
                drawLine(palette.ink, tail, head, strokeWidth, alpha = .4f * glow, cap = StrokeCap.Round)
            }
        }
        drawLine(
            color = palette.ink2.copy(alpha = (.046f + strength * .082f) * opacity),
            start = start,
            end = end,
            strokeWidth = if (lowGpu) strokeWidth * .72f else strokeWidth,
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
        if (galaxy !in scene.galaxyColorBuckets.indices || scene.galaxyMemberCounts[galaxy] == 0) return@forEach
        val color = scene.galaxyColorBuckets[galaxy].toInt().coerceIn(0, GALAXY_COLOR_BUCKETS - 1)
        val sizeBucket = scene.dustSizeBuckets[index].toInt().coerceIn(0, SIZE_BUCKETS - 1)
        val band = projection.dustBand[index].toInt()
        buckets[(band * GALAXY_COLOR_BUCKETS + color) * SIZE_BUCKETS + sizeBucket]
            .add(projection.dustX[index], projection.dustY[index])
        acceptedDust += 1
    }
    buckets.forEachIndexed { index, bucket ->
        if (bucket.isEmpty()) return@forEachIndexed
        val band = index / SIZE_BUCKETS / GALAXY_COLOR_BUCKETS
        val colorBucket = index / SIZE_BUCKETS % GALAXY_COLOR_BUCKETS
        val sizeBucket = index % SIZE_BUCKETS
        drawPoints(
            points = bucket,
            pointMode = PointMode.Points,
            color = galaxyColor(colorBucket, palette).copy(
                alpha = (if (scene.localDisc) .18f + sizeBucket * .09f else .25f) * dustOpacity(band),
            ),
            strokeWidth = if (scene.localDisc) {
                (.48f + sizeBucket * .39f) * density
            } else {
                when (sizeBucket) {
                    2 -> 2.24.dp.toPx()
                    1 -> 1.52.dp.toPx()
                    else -> 0.96.dp.toPx()
                }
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
    selectedStar: Int,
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
        val selectedRelation = from == selectedStar || to == selectedStar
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

        val opacity = if (selectedRelation) 1f else
            (starDepthOpacity(projection.starDepth[from]) + starDepthOpacity(projection.starDepth[to])) * .5f
        drawLine(
            color = color.copy(alpha = alpha * opacity),
            start = Offset(projection.starX[from], projection.starY[from]),
            end = Offset(projection.starX[to], projection.starY[to]),
            strokeWidth = width,
        )
    }
}

private fun DrawScope.drawSecondaryMemberships(
    selectedStar: Int,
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
            color = palette.gold.copy(alpha = .34f * projection.starOpacity(star, selectedStar)),
            start = Offset(projection.starX[star], projection.starY[star]),
            end = Offset(projection.galaxyX[galaxy], projection.galaxyY[galaxy]),
            strokeWidth = strokeWidth * 0.82f,
        )
        drawnLines += 1
    }
}

private fun DrawScope.drawStars(
    carriedStar: Int,
    scene: Scene,
    projection: ProjectionBuffer,
    palette: UniverseRenderPalette,
    sprites: StarSprites,
    buckets: Array<ReusableOffsetBucket>,
    selectedStar: Int,
    maxVisibleStars: Int,
    maxHalos: Int,
    phases: FloatArray,
    seconds: Float,
    zoom: Float,
    lowGpu: Boolean,
) {
    buckets.forEach(ReusableOffsetBucket::clear)

    projection.forEachNearestStar(maxVisibleStars, selectedStar, carriedStar) { starIndex ->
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
        val depthAdjustedAlpha = scene.starAlpha[starIndex] * projection.starOpacity(starIndex, selectedStar)
        val alphaBucket = starAlphaBucket(depthAdjustedAlpha)
        buckets[(alphaBucket * COLOR_BUCKETS + colorIndex) * SIZE_BUCKETS + sizeBucket].add(
            projection.starX[starIndex],
            projection.starY[starIndex],
        )
    }

    buckets.forEachIndexed { index, bucket ->
        if (bucket.isEmpty()) return@forEachIndexed
        val alphaBucket = index / SIZE_BUCKETS / COLOR_BUCKETS
        val colorIndex = index / SIZE_BUCKETS % COLOR_BUCKETS
        val sizeBucket = index % SIZE_BUCKETS
        val color =
            if (colorIndex == ACCENT_COLOR_INDEX) palette.accent else galaxyColor(colorIndex, palette)
        drawPoints(
            points = bucket,
            pointMode = PointMode.Points,
            color = color.copy(alpha = starBucketOpacity(alphaBucket)),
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
        if (starIndex == carriedStar) return@forEach
        if (projection.starVisible[starIndex].toInt() == 0) return@forEach
        val center = Offset(projection.starX[starIndex], projection.starY[starIndex])
        val radius = projection.starRadius[starIndex].coerceAtLeast(.8f)
        val depthOpacity = projection.starOpacity(starIndex, selectedStar)
        if (scene.localDisc && scene.starAtomIds.size <= 40) {
            // Reserve full rings for metadata and selection.
            drawCircle(palette.ink, radius.coerceAtLeast(1.65.dp.toPx()), center,
                alpha = .86f * depthOpacity)
        }
        val flags = scene.starFlags[starIndex]
        val alpha = scene.starAlpha[starIndex].coerceIn(.10f, 1f)
        val lifecycle = scene.starLifecycle.getOrElse(starIndex) { StarLifecycleCode.ACTIVE }

        when (lifecycle) {
            StarLifecycleCode.COOLING -> {
                drawCircle(
                    color = P9_COOLING.copy(alpha = (.50f + alpha * .34f).coerceAtMost(.82f) * depthOpacity),
                    radius = radius * .86f,
                    center = center,
                )
            }
            StarLifecycleCode.DORMANT -> {
                drawCircle(
                    color = P9_DORMANT.copy(alpha = (.42f + alpha * .28f).coerceAtMost(.70f) * depthOpacity),
                    radius = radius * .74f,
                    center = center,
                )
            }
            StarLifecycleCode.WHITE_DWARF -> {
                drawCircle(
                    color = P9_WHITE_DWARF.copy(alpha = .94f * depthOpacity),
                    radius = radius * .78f,
                    center = center,
                )
                drawCircle(
                    color = Color.White.copy(alpha = .70f * depthOpacity),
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
                color = stampColor.copy(alpha = .72f * depthOpacity),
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
                        color = palette.ink.copy(alpha = .10f * depthOpacity),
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
                    color = palette.ink.copy(alpha = (if (lowGpu) .44f else .32f) * depthOpacity),
                    topLeft = Offset(center.x - ringRadius, center.y - ringHeight),
                    size = Size(ringRadius * 2f, ringHeight * 2f),
                    style = Stroke(if (lowGpu) .55.dp.toPx() else .72.dp.toPx()),
                )
            }
        }

        if (flags and SceneStarFlags.PINNED != 0) {
            drawCircle(
                color = palette.gold.copy(alpha = .74f * depthOpacity),
                radius = radius + 2.0.dp.toPx(),
                center = center,
                style = Stroke(.72.dp.toPx()),
            )
        }

        if (flags and SceneStarFlags.REVIEW_ONLY != 0) {
            drawCircle(
                color = palette.steel.copy(alpha = .52f * depthOpacity),
                radius = radius + 2.4.dp.toPx(),
                center = center,
                style = Stroke(.62.dp.toPx()),
            )
        }
    }

    scene.companionOwnerStar.indices.forEach { companionIndex ->
        val owner = scene.companionOwnerStar[companionIndex]
        if (
            owner == carriedStar || owner !in projection.starX.indices ||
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
            color = color.copy(alpha = .90f * projection.starOpacity(owner, selectedStar)),
            radius = (ownerRadius * .30f).coerceAtLeast(1.15.dp.toPx()),
            center = companionCenter,
        )

        if (owner == selectedStar) {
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
    // Reserve the budget for important stars before spending it on softer points.
    for (pass in 0..(if (lowGpu) 0 else 1)) {
        for (order in projection.starOrder.lastIndex downTo 0) {
            val starIndex = projection.starOrder[order]
            if (starIndex == carriedStar || projection.starVisible[starIndex].toInt() == 0) continue
            val selected = starIndex == selectedStar
            val special =
                selected ||
                    scene.starFlags[starIndex] and SceneStarFlags.CORE != 0 ||
                    scene.starFlags[starIndex] and SceneStarFlags.PINNED != 0 ||
                    scene.starFlags[starIndex] and SceneStarFlags.WHITE_DWARF != 0
            if (special != (pass == 0)) continue
            if (!selected && drawnHalos >= maxHalos) continue
            val opacity = projection.starOpacity(starIndex, selectedStar)
            val glowOpacity = opacity * opacity
            val radius = projection.starRadius[starIndex]
            val glowRatio = scene.starGlowRatio.getOrElse(starIndex) { 1f }.coerceIn(.8f, 2f)
            val sharpness = scene.starSharpness.getOrElse(starIndex) { 1f }.coerceIn(.3f, 1f)
            val pulse = if (lowGpu || selected) 1f else starPulse(seconds, phases[starIndex])
            val factor = (.76f + zoom * .34f).coerceIn(.72f, 1.62f) * (.83f + pulse * .17f)
            val halo =
                radius.coerceAtLeast(if (special) 1.6.dp.toPx() else 1.dp.toPx()) * factor *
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
            if (!selected && !lowGpu && special && pulse > .915f && seconds > 0f) {
                val point = Offset(projection.starX[starIndex], projection.starY[starIndex])
                val intensity = ((pulse - .915f) / .085f).coerceIn(0f, 1f)
                val spoke = min(halo * .78f, 12.dp.toPx()) * intensity
                val across = Offset(spoke, .15f * spoke)
                val up = Offset(-.09f * spoke, .6f * spoke)
                drawLine(palette.ink, point - across, point + across, .62.dp.toPx(), alpha = .63f * intensity * glowOpacity)
                drawLine(palette.ink, point - up, point + up, .52.dp.toPx(), alpha = .48f * intensity * glowOpacity)
            }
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
                (if (selected) {
                    .92f
                } else if (special) {
                    .86f
                } else {
                    .58f * scene.starAlpha[starIndex].coerceIn(.2f, 1f)
                }) *
                    pulse *
                    (.68f + sharpness * .32f) *
                    glowOpacity,
            )
            if (!selected) drawnHalos += 1
            if (selected) {
                val point = Offset(projection.starX[starIndex], projection.starY[starIndex])
                val arm = 4.dp.toPx()
                val gap = radius + 6.dp.toPx()
                for (x in -1..1 step 2) {
                    for (y in -1..1 step 2) {
                        val corner = point + Offset(x * gap, y * gap)
                        drawLine(palette.gold, corner, corner - Offset(x * arm, 0f), 1.25.dp.toPx())
                        drawLine(palette.gold, corner, corner - Offset(0f, y * arm), 1.25.dp.toPx())
                    }
                }
            }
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

internal fun galaxyColor(
    bucket: Int,
    palette: UniverseRenderPalette,
): Color =
    when (bucket) {
        0 -> Color(0xFF6F9CFF)
        1 -> Color(0xFF75B6D7)
        2 -> Color(0xFFA5B8E8)
        3 -> Color(0xFFC8AE6A)
        4 -> Color(0xFF586DE6)
        5 -> Color(0xFFB0A7D5)
        else -> palette.accent
    }

private fun localToWorld(
    plane: GalaxyPlane,
    originX: Float,
    originY: Float,
    originZ: Float,
    localX: Float,
    localY: Float,
    localZ: Float,
    out: WorldScratch,
) {
    out.x = originX + plane.x(localX, localY, localZ)
    out.y = originY + plane.y(localY, localZ)
    out.z = originZ + plane.z(localX, localY, localZ)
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
internal fun spiralLight(wave: Float, step: Int): Float {
    val behind = wave - step
    if (behind <= 0f || behind >= 20f) return 0f
    val t = if (behind <= 4f) behind * .25f else (20f - behind) * .0625f
    return t * t * (3f - 2f * t)
}

private const val ARM_STEPS = 96
private const val GALAXY_COLOR_BUCKETS = 6
private const val ACCENT_COLOR_INDEX = 6
private const val COLOR_BUCKETS = 7
private const val SIZE_BUCKETS = 3
private const val P9_RELATION_TOP_LIMIT = 40
private val P9_COOLING = Color(0xFFE0A05B)
private val P9_DORMANT = Color(0xFF8D3E43)
private val P9_WHITE_DWARF = Color(0xFFDDEBFF)

// Faint, continuous dust lanes. They never enter the projection or hit index.
private fun DrawScope.drawCelestialMeridian(palette: UniverseRenderPalette, yaw: Float, pitch: Float, seconds: Float) {
    val span = size.maxDimension * .70f
    val unit = size.minDimension
    rotate(-28f + sin(yaw) * 17f) {
        for (i in 0 until 340) {
            val phase = i * 2.39996f
            val u = sin(phase * .57f + yaw * .19f)
            val drift = sin(phase * 13.2f + seconds * .025f) * cos(phase * 3.1f)
            val motion = sin(u * 2.8f + pitch + phase * .003f)
            val at = center + Offset(span * u, unit * (motion * .11f + drift * .19f + cos(pitch) * .17f))
            val ink = when (i % 7) {
                0 -> palette.gold
                1, 2 -> palette.steel
                else -> palette.accent
            }
            val light = .17f + .09f * sin(seconds * 1.2f + phase)
            if (i % 29 == 0) {
                fourStar(at, (2.2f + light * 5f).dp.toPx(), ink, light * 1.65f)
            } else {
                drawCircle(ink, (.44f + .45f * cos(phase) * cos(phase)).dp.toPx(), at, alpha = light)
            }
        }
        for (ring in 0..2) {
            val radius = unit * (.64f + .017f * ring)
            val origin = center + Offset(0f, cos(pitch) * unit * .29f)
            drawArc(
                palette.steel,
                174f + sin(yaw) * 30f + ring * 5f,
                118f,
                false,
                origin - Offset(radius, radius),
                Size(radius * 2, radius * 2),
                alpha = .13f,
                style = Stroke(.52.dp.toPx())
            )
        }
    }
}
