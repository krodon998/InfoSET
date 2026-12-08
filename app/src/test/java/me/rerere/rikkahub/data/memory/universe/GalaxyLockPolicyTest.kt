package me.rerere.rikkahub.data.memory.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class GalaxyLockPolicyTest(private val case: Case) {
    enum class Outcome {
        ALLOW,
        NEEDS_USER,
        LOCKED_BY_USER,
        DENY,
    }

    data class Case(
        val label: String,
        val actor: UniverseActor,
        val operation: GalaxyOperation,
        val lockLevel: String,
        val expected: Outcome,
        val lockOwner: String? = null,
    ) {
        override fun toString(): String = label
    }

    @Test
    fun d13_lockMatrix() {
        val decision =
            GalaxyLockPolicy.check(
                actor = case.actor,
                op = case.operation,
                galaxy = galaxy(case.lockLevel, case.lockOwner),
            )
        assertEquals(case.label, case.expected, outcome(decision))
    }

    @Test
    fun d13_lockedMembershipBlocksAutoAssign() {
        if (case.label != cases.first().label) return
        val decision =
            GalaxyLockPolicy.check(
                actor = UniverseActor.Auto("assistant", "consolidation"),
                op = GalaxyOperation.ASSIGN,
                galaxy = galaxy("OPEN"),
                membership =
                    MemoryGalaxyMembershipEntity(
                        galaxyId = "g",
                        atomId = "a",
                        addedByActorId = "user:self",
                        createdAt = 1,
                        locked = true,
                    ),
            )
        assertTrue(decision is LockDecision.Deny)
    }

    @Test
    fun d20_reviewRejectsAireAndAutoWrites() {
        if (case.label != cases.first().label) return
        val review = galaxy("OPEN").copy(status = "REVIEW")
        assertTrue(
            GalaxyLockPolicy.check(
                UniverseActor.Aire("aire:test"),
                GalaxyOperation.RENAME,
                review,
            ) is LockDecision.Deny
        )
        assertTrue(
            GalaxyLockPolicy.check(
                UniverseActor.Auto("aire:test", "consolidation"),
                GalaxyOperation.ASSIGN,
                review,
            ) is LockDecision.Deny
        )
    }

    private fun outcome(value: LockDecision): Outcome =
        when (value) {
            LockDecision.Allow -> Outcome.ALLOW
            LockDecision.NeedsUserConfirmation -> Outcome.NEEDS_USER
            LockDecision.LockedByUser -> Outcome.LOCKED_BY_USER
            is LockDecision.Deny -> Outcome.DENY
        }

    companion object {
        private val user = UniverseActor.User
        private val aire = UniverseActor.Aire("aire:test")
        private val auto = UniverseActor.Auto("aire:test", "consolidation")

        val cases =
            listOf(
                Case("auto assign open", auto, GalaxyOperation.ASSIGN, "OPEN", Outcome.ALLOW),
                Case("auto assign confirm", auto, GalaxyOperation.ASSIGN, "CONFIRM", Outcome.ALLOW),
                Case("auto assign fixed", auto, GalaxyOperation.ASSIGN, "FIXED", Outcome.DENY, "aire:test"),
                Case("auto remove open", auto, GalaxyOperation.UNASSIGN, "OPEN", Outcome.DENY),
                Case("auto remove confirm", auto, GalaxyOperation.UNASSIGN, "CONFIRM", Outcome.DENY),
                Case("auto remove fixed", auto, GalaxyOperation.UNASSIGN, "FIXED", Outcome.DENY, "aire:test"),
                Case("analyzer proposal open", auto, GalaxyOperation.ANALYZE_PROPOSAL, "OPEN", Outcome.ALLOW),
                Case("analyzer proposal confirm", auto, GalaxyOperation.ANALYZE_PROPOSAL, "CONFIRM", Outcome.ALLOW),
                Case("analyzer proposal fixed", auto, GalaxyOperation.ANALYZE_PROPOSAL, "FIXED", Outcome.DENY, "aire:test"),
                Case("auto rename open", auto, GalaxyOperation.RENAME, "OPEN", Outcome.DENY),
                Case("auto rename confirm", auto, GalaxyOperation.RENAME, "CONFIRM", Outcome.DENY),
                Case("auto rename fixed", auto, GalaxyOperation.RENAME, "FIXED", Outcome.DENY, "aire:test"),
                Case("aire rename open", aire, GalaxyOperation.RENAME, "OPEN", Outcome.ALLOW),
                Case("aire rename confirm", aire, GalaxyOperation.RENAME, "CONFIRM", Outcome.ALLOW),
                Case("aire rename user fixed", aire, GalaxyOperation.RENAME, "FIXED", Outcome.LOCKED_BY_USER, "user:self"),
                Case("aire rename own fixed", aire, GalaxyOperation.RENAME, "FIXED", Outcome.ALLOW, "aire:test"),
                Case("aire rename other fixed", aire, GalaxyOperation.RENAME, "FIXED", Outcome.DENY, "aire:other"),
                Case("aire merge open", aire, GalaxyOperation.MERGE, "OPEN", Outcome.ALLOW),
                Case("aire merge confirm", aire, GalaxyOperation.MERGE, "CONFIRM", Outcome.NEEDS_USER),
                Case("aire merge user fixed", aire, GalaxyOperation.MERGE, "FIXED", Outcome.LOCKED_BY_USER, "user:self"),
                Case("aire merge own fixed", aire, GalaxyOperation.MERGE, "FIXED", Outcome.NEEDS_USER, "aire:test"),
                Case("aire merge other fixed", aire, GalaxyOperation.MERGE, "FIXED", Outcome.DENY, "aire:other"),
                Case("aire archive open", aire, GalaxyOperation.ARCHIVE, "OPEN", Outcome.ALLOW),
                Case("aire archive confirm", aire, GalaxyOperation.ARCHIVE, "CONFIRM", Outcome.NEEDS_USER),
                Case("aire archive user fixed", aire, GalaxyOperation.ARCHIVE, "FIXED", Outcome.LOCKED_BY_USER, "user:self"),
                Case("aire unlock user fixed", aire, GalaxyOperation.UNLOCK, "FIXED", Outcome.LOCKED_BY_USER, "user:self"),
                Case("aire unlock own fixed", aire, GalaxyOperation.UNLOCK, "FIXED", Outcome.ALLOW, "aire:test"),
                Case("user rename open", user, GalaxyOperation.RENAME, "OPEN", Outcome.ALLOW),
                Case("user merge confirm", user, GalaxyOperation.MERGE, "CONFIRM", Outcome.ALLOW),
                Case("user merge fixed", user, GalaxyOperation.MERGE, "FIXED", Outcome.ALLOW, "user:self"),
                Case("user unlock fixed", user, GalaxyOperation.UNLOCK, "FIXED", Outcome.ALLOW, "user:self"),
                Case("auto accept open", auto, GalaxyOperation.ACCEPT_PROPOSAL, "OPEN", Outcome.DENY),
                Case("auto accept confirm", auto, GalaxyOperation.ACCEPT_PROPOSAL, "CONFIRM", Outcome.DENY),
                Case("aire accept open", aire, GalaxyOperation.ACCEPT_PROPOSAL, "OPEN", Outcome.ALLOW),
                Case("aire accept confirm", aire, GalaxyOperation.ACCEPT_PROPOSAL, "CONFIRM", Outcome.NEEDS_USER),
                Case("user accept confirm", user, GalaxyOperation.ACCEPT_PROPOSAL, "CONFIRM", Outcome.ALLOW),
            )

        @JvmStatic
        @Parameterized.Parameters(name = "{index}: {0}")
        fun data(): Collection<Array<Any>> = cases.map { arrayOf(it) }

        private fun galaxy(lock: String, owner: String? = null) =
            MemoryGalaxyEntity(
                id = "g",
                memoryId = "m",
                name = "Galaxy",
                createdByActorId = "user:self",
                createdAt = 1,
                updatedAt = 1,
                status = "ACTIVE",
                lockLevel = lock,
                lockedByActorId = owner,
            )
    }
}
