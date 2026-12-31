package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import kotlin.math.hypot

class GalaxyLayoutCacheTest {
    private val root = Files.createTempDirectory("p8-layout").toFile()

    @After
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun deletingCacheAndRebuildingSameFactsIsExactlyDeterministic() {
        val requests = listOf(stable("a"), stable("b"), stable("c"))
        val cache = GalaxyLayoutCache.forMemory(root, "memory-1")

        val first = cache.resolve(requests)
        cache.clear()
        val rebuilt = cache.resolve(requests.reversed())

        assertEquals(first, rebuilt)
    }

    @Test
    fun addingGalaxyDoesNotMoveExistingCoordinates() {
        val cache = GalaxyLayoutCache.forMemory(root, "memory-2")
        val original = cache.resolve(listOf(stable("a"), stable("b"), stable("c")))
        val next = cache.resolve(listOf(stable("a"), stable("b"), stable("c"), stable("d")))

        original.forEach { (id, point) ->
            val moved = distance(point, checkNotNull(next[id]))
            assertTrue(moved <= 0.000001f)
        }
    }

    @Test
    fun birthAndSpinOffStayNearTheirLineageAndMergeKeepsTargetPosition() {
        val cache = GalaxyLayoutCache.forMemory(root, "memory-3")
        val base = cache.resolve(listOf(stable("a"), stable("b")))
        val centroid =
            GalaxyLayoutPoint(
                x = (checkNotNull(base["a"]).x + checkNotNull(base["b"]).x) / 2f,
                y = (checkNotNull(base["a"]).y + checkNotNull(base["b"]).y) / 2f,
            )

        val next =
            cache.resolve(
                listOf(
                    stable("a"),
                    stable("b"),
                    GalaxyLayoutRequest(
                        galaxyId = "birth",
                        kind = GalaxyPlacementKind.BIRTH,
                        sourceGalaxyIds = listOf("a", "b"),
                    ),
                    GalaxyLayoutRequest(
                        galaxyId = "child",
                        kind = GalaxyPlacementKind.SPIN_OFF,
                        parentGalaxyId = "a",
                    ),
                    GalaxyLayoutRequest(
                        galaxyId = "merge-result",
                        kind = GalaxyPlacementKind.MERGE,
                        mergeTargetGalaxyId = "b",
                    ),
                ),
            )

        assertTrue(distance(centroid, checkNotNull(next["birth"])) <= 0.071f)
        assertTrue(distance(checkNotNull(base["a"]), checkNotNull(next["child"])) <= 0.101f)
        assertEquals(base["b"], next["merge-result"])
    }

    @Test
    fun couplingPullMovesPairCloserByAtMostFivePercentPerUpdate() {
        val cache = GalaxyLayoutCache.forMemory(root, "memory-4")
        val requests = listOf(stable("a"), stable("b"))
        val initial = cache.resolve(requests)
        val before = distance(checkNotNull(initial["a"]), checkNotNull(initial["b"]))
        val bridge =
            TidalBridgeCandidate(
                galaxyA = "a",
                galaxyB = "b",
                sharedAtomIds = listOf("shared"),
                relationEndpointAtomIds = listOf("a1", "b1"),
                crossRelationCount = 2,
                strength = 1.0,
            )

        val pulled =
            cache.resolve(
                requests = requests,
                couplings = listOf(bridge),
                couplingRevision = 1L,
            )
        val after = distance(checkNotNull(pulled["a"]), checkNotNull(pulled["b"]))
        val rebuiltSameRevision =
            cache.resolve(
                requests = requests,
                couplings = listOf(bridge),
                couplingRevision = 1L,
            )

        assertTrue(after < before)
        assertTrue((before - after) / before <= 0.050001f)
        assertEquals(pulled, rebuiltSameRevision)
    }

    @Test
    fun cacheUsesRequiredMemoryUniversePath() {
        val cache = GalaxyLayoutCache.forMemory(root, "abc")
        cache.resolve(listOf(stable("a")))

        assertTrue(root.resolve("memory-universe/layout-abc.json").isFile)
    }

    private fun stable(id: String) = GalaxyLayoutRequest(galaxyId = id)

    private fun distance(
        a: GalaxyLayoutPoint,
        b: GalaxyLayoutPoint,
    ): Float = hypot(a.x - b.x, a.y - b.y)
}
