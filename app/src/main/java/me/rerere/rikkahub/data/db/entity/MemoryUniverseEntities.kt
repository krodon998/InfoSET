package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "memory_galaxy_alias",
    primaryKeys = ["galaxy_id", "alias_key"],
    indices = [Index(value = ["memory_id", "alias_key"])],
)
@kotlinx.serialization.Serializable
data class MemoryGalaxyAliasEntity(
    @ColumnInfo("memory_id") val memoryId: String,
    @ColumnInfo("galaxy_id") val galaxyId: String,
    val alias: String,
    @ColumnInfo("alias_key") val aliasKey: String,
    val kind: String,
    @ColumnInfo("created_at") val createdAt: Long,
)

@Entity(
    tableName = "memory_galaxy_lineage",
    primaryKeys = ["parent_id", "child_id", "change_id"],
    indices = [Index(value = ["child_id"]), Index(value = ["parent_id"])],
)
@kotlinx.serialization.Serializable
data class MemoryGalaxyLineageEntity(
    @ColumnInfo("memory_id") val memoryId: String,
    @ColumnInfo("parent_id") val parentId: String,
    @ColumnInfo("child_id") val childId: String,
    val kind: String,
    @ColumnInfo("change_id") val changeId: String,
    @ColumnInfo("created_at") val createdAt: Long,
)

@Entity(
    tableName = "memory_galaxy_change",
    primaryKeys = ["id"],
    indices = [Index(value = ["memory_id", "created_at"]), Index(value = ["undo_of_change_id"])],
)
data class MemoryGalaxyChangeEntity(
    val id: String,
    @ColumnInfo("memory_id") val memoryId: String,
    val kind: String,
    @ColumnInfo("actor_kind") val actorKind: String,
    @ColumnInfo("actor_id") val actorId: String,
    val reason: String? = null,
    @ColumnInfo("basis_json") val basisJson: String? = null,
    @ColumnInfo("before_json") val beforeJson: String,
    @ColumnInfo("after_json") val afterJson: String,
    @ColumnInfo("galaxy_ids_json") val galaxyIdsJson: String,
    @ColumnInfo("affected_atom_count") val affectedAtomCount: Int,
    @ColumnInfo("proposal_id") val proposalId: String? = null,
    @ColumnInfo("undo_of_change_id") val undoOfChangeId: String? = null,
    @ColumnInfo("undone_by_change_id") val undoneByChangeId: String? = null,
    @ColumnInfo("created_at") val createdAt: Long,
)

@Entity(
    tableName = "memory_galaxy_proposal",
    primaryKeys = ["id"],
    indices = [
        Index(value = ["memory_id", "kind", "fingerprint"], unique = true),
        Index(value = ["memory_id", "status"]),
    ],
)
data class MemoryGalaxyProposalEntity(
    val id: String,
    @ColumnInfo("memory_id") val memoryId: String,
    val kind: String,
    val status: String,
    val fingerprint: String,
    @ColumnInfo("payload_json") val payloadJson: String,
    @ColumnInfo("basis_json") val basisJson: String,
    val score: Double,
    @ColumnInfo("runs_observed") val runsObserved: Int,
    @ColumnInfo("first_seen_at") val firstSeenAt: Long,
    @ColumnInfo("last_seen_at") val lastSeenAt: Long,
    @ColumnInfo("expires_at") val expiresAt: Long? = null,
    @ColumnInfo("decided_at") val decidedAt: Long? = null,
    @ColumnInfo("decided_by_actor_id") val decidedByActorId: String? = null,
    @ColumnInfo("decision_note") val decisionNote: String? = null,
    @ColumnInfo("applied_change_id") val appliedChangeId: String? = null,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "memory_universe_event",
    primaryKeys = ["id"],
    indices = [Index(value = ["memory_id", "occurred_at"]), Index(value = ["subject_id"])],
)
data class MemoryUniverseEventEntity(
    val id: String,
    @ColumnInfo("memory_id") val memoryId: String,
    val kind: String,
    @ColumnInfo("subject_kind") val subjectKind: String,
    @ColumnInfo("subject_id") val subjectId: String,
    @ColumnInfo("related_ids_json") val relatedIdsJson: String,
    @ColumnInfo("occurred_at") val occurredAt: Long,
    @ColumnInfo("source_kind") val sourceKind: String,
    @ColumnInfo("source_id") val sourceId: String,
    val intensity: Double,
    @ColumnInfo("payload_json") val payloadJson: String,
    @ColumnInfo("seen_at") val seenAt: Long? = null,
    @ColumnInfo("created_at") val createdAt: Long,
)
