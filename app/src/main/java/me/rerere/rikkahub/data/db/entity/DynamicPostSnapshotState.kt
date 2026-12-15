package me.rerere.rikkahub.data.db.entity

/**
 * Encrypted rollback payload for a complete Now post lifecycle state.
 * This is not a Room entity: it keeps the canonical post plus its frozen objects and interactions.
 */
@kotlinx.serialization.Serializable
data class DynamicPostSnapshotState(
    val post: DynamicPostEntity,
    val objects: List<DynamicPostObjectEntity>,
    val interactions: List<DynamicPostInteractionEntity>,
)
