package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Test

class HitIndexTest {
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
}
