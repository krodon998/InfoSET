package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

class StarAppearanceTest {
    @Test
    fun importanceUsesSqrtSizeAndPinnedAddsAVisibleTier() {
        val low = appearance(atom("low", importance = 0.25))
        val high = appearance(atom("high", importance = 1.0))
        val pinned = appearance(atom("pin", importance = 0.25, pinned = true))

        assertEquals((2.0 + 4.2 * sqrt(0.25)).toFloat(), low.size, 0.0001f)
        assertEquals((2.0 + 4.2 * sqrt(1.0)).toFloat(), high.size, 0.0001f)
        assertTrue(pinned.size > low.size)
        assertTrue(pinned.pinnedBorder)
    }

    @Test
    fun lowConfidenceSoftensCoreAndExpandsHalo() {
        val certain = appearance(atom("certain", confidence = 0.9))
        val uncertain = appearance(atom("uncertain", confidence = 0.2))

        assertTrue(uncertain.size < certain.size)
        assertTrue(uncertain.sharpness < certain.sharpness)
        assertTrue(uncertain.glowRatio > certain.glowRatio)
    }

    @Test
    fun markdownUsesStampShape() {
        val markdown = appearance(atom("md", sourceKind = "MARKDOWN"))
        assertEquals(StarShape.STAMP, markdown.shape)
        assertTrue(markdown.explanationFacts.any { "文档" in it })
    }

    @Test
    fun warmthUsesLastUseAndThirtyDayInjectedRecallFormula() {
        val now = 40L * DAY
        val lastUse = now - 14L * DAY
        val atom =
            atom("warm").copy(
                lastRecalledAt = lastUse,
                lastSurfacedAt = lastUse - DAY,
                createdAt = 0L,
            )

        val actual =
            starAppearance(
                atom = atom,
                recallCount30d = 15,
                sourceEdgeCount = 0,
                incomingRelationCount = 0,
                nowMillis = now,
            )
        val expected =
            0.6 * exp(-1.0) +
                0.4 * minOf(1.0, (ln(16.0) / ln(2.0)) / 4.0)

        assertEquals(expected.toFloat(), actual.warmth, 0.000001f)
    }

    @Test
    fun lifecycleCoolingDormantAndWhiteDwarfMatchP9Rules() {
        val active = appearance(atom("active", state = MemoryAtomState.ACTIVE))
        val cooling = appearance(atom("cool", state = MemoryAtomState.COOLING))
        val dormant = appearance(atom("dormant", state = MemoryAtomState.DORMANT))
        val dwarf =
            appearance(
                atom(
                    "dwarf",
                    state = MemoryAtomState.DORMANT,
                    importance = 0.8,
                )
            )

        assertEquals(StarLifecycleVisual.ACTIVE, active.lifecycle)
        assertEquals(StarLifecycleVisual.COOLING, cooling.lifecycle)
        assertEquals(StarLifecycleVisual.DORMANT, dormant.lifecycle)
        assertTrue(cooling.brightness < active.brightness)
        assertTrue(dormant.brightness < cooling.brightness)
        assertTrue(dwarf.whiteDwarf)
        assertEquals(StarLifecycleVisual.WHITE_DWARF, dwarf.lifecycle)
    }

    @Test
    fun accretionNeedsAtLeastFourEvidenceUnits() {
        val atom = atom("evidence")
        val three =
            starAppearance(atom, 0, 2, 1, NOW)
        val four =
            starAppearance(atom, 0, 2, 2, NOW)

        assertFalse(three.accretionDisk)
        assertTrue(four.accretionDisk)
        assertTrue(four.accretionThickness > 0f)
    }

    @Test
    fun activationIsCompletelyIgnored() {
        val base =
            atom(
                "same",
                importance = 0.8,
                confidence = 0.3,
                state = MemoryAtomState.COOLING,
                pinned = true,
                sourceKind = "MARKDOWN",
            )
        val zero =
            starAppearance(
                atom = base.copy(activation = 0.0),
                recallCount30d = 7,
                sourceEdgeCount = 3,
                incomingRelationCount = 2,
                nowMillis = NOW,
            )
        val one =
            starAppearance(
                atom = base.copy(activation = 1.0),
                recallCount30d = 7,
                sourceEdgeCount = 3,
                incomingRelationCount = 2,
                nowMillis = NOW,
            )

        assertEquals(zero, one)
    }

    @Test
    fun identicalInputIsDeterministic() {
        val atom = atom("stable", importance = 0.6, confidence = 0.5)
        assertEquals(appearance(atom), appearance(atom))
    }

    private fun appearance(atom: MemoryAtom) =
        starAppearance(
            atom = atom,
            recallCount30d = 0,
            sourceEdgeCount = 0,
            incomingRelationCount = 0,
            nowMillis = NOW,
        )

    private fun atom(
        id: String,
        importance: Double? = null,
        confidence: Double? = null,
        state: MemoryAtomState = MemoryAtomState.ACTIVE,
        pinned: Boolean = false,
        sourceKind: String? = null,
    ) =
        MemoryAtom(
            id = id,
            memoryId = "test:p9-appearance",
            statement = id,
            sourceKind = sourceKind,
            importance = importance,
            confidence = confidence,
            state = state,
            pinned = pinned,
            createdAt = 0L,
            updatedAt = 0L,
        )

    private companion object {
        const val DAY = 24L * 60L * 60L * 1000L
        const val NOW = 60L * DAY
    }
}
