package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.PRIMARY_MEMORY_GALAXIES
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GalaxyIdentityColorTest {
    @Test fun allPersistedSeedAndCustomIdentitiesStayTheSameThroughOverviewAndFocus() {
        val colors = listOf(0xFF6F9CFF, 0xFFA5B8E8, 0xFFC8AE6A, 0xFFB0A7D5, 0xFF586DE6, 0xFF75B6D7).map(Long::toInt)
        val rows = PRIMARY_MEMORY_GALAXIES.mapIndexed { index, seed ->
            MemoryGalaxyEntity(id = "id-" + index, memoryId = "fixture", name = seed.name, colorKey = seed.colorKey,
                seedKey = seed.seedKey, createdByActorId = "synthetic", createdAt = index.toLong(), updatedAt = 1L,
                formHint = listOf("ring", "elliptical", "irregular", "spiral", "dwarf", "ring")[index])
        } + MemoryGalaxyEntity(id = "custom-identity", memoryId = "fixture", name = "custom", colorKey = null,
            createdByActorId = "synthetic", createdAt = 8L, updatedAt = 1L, formHint = "ring")
        val atoms = rows.mapIndexed { i, _ -> MemoryAtom(id = "atom-" + i, memoryId = "fixture", statement = "synthetic " + i, createdAt = 1L, updatedAt = 1L) }
        val links = rows.zip(atoms).map { (row, atom) -> MemoryGalaxyMembershipEntity(row.id, atom.id, "synthetic", 1L, "ANCHOR") }
        val snapshot = buildUniverseSnapshot(memoryId = "fixture", atoms = atoms, galaxies = rows, memberships = links, events = emptyList(), proposals = emptyList())
        val viewport = UniverseViewport(720f, 1560f)
        val all = SceneBuilder.build(snapshot, viewport, UniverseSceneMode.OVERVIEW, overviewInputs = OverviewSceneInputs(nowMillis = 2_000L))
        assertEquals(7, all.galaxyIds.size)
        assertEquals(6, colors.distinct().size)
        rows.forEachIndexed { i, row ->
            val id = row.id
            val index = all.galaxyIds.indexOf(id)
            val detail = SceneBuilder.build(snapshot, viewport, UniverseSceneMode.FOCUSED, id, focusedInputs = FocusedSceneInputs(nowMillis = 2_000L))
            val expected = galaxyIdentityColor(row.colorKey, id)
            if (i < 6) assertEquals(colors[i], expected.toArgb())
            assertEquals(all.galaxyColorBuckets[index], detail.galaxyColorBuckets.single())
            assertEquals(detail.galaxyColorBuckets.single(), detail.starColorBuckets.single())
            assertEquals(expected, galaxyColor(all.galaxyColorBuckets[index].toInt(), Color.Magenta))
            assertEquals(expected, catalogueBodyTint(expected, night = true))
            // Shared disc material, gas is the original identity, hot core and bright knots are not membership colors.
            val bands = FocusedGalaxyLight.lightBands(expected.toArgb())
            assertEquals(expected.toArgb() and 0xFFFFFF, bands[1] and 0xFFFFFF)
            assertEquals(0xFFF0CD, bands[0] and 0xFFFFFF)
            assertEquals(0xFFE1A4, bands[4] and 0xFFFFFF)
            assertNotEquals(Color.White, catalogueBodyTint(expected, false))
            assertEquals(1, detail.galaxyMemberCounts.single())
        }
        for ((a,b) in listOf("金" to "amber", "冰" to "cyan", "紫" to "purple", "银" to "silver", "蓝" to "blue", "钴蓝" to "COBALT")) {
            assertEquals(galaxyIdentityColor(a, "one"), galaxyIdentityColor(b, "two"))
        }
        assertEquals(galaxyIdentityColor(null, "custom-identity"), galaxyIdentityColor(null, "custom-identity"))
        assertEquals(Color.Magenta, galaxyColor(-1, Color.Magenta)) // drifting/importance semantics still separate
    }

    @Test fun distantOpticsDecimateTheSameDiscWithoutInventingAnEmptyRing() {
        val normalStride = catalogueDiscStride(false, 7)
        val smallStride = catalogueDiscStride(true, 7)
        assertTrue(smallStride > normalStride)
        assertTrue(catalogueDiscStride(false, 24) > normalStride)
        val core = FocusedGalaxyLight.discPopulation(0)
        assertSame(core, FocusedGalaxyLight.discPopulation(0))
        // The existing focus core persists in the far field; a RING morphology
        // metadata hint cannot make the visible record turn into an empty bowl.
        assertTrue((0 until core.size / 3 step normalStride).count { i ->
            core[i * 3] * core[i * 3] + core[i * 3 + 2] * core[i * 3 + 2] < .05f
        } > 400)
        assertTrue(FocusedGalaxyLight.discBands.sumOf { (FocusedGalaxyLight.discPopulation(it).size / 3 + normalStride - 1) / normalStride } in 3000..3600)
        assertTrue(FocusedGalaxyLight.discBands.sumOf { (FocusedGalaxyLight.discPopulation(it).size / 3 + smallStride - 1) / smallStride } < 750)
    }

    @Test fun overviewDiscPerspectiveIsTheSameWorldProjectionAtAnotherOriginAndScale() {
        val width = 720f; val height = 1560f; val zoom = .84f
        val body = ProjectionScratch(); val direct = ProjectionScratch(); val output = FloatArray(2)
        // Already in view coordinates: equivalence is exact for each camera pose,
        // because the renderer uses the same GalaxyPlane and yaw/pitch basis.
        for (depth in listOf(-.7f, .2f, .65f)) for (extent in listOf(.27f, .58f, 1.0f)) {
            UniverseProjection.projectPoint(.31f, -.45f, depth, width, height, 0f, 0f, zoom, body)
            val radius = extent * body.depthScale * width * .43f * zoom
            for (band in FocusedGalaxyLight.discBands) {
                val samples = FocusedGalaxyLight.discPopulation(band)
                for (i in samples.indices step 357) {
                    val x = samples[i]; val y = samples[i+1]; val z = samples[i+2]
                    assertTrue(catalogueProjectPoint(x, y, z, width/2, height/2, body.x, body.y,
                        radius, extent * body.depthScale / 2.75f, output, 0))
                    UniverseProjection.projectPoint(.31f + x*extent, -.45f + y*extent, depth+z*extent,
                        width, height, 0f, 0f, zoom, direct)
                    assertEquals(direct.x, output[0], .001f)
                    assertEquals(direct.y, output[1], .001f)
                }
            }
        }
    }
}
