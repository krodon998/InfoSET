package me.rerere.rikkahub.data.memory.universe

import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalaxyResolverTest {
    @Test
    fun mergedChainResolvesToFinalGalaxy() = runBlocking {
        val galaxies =
            mapOf(
                "a" to galaxy("a", status = "MERGED", redirect = "b"),
                "b" to galaxy("b", status = "MERGED", redirect = "c"),
                "c" to galaxy("c"),
            )
        val result = resolver(galaxies).resolve("m", "a") as GalaxyResolution.Resolved
        assertEquals("c", result.galaxy.id)
        assertEquals(listOf("a", "b", "c"), result.path)
        assertEquals("a", result.resolvedFrom)
    }

    @Test
    fun archivedResolvesToItself() = runBlocking {
        val result =
            resolver(mapOf("a" to galaxy("a", status = "ARCHIVED")))
                .resolve("m", "a") as GalaxyResolution.Resolved
        assertEquals("a", result.galaxy.id)
        assertEquals("ARCHIVED", result.galaxy.status)
    }

    @Test
    fun splitReturnsPersistedChildren() = runBlocking {
        val galaxies =
            mapOf(
                "s" to galaxy("s", status = "SPLIT"),
                "c2" to galaxy("c2"),
                "c1" to galaxy("c1"),
            )
        val lineage =
            mapOf(
                "s" to
                    listOf(
                        line("s", "c2"),
                        line("s", "c1"),
                    )
            )
        val result = resolver(galaxies, lineage).resolve("m", "s") as GalaxyResolution.Split
        assertEquals(listOf("c1", "c2"), result.children.map { it.id })
    }

    @Test
    fun redirectCycleFailsWithoutLooping() = runBlocking {
        val galaxies =
            mapOf(
                "a" to galaxy("a", status = "MERGED", redirect = "b"),
                "b" to galaxy("b", status = "MERGED", redirect = "a"),
            )
        val failure = runCatching { resolver(galaxies).resolve("m", "a") }.exceptionOrNull()
        assertTrue(failure is ResolutionCycle)
    }

    @Test
    fun crossLibraryRedirectIsRejected() = runBlocking {
        val galaxies =
            mapOf(
                "a" to galaxy("a", status = "MERGED", redirect = "b"),
                "b" to galaxy("b", memoryId = "other"),
            )
        val failure = runCatching { resolver(galaxies).resolve("m", "a") }.exceptionOrNull()
        assertTrue(failure is CrossLibrary)
    }

    @Test
    fun redirectDepthIsBoundedAtEightHops() = runBlocking {
        val galaxies =
            (0..9).associate { index ->
                val id = "g" + index
                id to
                    if (index < 9) {
                        galaxy(id, status = "MERGED", redirect = "g" + (index + 1))
                    } else {
                        galaxy(id)
                    }
            }
        val failure = runCatching { resolver(galaxies).resolve("m", "g0") }.exceptionOrNull()
        assertTrue(failure is ResolutionDepthExceeded)
    }

    private fun resolver(
        galaxies: Map<String, MemoryGalaxyEntity>,
        lineage: Map<String, List<MemoryGalaxyLineageEntity>> = emptyMap(),
    ) =
        GalaxyResolver(
            loadGalaxy = { galaxies[it] },
            loadLineage = { lineage[it].orEmpty() },
        )

    private fun galaxy(
        id: String,
        memoryId: String = "m",
        status: String = "ACTIVE",
        redirect: String? = null,
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = memoryId,
            name = id,
            createdByActorId = "test",
            createdAt = 1,
            updatedAt = 1,
            status = status,
            redirectToId = redirect,
        )

    private fun line(parent: String, child: String) =
        MemoryGalaxyLineageEntity(
            memoryId = "m",
            parentId = parent,
            childId = child,
            kind = "SPLIT",
            changeId = "change-" + child,
            createdAt = 1,
        )
}
