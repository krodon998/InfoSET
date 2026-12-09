package me.rerere.rikkahub.data.memory.universe.analyzer

import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.UniverseAutoMode
import me.rerere.rikkahub.data.datastore.ensureMemoryUniversePolicy
import me.rerere.rikkahub.data.memory.universe.GalaxyLockPolicy
import me.rerere.rikkahub.data.memory.universe.GalaxyOperation
import me.rerere.rikkahub.data.memory.universe.LockDecision
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class UniverseAnalysisBoundaryTest {
    @Test
    fun calibrationBootstrapIsOneShotAndNeverChangesAutoMode() {
        val now = 1_700_000_000_000L
        val first = Settings().ensureMemoryUniversePolicy("test:library", now)
        val policy = first.memoryUniversePolicies.getValue("test:library")
        assertEquals(UniverseAutoMode.SUGGEST, policy.autoMode)
        assertEquals(now + 14L * DAY_MS, policy.calibrationUntil)

        val existing =
            Settings(
                memoryUniversePolicies =
                    mapOf(
                        "test:library" to
                            MemoryUniversePolicy(
                                autoMode = UniverseAutoMode.OFF,
                                calibrationUntil = 1234L,
                            )
                    )
            )
        val after = existing.ensureMemoryUniversePolicy("test:library", now + 100L * DAY_MS)
        assertSame(existing, after)
        assertEquals(UniverseAutoMode.OFF, after.memoryUniversePolicies.getValue("test:library").autoMode)
        assertEquals(1234L, after.memoryUniversePolicies.getValue("test:library").calibrationUntil)
    }

    @Test
    fun runnerDependencyGraphHasNoStructuralServiceCapability() {
        val constructors = UniverseAnalysisRunner::class.java.declaredConstructors.toList()
        assertTrue(constructors.isNotEmpty())
        constructors.forEach { constructor ->
            val types = constructor.parameterTypes.map { it.name }
            assertFalse(types.any { it == MemoryGalaxyService::class.java.name })
            assertFalse(types.any { it.contains("MemoryGalaxyService") })
        }
    }

    @Test
    fun autoActorIsDeniedForProposalAcceptanceByLockPolicy() {
        val galaxy =
            MemoryGalaxyEntity(
                id = "g",
                memoryId = "test:library",
                name = "Galaxy",
                createdByActorId = "user:self",
                createdAt = 1L,
                updatedAt = 1L,
                status = "ACTIVE",
                lockLevel = "OPEN",
            )
        val decision =
            GalaxyLockPolicy.check(
                actor = UniverseActor.Auto("aire", "analyzer"),
                op = GalaxyOperation.ACCEPT_PROPOSAL,
                galaxy = galaxy,
            )
        assertTrue(decision is LockDecision.Deny)
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
