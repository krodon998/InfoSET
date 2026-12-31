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
    enum class Outcome { ALLOW, NEEDS_USER, LOCKED_BY_USER, DENY }

    data class Case(
        val actor: UniverseActor,
        val operation: GalaxyOperation,
        val level: String,
        val owner: String?,
        val expected: Outcome,
        val status: String = "ACTIVE",
    )

    @Test
    fun d13_policyMatrix() {
        val galaxy = galaxy(case.level, case.owner).copy(status = case.status)
        val decision = GalaxyLockPolicy.check(case.actor, case.operation, galaxy)
        val actual =
            when (decision) {
                LockDecision.Allow -> Outcome.ALLOW
                LockDecision.NeedsUserConfirmation -> Outcome.NEEDS_USER
                LockDecision.LockedByUser -> Outcome.LOCKED_BY_USER
                is LockDecision.Deny -> Outcome.DENY
            }
        assertEquals(case.toString(), case.expected, actual)
    }

    companion object {
        private val user = UniverseActor.User
        private val aire = UniverseActor.Aire("aire:test")
        private val auto = UniverseActor.Auto("aire:test", "consolidation")
        private val direct =
            listOf(
                GalaxyOperation.RENAME,
                GalaxyOperation.DESCRIBE,
                GalaxyOperation.SET_VISUAL,
                GalaxyOperation.RESTORE,
                GalaxyOperation.ASSIGN,
                GalaxyOperation.UNASSIGN,
                GalaxyOperation.SET_MEMBERSHIPS,
                GalaxyOperation.SET_ANCHOR,
                GalaxyOperation.LOCK,
                GalaxyOperation.UNLOCK,
            )
        private val structural =
            listOf(
                GalaxyOperation.ARCHIVE,
                GalaxyOperation.MERGE,
                GalaxyOperation.SPLIT,
                GalaxyOperation.ACCEPT_PROPOSAL,
            )
        private val humanOperations =
            direct + structural + listOf(GalaxyOperation.CREATE, GalaxyOperation.REJECT_PROPOSAL)

        @JvmStatic
        @Parameterized.Parameters(name = "{index}: {0}")
        fun data(): Collection<Array<Any>> {
            val cases = mutableListOf<Case>()
            for (level in listOf("OPEN", "CONFIRM", "FIXED")) {
                val owners = if (level == "FIXED") listOf(user.id, aire.id, "aire:other") else listOf(null)
                for (owner in owners) {
                    for (op in humanOperations) {
                        cases += Case(user, op, level, owner, Outcome.ALLOW)
                        val expected =
                            when {
                                op == GalaxyOperation.ASSIGN && level != "FIXED" -> Outcome.ALLOW
                                else -> Outcome.DENY
                            }
                        cases += Case(auto, op, level, owner, expected)
                    }
                    for (op in direct) {
                        val expected =
                            when {
                                level != "FIXED" -> Outcome.ALLOW
                                owner == user.id -> Outcome.LOCKED_BY_USER
                                owner == aire.id -> Outcome.ALLOW
                                else -> Outcome.DENY
                            }
                        cases += Case(aire, op, level, owner, expected)
                    }
                    for (op in structural) {
                        val expected =
                            when {
                                level == "OPEN" -> Outcome.ALLOW
                                level == "CONFIRM" -> Outcome.NEEDS_USER
                                owner == user.id -> Outcome.LOCKED_BY_USER
                                owner == aire.id -> Outcome.NEEDS_USER
                                else -> Outcome.DENY
                            }
                        cases += Case(aire, op, level, owner, expected)
                    }
                    cases += Case(aire, GalaxyOperation.CREATE, level, owner, Outcome.ALLOW)
                    cases += Case(aire, GalaxyOperation.REJECT_PROPOSAL, level, owner, Outcome.ALLOW)
                    val analyze = if (level == "FIXED") Outcome.DENY else Outcome.ALLOW
                    cases += Case(auto, GalaxyOperation.ANALYZE_PROPOSAL, level, owner, analyze)
                }
            }
            for (op in listOf(GalaxyOperation.LOCK, GalaxyOperation.UNLOCK)) {
                cases += Case(aire, op, "CONFIRM", user.id, Outcome.LOCKED_BY_USER)
            }
            val reviewAllowed = setOf(GalaxyOperation.REVIEW_KEEP, GalaxyOperation.MERGE, GalaxyOperation.ARCHIVE)
            for (op in humanOperations + GalaxyOperation.REVIEW_KEEP) {
                for (actor in listOf(user, aire, auto)) {
                    val expected = if (actor == user && op in reviewAllowed) Outcome.ALLOW else Outcome.DENY
                    cases += Case(actor, op, "OPEN", null, expected, "REVIEW")
                }
            }
            return cases.map { arrayOf<Any>(it) }
        }
    }
}

class GalaxyLockPolicyBoundaryTest {
    @Test
    fun d13_lockedMembershipAndNonConsolidationAutoCannotAssign() {
        val locked = MemoryGalaxyMembershipEntity("g", "a", "user:self", 1, locked = true)
        val auto = UniverseActor.Auto("aire:test", "consolidation")
        val decision = GalaxyLockPolicy.check(auto, GalaxyOperation.ASSIGN, galaxy("OPEN"), locked)
        assertTrue(decision is LockDecision.Deny)
        val analyzer = UniverseActor.Auto("aire:test", "analyzer")
        assertTrue(
            GalaxyLockPolicy.check(analyzer, GalaxyOperation.ASSIGN, galaxy("OPEN")) is LockDecision.Deny
        )
        assertTrue(
            GalaxyLockPolicy.check(
                auto,
                GalaxyOperation.ASSIGN,
                galaxy("OPEN").copy(status = "ARCHIVED")
            ) is LockDecision.Deny
        )
    }
}

private fun galaxy(level: String, owner: String? = null) =
    MemoryGalaxyEntity(
        id = "g",
        memoryId = "test:policy",
        name = "Galaxy",
        createdByActorId = "user:self",
        createdAt = 1,
        updatedAt = 1,
        lockLevel = level,
        lockedByActorId = owner,
    )
