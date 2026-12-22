package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RecallPolicyTest {
    @Test fun legacyPoliciesEnableLedgersWithoutChangingOtherSourcesOrLimits() {
        val old = Json.decodeFromString<RecallPolicy>(
            """{"current":{"topK":4,"threshold":0.3,"tokenBudget":321,"includeArchive":false,
                "includeAtoms":false,"includeSegments":false,"evidencePreference":"RAW",
                "weights":{"chronology":0.7}},"previous":{"includeAtoms":false},"revision":"legacy"}"""
        )
        assertEquals(
            RecallPreferences(
                topK = 4, threshold = 0.3, tokenBudget = 321, includeArchive = false, includeAtoms = false,
                includeSegments = false, evidencePreference = EvidencePreference.RAW,
                weights = RecallWeights(chronology = 0.7), includeGalaxyLedgers = true,
            ),
            old.current,
        )
        assertTrue(old.undo("legacy").current.includeGalaxyLedgers)
        assertTrue(RecallPolicy().current.includeGalaxyLedgers)
    }

    @Test fun ledgerToggleRoundTripsAndUndoesIndependently() {
        val policy = RecallPolicy(RecallPreferences(includeAtoms = false, includeArchive = false))
        val disabled = policy.change(policy.revision, policy.current.copy(includeGalaxyLedgers = false))
        val saved = Json.decodeFromString<RecallPolicy>(Json.encodeToString(RecallPolicy.serializer(), disabled))
        assertEquals(disabled, saved)
        assertFalse(saved.current.includeGalaxyLedgers)
        assertEquals(policy.current, saved.previous)
        assertNotEquals(policy.revision, saved.revision)
        assertSame(saved, saved.change(saved.revision, saved.current))
        assertTrue(runCatching { saved.undo(policy.revision) }.exceptionOrNull() is IllegalStateException)
        val restored = saved.undo(saved.revision)
        assertEquals(policy.current, restored.current)
        assertNull(restored.previous)
        assertNotEquals(saved.revision, restored.revision)
    }
}
