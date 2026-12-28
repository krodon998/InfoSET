package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.rikkahub.data.repository.CrossGalaxyDecisionGroup
import me.rerere.rikkahub.data.repository.CrossGalaxyDecisionPlan
import org.junit.Assert.*
import org.junit.Test

class CrossGalaxyDecisionGateTest {
    @Test fun onlyVerifiedZeroCandidateScanContinuesOriginalDecisionWithoutAnExtraPrompt() {
        assertTrue(canProceedWithoutCrossCandidates(CrossGalaxyDecisionPlan(completedGalaxies = 7)))
        assertFalse(canProceedWithoutCrossCandidates(CrossGalaxyDecisionPlan(valid = false)))
        assertFalse(canProceedWithoutCrossCandidates(CrossGalaxyDecisionPlan(completedGalaxies = 1, incompleteGalaxies = 6)))
        assertFalse(canProceedWithoutCrossCandidates(CrossGalaxyDecisionPlan(excludedAtoms = 12)))
        assertFalse(canProceedWithoutCrossCandidates(CrossGalaxyDecisionPlan(unavailableReports = 1)))
        assertFalse(canProceedWithoutCrossCandidates(CrossGalaxyDecisionPlan(candidatePairs = 2)))
        val group = CrossGalaxyDecisionGroup("g", setOf("a", "b"), "甲 × 乙", setOf("1", "2"))
        assertFalse(canProceedWithoutCrossCandidates(CrossGalaxyDecisionPlan(groups = listOf(group))))
    }
}
