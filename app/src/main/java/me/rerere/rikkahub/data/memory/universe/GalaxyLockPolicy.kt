package me.rerere.rikkahub.data.memory.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity

enum class GalaxyOperation {
    CREATE,
    RENAME,
    DESCRIBE,
    SET_VISUAL,
    ARCHIVE,
    RESTORE,
    ASSIGN,
    UNASSIGN,
    SET_MEMBERSHIPS,
    SET_ANCHOR,
    MERGE,
    SPLIT,
    LOCK,
    UNLOCK,
    REVIEW_KEEP,
    UNDO,
    ACCEPT_PROPOSAL,
    REJECT_PROPOSAL,
    ANALYZE_PROPOSAL,
    MIGRATION_BOOTSTRAP,
    SYNC_APPLY,
    ATOM_MEMBERSHIP_BRIDGE,
}

sealed interface LockDecision {
    object Allow : LockDecision

    object NeedsUserConfirmation : LockDecision

    object LockedByUser : LockDecision

    data class Deny(val reason: String) : LockDecision
}

object GalaxyLockPolicy {
    private val aireDirectEdits =
        setOf(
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
            GalaxyOperation.ATOM_MEMBERSHIP_BRIDGE,
        )

    private val aireStructuralEdits =
        setOf(
            GalaxyOperation.ARCHIVE,
            GalaxyOperation.MERGE,
            GalaxyOperation.SPLIT,
            GalaxyOperation.ACCEPT_PROPOSAL,
        )

    fun check(
        actor: UniverseActor,
        op: GalaxyOperation,
        galaxy: MemoryGalaxyEntity,
        membership: MemoryGalaxyMembershipEntity? = null,
    ): LockDecision {
        if (galaxy.status == "REVIEW") {
            return when {
                actor === UniverseActor.User &&
                    op in setOf(GalaxyOperation.REVIEW_KEEP, GalaxyOperation.MERGE, GalaxyOperation.ARCHIVE) ->
                    LockDecision.Allow
                actor is UniverseActor.Sync && op == GalaxyOperation.SYNC_APPLY ->
                    LockDecision.Allow
                else -> LockDecision.Deny("review_requires_user")
            }
        }

        if (actor === UniverseActor.User) return LockDecision.Allow

        return when (actor) {
            is UniverseActor.Aire -> checkAire(actor, op, galaxy)
            is UniverseActor.Auto -> checkAuto(actor, op, galaxy, membership)
            is UniverseActor.Sync ->
                if (op == GalaxyOperation.SYNC_APPLY) {
                    LockDecision.Allow
                } else {
                    LockDecision.Deny("sync_actor_operation_not_allowed")
                }

            UniverseActor.Migration ->
                if (op == GalaxyOperation.CREATE || op == GalaxyOperation.MIGRATION_BOOTSTRAP) {
                    LockDecision.Allow
                } else {
                    LockDecision.Deny("migration_actor_operation_not_allowed")
                }

            is UniverseActor.System ->
                if (op == GalaxyOperation.ATOM_MEMBERSHIP_BRIDGE) {
                    LockDecision.Allow
                } else {
                    LockDecision.Deny("system_actor_operation_not_allowed")
                }

            UniverseActor.User -> LockDecision.Allow
        }
    }

    private fun checkAuto(
        actor: UniverseActor.Auto,
        op: GalaxyOperation,
        galaxy: MemoryGalaxyEntity,
        membership: MemoryGalaxyMembershipEntity?,
    ): LockDecision =
        when (op) {
            GalaxyOperation.ASSIGN ->
                when {
                    actor.via != "consolidation" -> LockDecision.Deny("auto_assign_requires_consolidation")
                    galaxy.status != "ACTIVE" -> LockDecision.Deny("auto_assign_requires_active")
                    galaxy.lockLevel == "FIXED" -> LockDecision.Deny("fixed_blocks_auto")
                    membership?.locked == true -> LockDecision.Deny("membership_locked")
                    else -> LockDecision.Allow
                }

            GalaxyOperation.ANALYZE_PROPOSAL ->
                if (galaxy.status != "ACTIVE" || galaxy.lockLevel == "FIXED") {
                    LockDecision.Deny("fixed_or_inactive_blocks_proposal")
                } else {
                    LockDecision.Allow
                }

            else -> LockDecision.Deny("auto_actor_operation_not_allowed")
        }

    private fun checkAire(
        actor: UniverseActor.Aire,
        op: GalaxyOperation,
        galaxy: MemoryGalaxyEntity,
    ): LockDecision {
        if (op == GalaxyOperation.CREATE || op == GalaxyOperation.REJECT_PROPOSAL) {
            return LockDecision.Allow
        }
        if (op == GalaxyOperation.REVIEW_KEEP) {
            return LockDecision.Deny("review_keep_requires_user")
        }

        if (
            op in setOf(GalaxyOperation.LOCK, GalaxyOperation.UNLOCK) &&
            galaxy.lockedByActorId == UniverseActor.User.id
        ) {
            return LockDecision.LockedByUser
        }

        val fixedOwner = galaxy.lockedByActorId
        val fixedByUser = galaxy.lockLevel == "FIXED" && fixedOwner == UniverseActor.User.id
        val fixedByThisAire = galaxy.lockLevel == "FIXED" && fixedOwner == actor.id

        if (op in aireStructuralEdits) {
            return when (galaxy.lockLevel) {
                "OPEN" -> LockDecision.Allow
                "CONFIRM" -> LockDecision.NeedsUserConfirmation
                "FIXED" ->
                    when {
                        fixedByUser -> LockDecision.LockedByUser
                        fixedByThisAire -> LockDecision.NeedsUserConfirmation
                        else -> LockDecision.Deny("fixed_by_other_actor")
                    }

                else -> LockDecision.Deny("unknown_lock_level")
            }
        }

        if (op in aireDirectEdits) {
            return when (galaxy.lockLevel) {
                "OPEN", "CONFIRM" -> LockDecision.Allow
                "FIXED" ->
                    when {
                        fixedByUser -> LockDecision.LockedByUser
                        fixedByThisAire -> LockDecision.Allow
                        else -> LockDecision.Deny("fixed_by_other_actor")
                    }

                else -> LockDecision.Deny("unknown_lock_level")
            }
        }

        return LockDecision.Deny("aire_actor_operation_not_allowed")
    }
}
