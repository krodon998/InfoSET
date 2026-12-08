package me.rerere.rikkahub.data.memory.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity

internal sealed interface AtomMembershipBridgeOperation {
    data class Copy(
        val sourceAtomId: String,
        val targetAtomId: String,
        val removeSource: Boolean = false,
    ) : AtomMembershipBridgeOperation

    data class Replace(
        val atomId: String,
        val memberships: List<MemoryGalaxyMembershipEntity>,
    ) : AtomMembershipBridgeOperation

    data class Clear(
        val atomId: String,
    ) : AtomMembershipBridgeOperation
}
