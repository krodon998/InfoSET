package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalaxyDiskLayoutTest {
    @Test
    fun radialKeyUsesEightyPercentCoreAndTwentyPercentTimeRank() {
        val atoms = listOf(atom("old", 10L), atom("middle", 20L), atom("new", 30L))
        val layout =
            GalaxyDiskLayout.layout(
                atoms,
                mapOf("old" to 0.25, "middle" to 0.50, "new" to 0.75),
            )

        val old = layout.byAtomId.getValue("old")
        val middle = layout.byAtomId.getValue("middle")
        val newer = layout.byAtomId.getValue("new")

        assertEquals(0.8 * 0.75 + 0.2 * 0.0, old.radialKey, 0.000001)
        assertEquals(0.8 * 0.50 + 0.2 * 0.5, middle.radialKey, 0.000001)
        assertEquals(0.8 * 0.25 + 0.2 * 1.0, newer.radialKey, 0.000001)
        assertTrue(newer.radialPercentile < old.radialPercentile)
    }

    @Test
    fun bulgeThresholdAndOverflowLimitAreExact() {
        val atoms = (0 until 30).map { atom("a%02d".format(it), it.toLong()) }
        val scores = atoms.associate { it.id to 0.9 }

        val layout = GalaxyDiskLayout.layout(atoms, scores)

        assertEquals(24, layout.placements.count { it.inBulge })
        assertEquals(6, layout.placements.count { !it.inBulge })
        assertTrue(layout.placements.filter { it.inBulge }.all { it.coreScore >= 0.6 })
    }

    @Test
    fun earliestLowCoreStaysOutWhileNewPinnedHighCoreEntersBulge() {
        val oldLow =
            atom(
                id = "old-low",
                occurredAt = 1L,
                importance = 0.0,
                stability = 0.0,
            )
        val newHigh =
            atom(
                id = "new-high",
                occurredAt = 100L,
                pinned = true,
                importance = 1.0,
                stability = 1.0,
                relations = listOf("support"),
            )
        val support =
            atom(
                id = "support",
                occurredAt = 50L,
                relations = listOf("new-high"),
            )
        val core =
            calculateGalaxyCoreScores(
                galaxyMembers = listOf(oldLow, newHigh, support),
                sourceEdgeCounts = mapOf("new-high" to 8),
            ).mapValues { it.value.score }

        val layout = GalaxyDiskLayout.layout(listOf(oldLow, newHigh, support), core)

        assertFalse(layout.byAtomId.getValue("old-low").inBulge)
        assertTrue(layout.byAtomId.getValue("new-high").inBulge)
        assertEquals("new-high", layout.nucleusAtomId)
    }

    @Test
    fun nucleusUsesHighestCoreThenEarlierVisualTimeThenStableId() {
        val later = atom("later", occurredAt = 20L)
        val earlierB = atom("b", occurredAt = 10L)
        val earlierA = atom("a", occurredAt = 10L)

        val first =
            GalaxyDiskLayout.layout(
                listOf(later, earlierB, earlierA),
                mapOf("later" to 0.8, "b" to 0.8, "a" to 0.8),
            )
        assertEquals("a", first.nucleusAtomId)

        val fallback =
            GalaxyDiskLayout.layout(
                listOf(
                    atom("created-late", occurredAt = null, importedAt = null, createdAt = 50L),
                    atom("imported-early", occurredAt = null, importedAt = 5L, createdAt = 100L),
                ),
                mapOf("created-late" to 0.9, "imported-early" to 0.9),
            )
        assertEquals("imported-early", fallback.nucleusAtomId)
    }

    @Test
    fun timePhaseIsBoundedToPlusMinusPointTwentyFourAndArmsAlternate() {
        val atoms = listOf(atom("a", 1L), atom("b", 2L), atom("c", 3L), atom("d", 4L))
        val scores = atoms.associate { it.id to 0.4 }

        val layout = GalaxyDiskLayout.layout(atoms, scores)
        val byTime = atoms.sortedBy { it.occurredAt }.map { layout.byAtomId.getValue(it.id) }

        assertEquals(-0.24f, byTime.first().timePhaseOffset, 0.000001f)
        assertEquals(0.24f, byTime.last().timePhaseOffset, 0.000001f)
        assertTrue(byTime.all { it.timePhaseOffset in -0.24f..0.24f })
        assertEquals(listOf(0, 1, 0, 1), byTime.map { it.armIndex })
    }

    @Test
    fun onlyOccurredAtChangeMovesTimeTermsNotBulgeClassification() {
        val original =
            listOf(
                atom("a", 10L),
                atom("b", 20L),
                atom("c", 30L),
            )
        val scores = mapOf("a" to 0.61, "b" to 0.59, "c" to 0.8)
        val before = GalaxyDiskLayout.layout(original, scores)
        val changed =
            original.map {
                if (it.id == "a") it.copy(occurredAt = 1000L) else it
            }
        val after = GalaxyDiskLayout.layout(changed, scores)

        assertEquals(
            before.placements.associate { it.atomId to it.inBulge },
            after.placements.associate { it.atomId to it.inBulge },
        )
        assertNotEquals(
            before.byAtomId.getValue("a").radialKey,
            after.byAtomId.getValue("a").radialKey,
        )
        assertNotEquals(
            before.byAtomId.getValue("a").timePhaseOffset,
            after.byAtomId.getValue("a").timePhaseOffset,
        )
    }

    @Test
    fun sameFactsProduceIdenticalLayoutRegardlessOfInputOrder() {
        val atoms = listOf(atom("a", 1L), atom("b", 2L), atom("c", 3L))
        val scores = mapOf("a" to 0.2, "b" to 0.7, "c" to 0.9)

        val first = GalaxyDiskLayout.layout(atoms, scores)
        val second = GalaxyDiskLayout.layout(atoms.reversed(), scores)

        assertEquals(first, second)
    }

    private fun atom(
        id: String,
        occurredAt: Long?,
        importedAt: Long? = null,
        createdAt: Long = occurredAt ?: importedAt ?: 1L,
        pinned: Boolean = false,
        importance: Double? = null,
        stability: Double? = null,
        relations: List<String> = emptyList(),
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = id,
            occurredAt = occurredAt,
            importedAt = importedAt,
            importance = importance,
            stability = stability,
            relations = relations,
            pinned = pinned,
            createdAt = createdAt,
            updatedAt = createdAt,
        )

    private companion object {
        const val LIBRARY = "test:p9-layout"
    }
}
