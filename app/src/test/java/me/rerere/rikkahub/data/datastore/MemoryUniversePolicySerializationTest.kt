package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalyzerParams
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryUniversePolicySerializationTest {
    @Test
    fun defaultsMatchP5PolicyContract() {
        val policy = MemoryUniversePolicy()
        assertEquals(UniverseAutoMode.SUGGEST, policy.autoMode)
        assertEquals(null, policy.calibrationUntil)
        assertEquals(30, policy.manualHoldDays)
        assertEquals(21, policy.proposalTtlDays)
        assertEquals(60, policy.rejectionCooldownDays)
        assertTrue(policy.eventsEnabled)
        assertEquals(AmbientMotion.AUTO, policy.ambientMotion)

        val analyzer = policy.analyzer
        assertEquals(5, analyzer.birth.minSubstantiveSize)
        assertEquals(0.45, analyzer.birth.minCohesion, 0.0)
        assertEquals(3, analyzer.birth.minDistinctDays)
        assertEquals(2, analyzer.birth.minDistinctSources)
        assertEquals(3, analyzer.birth.persistenceRuns)
        assertEquals(7, analyzer.birth.minSpanDays)
        assertEquals(0.5, analyzer.birth.maxOverlap, 0.0)
        assertEquals(1.0, analyzer.capture.minAffinity, 0.0)
        assertEquals(1.5, analyzer.capture.ratio, 0.0)
        assertEquals(0.6, analyzer.merge.minOverlap, 0.0)
        assertEquals(0.5, analyzer.merge.minCross, 0.0)
        assertEquals(3, analyzer.merge.persistenceRuns)
        assertEquals(40, analyzer.split.minSize)
        assertEquals(0.30, analyzer.split.maxCohesion, 0.0)
        assertEquals(0.15, analyzer.hysteresisCohesionGap, 0.0)
        assertEquals(12, analyzer.maxNeighborsPerAtom)
        assertEquals(20, analyzer.maxLabelPropagationRounds)
        assertEquals(0.15, analyzer.labelStickiness, 0.0)
        assertEquals(180, analyzer.coRecallWindowDays)
        assertTrue(analyzer.embeddingEnabled)
        assertEquals(0.82, analyzer.followAtomMinSimilarity, 0.0)
    }

    @Test
    fun settingsPolicyRoundTrips() {
        val original = Settings(
            memoryUniversePolicies = mapOf(
                "test:library" to MemoryUniversePolicy(
                    autoMode = UniverseAutoMode.OFF,
                    calibrationUntil = 1234L,
                    analyzer = UniverseAnalyzerParams(labelStickiness = 0.2),
                )
            )
        )
        val json = JsonInstant.encodeToString(original)
        val decoded = JsonInstant.decodeFromString<Settings>(json)
        assertEquals(original.memoryUniversePolicies, decoded.memoryUniversePolicies)
    }

    @Test
    fun unknownFutureAutoModeFallsBackToSuggest() {
        val decoded = JsonInstant.decodeFromString<MemoryUniversePolicy>(
            """{"autoMode":"FUTURE_AUTO"}"""
        )
        assertEquals(UniverseAutoMode.SUGGEST, decoded.autoMode)
    }

    @Test
    fun universeAutoModeHasExactlyTwoValues() {
        assertEquals(listOf("OFF", "SUGGEST"), UniverseAutoMode.entries.map { it.name })
    }
}
