package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Test

class HitIndexTest {
    @Test
    fun offAxisOrAmbiguousCoreCannotHijackZoom() {
        fun target(vararg x: Float): Int {
            val index = HitIndex()
            val frame = project(scene(floatArrayOf(), floatArrayOf(), floatArrayOf(), galaxyX = x))
            index.rebuild(480f, 480f, 48f, frame)
            return index.alignedGalaxy(9f)
        }
        assertEquals(-1, target(-.1f, .1f))
        assertEquals(1, target(-.1f, 0f))
        assertEquals(-1, target(-.01f, .01f))
        assertEquals(-1, target())
    }

    @Test
    fun denseDisplayHasFingerTargetsAndCoincidentStarsStayReachable() {
        val frame = project(scene(floatArrayOf(0f, 0f, 0.5f), FloatArray(3), FloatArray(3) { 2f }))
        val index = HitIndex()
        index.rebuild(480f, 480f, 144f, frame, minimumStarRadius = 72f)
        assertEquals(0, index.hitStar(240f, 300f))
        assertEquals(listOf(0, 1), index.overlappingStars(0, 33f))
        assertEquals(listOf(2), index.overlappingStars(2, 33f))
    }

    @Test
    fun neighboursKeepIdentityAndPerspectiveWithoutDuplicatingTheCentralGalaxy() {
        val field = scene(floatArrayOf(), floatArrayOf(), floatArrayOf(), floatArrayOf(-.5f, 0f, .25f))
        val distant = field.neighboursOf(1)
        assertEquals(listOf("g0", "g2"), distant.map { it.id })
        assertEquals(listOf(-.5f, .25f), distant.map { it.x })
    }

    @Test
    fun nearestStarWinsAcrossNeighbourCells() {
        val scene = scene(
            starX = floatArrayOf(-0.02f, 0.08f),
            starY = floatArrayOf(0f, 0f),
            radius = floatArrayOf(5f, 5f),
        )
        val projection = project(scene)
        val index = HitIndex()
        index.rebuild(480f, 480f, 48f, projection)

        val hit = index.hitStar(projection.starX[1] - 1f, projection.starY[1])
        assertEquals(1, hit)
    }

    @Test
    fun rightEdgeStarsUseActualViewportForCullingAndTaps() {
        val field = scene(floatArrayOf(1.28f), floatArrayOf(0f), floatArrayOf(2f))
        val frame = ProjectionBuffer()
        UniverseProjection.project(field, 480f, 480f, 0f, 0f, 1f, 0f, 0f, 0f, frame,
            shiftX = -40f, shiftY = -60f)
        check(frame.starX[0] > 480f)
        assertEquals(1, frame.starVisible[0].toInt())
        val hits = HitIndex()
        hits.rebuild(480f, 480f, 48f, frame, shiftX = -40f, shiftY = -60f)
        assertEquals(0, hits.hitStar(frame.starX[0] - 40f, frame.starY[0] - 60f))
    }

    @Test
    fun emptyCellReturnsNoHit() {
        val scene =
            scene(
                starX = floatArrayOf(0f),
                starY = floatArrayOf(0f),
                radius = floatArrayOf(4f),
            )
        val projection = project(scene)
        val index = HitIndex()
        index.rebuild(480f, 480f, 48f, projection)

        assertEquals(-1, index.hitStar(8f, 8f))
    }

    @Test
    fun overlappingStarsUseStableLowerIndexTieBreak() {
        val scene =
            scene(
                starX = floatArrayOf(0f, 0f),
                starY = floatArrayOf(0f, 0f),
                radius = floatArrayOf(4f, 4f),
            )
        val projection = project(scene)
        val index = HitIndex()
        index.rebuild(480f, 480f, 48f, projection)

        assertEquals(0, index.hitStar(240f, 240f))
    }

    @Test
    fun galaxyHitUsesNearestVisibleCore() {
        val scene =
            scene(
                starX = floatArrayOf(),
                starY = floatArrayOf(),
                radius = floatArrayOf(),
                galaxyX = floatArrayOf(-0.1f, 0.1f),
            )
        val projection = project(scene)
        val index = HitIndex()
        index.rebuild(480f, 480f, 48f, projection)

        assertEquals(1, index.hitGalaxy(projection.galaxyX[1], projection.galaxyY[1]))
    }

    @Test
    fun hitRadiusMatchesLegacyRule() {
        val index = HitIndex()
        assertEquals(18f, index.legacyHitRadius(2f), 0f)
        assertEquals(22f, index.legacyHitRadius(10f), 0f)
    }

    private fun project(scene: Scene): ProjectionBuffer =
        ProjectionBuffer().also {
            UniverseProjection.project(
                scene = scene,
                width = 480f,
                height = 480f,
                yaw = 0f,
                pitch = 0f,
                zoom = 1f,
                targetX = 0f,
                targetY = 0f,
                targetZ = 0f,
                out = it,
            )
        }

    private fun scene(
        starX: FloatArray,
        starY: FloatArray,
        radius: FloatArray,
        galaxyX: FloatArray = floatArrayOf(),
    ): Scene {
        val starCount = starX.size
        val galaxyCount = galaxyX.size
        return Scene(
            sourceVersion = 1L,
            viewport = UniverseViewport(480f, 480f),
            mode = UniverseSceneMode.OVERVIEW,
            focusedGalaxyId = null,
            galaxyIds = Array(galaxyCount) { "g$it" },
            galaxyNames = Array(galaxyCount) { "G$it" },
            galaxyWorldX = galaxyX,
            galaxyWorldY = FloatArray(galaxyCount),
            galaxyWorldZ = FloatArray(galaxyCount),
            galaxyExtent = FloatArray(galaxyCount) { 0.34f },
            galaxyColorBuckets = ByteArray(galaxyCount),
            galaxyMemberCounts = IntArray(galaxyCount),
            galaxyLabelIndices = IntArray(galaxyCount) { it },
            starAtomIds = Array(starCount) { "a$it" },
            starWorldX = starX,
            starWorldY = starY,
            starWorldZ = FloatArray(starCount),
            starBaseRadius = radius,
            starAlpha = FloatArray(starCount) { 1f },
            starColorBuckets = ByteArray(starCount),
            starFlags = IntArray(starCount),
            starGalaxyIndex = IntArray(starCount) { -1 },
            relationFromStar = IntArray(0),
            relationToStar = IntArray(0),
            secondaryMembershipStar = IntArray(0),
            secondaryMembershipGalaxy = IntArray(0),
            dustWorldX = FloatArray(0),
            dustWorldY = FloatArray(0),
            dustWorldZ = FloatArray(0),
            dustSizeBuckets = ByteArray(0),
            dustGalaxyIndex = IntArray(0),
        )
    }

    @Test
    fun nearestGalaxyUsesZoomCentroidInsteadOfFirstGalaxy() {
        val scene =
            Scene(
                sourceVersion = 1L,
                viewport = UniverseViewport(600f, 400f),
                mode = UniverseSceneMode.OVERVIEW,
                focusedGalaxyId = null,
                galaxyIds = arrayOf("left", "right"),
                galaxyNames = arrayOf("Left", "Right"),
                galaxyWorldX = floatArrayOf(-.55f, .55f),
                galaxyWorldY = floatArrayOf(0f, 0f),
                galaxyWorldZ = floatArrayOf(0f, 0f),
                galaxyExtent = floatArrayOf(.2f, .2f),
                galaxyColorBuckets = byteArrayOf(0, 1),
                galaxyMemberCounts = intArrayOf(0, 0),
                galaxyLabelIndices = intArrayOf(0, 1),
                starAtomIds = emptyArray(),
                starWorldX = floatArrayOf(),
                starWorldY = floatArrayOf(),
                starWorldZ = floatArrayOf(),
                starBaseRadius = floatArrayOf(),
                starAlpha = floatArrayOf(),
                starColorBuckets = byteArrayOf(),
                starFlags = intArrayOf(),
                starGalaxyIndex = intArrayOf(),
                relationFromStar = intArrayOf(),
                relationToStar = intArrayOf(),
                secondaryMembershipStar = intArrayOf(),
                secondaryMembershipGalaxy = intArrayOf(),
                dustWorldX = floatArrayOf(),
                dustWorldY = floatArrayOf(),
                dustWorldZ = floatArrayOf(),
                dustSizeBuckets = byteArrayOf(),
                dustGalaxyIndex = intArrayOf(),
            )
        val projection = ProjectionBuffer()
        UniverseProjection.project(
            scene = scene,
            width = 600f,
            height = 400f,
            yaw = 0f,
            pitch = 0f,
            zoom = 1f,
            targetX = 0f,
            targetY = 0f,
            targetZ = 0f,
            out = projection,
        )
        val index = HitIndex()
        index.rebuild(600f, 400f, 48f, projection)

        assertEquals(1, index.nearestGalaxy(projection.galaxyX[1], projection.galaxyY[1]))
        assertEquals(0, index.nearestGalaxy(projection.galaxyX[0], projection.galaxyY[0]))
    }
}
