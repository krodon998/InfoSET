package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import me.rerere.rikkahub.data.db.entity.*

@Dao
interface MemoryUniverseDAO {
    @Insert suspend fun insertAlias(alias: MemoryGalaxyAliasEntity): Long
    @Upsert suspend fun upsertAlias(alias: MemoryGalaxyAliasEntity)
    @Query("SELECT * FROM memory_galaxy_alias WHERE galaxy_id = :galaxyId ORDER BY created_at, alias_key")
    suspend fun aliasesForGalaxy(galaxyId: String): List<MemoryGalaxyAliasEntity>
    @Query("SELECT * FROM memory_galaxy_alias WHERE memory_id = :memoryId AND alias_key = :aliasKey ORDER BY created_at DESC, galaxy_id")
    suspend fun aliasesByKey(memoryId: String, aliasKey: String): List<MemoryGalaxyAliasEntity>
    @Query("SELECT * FROM memory_galaxy_alias WHERE memory_id = :memoryId ORDER BY created_at, galaxy_id, alias_key")
    suspend fun aliases(memoryId: String): List<MemoryGalaxyAliasEntity>

    @Query("DELETE FROM memory_galaxy_alias WHERE galaxy_id = :galaxyId AND alias_key = :aliasKey")
    suspend fun deleteAlias(galaxyId: String, aliasKey: String): Int

    @Insert suspend fun insertLineage(lineage: MemoryGalaxyLineageEntity): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLineageIfAbsent(lineage: MemoryGalaxyLineageEntity): Long
    @Query("SELECT * FROM memory_galaxy_lineage WHERE parent_id = :parentId ORDER BY created_at, child_id")
    suspend fun lineageByParent(parentId: String): List<MemoryGalaxyLineageEntity>
    @Query("SELECT * FROM memory_galaxy_lineage WHERE child_id = :childId ORDER BY created_at, parent_id")
    suspend fun lineageByChild(childId: String): List<MemoryGalaxyLineageEntity>
    @Query("SELECT * FROM memory_galaxy_lineage WHERE memory_id = :memoryId ORDER BY created_at, parent_id, child_id, change_id")
    suspend fun lineage(memoryId: String): List<MemoryGalaxyLineageEntity>

    @Query("DELETE FROM memory_galaxy_lineage WHERE parent_id = :parentId AND child_id = :childId AND change_id = :changeId")
    suspend fun deleteLineage(parentId: String, childId: String, changeId: String): Int

    // The atlas never consumes the undo snapshots. A single change may contain two entire libraries.
    @Query("""
        SELECT id, memory_id, kind, actor_kind, actor_id, reason, basis_json,
               '' AS before_json, '' AS after_json, galaxy_ids_json, affected_atom_count,
               proposal_id, undo_of_change_id, undone_by_change_id, created_at
        FROM memory_galaxy_change WHERE memory_id = :memoryId ORDER BY created_at DESC, id DESC LIMIT :limit
    """)
    suspend fun atlasChanges(memoryId: String, limit: Int): List<MemoryGalaxyChangeEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM memory_galaxy_change WHERE memory_id = :memoryId AND kind = 'MIGRATION')")
    suspend fun hasMigration(memoryId: String): Boolean

    @Query("SELECT COUNT(*) FROM memory_galaxy_proposal WHERE memory_id = :memoryId AND status = 'PENDING' AND (kind = 'SYNC_CONFLICT') = :conflicts")
    suspend fun proposalCount(memoryId: String, conflicts: Boolean): Int

    @Insert suspend fun insertChange(change: MemoryGalaxyChangeEntity): Long
    @Query("SELECT * FROM memory_galaxy_change WHERE memory_id = :memoryId ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
    suspend fun changes(memoryId: String, limit: Int, offset: Int): List<MemoryGalaxyChangeEntity>
    // A receipt contains two complete snapshots. Scan keys before loading one receipt at a time.
    @Query("SELECT id FROM memory_galaxy_change WHERE memory_id = :memoryId ORDER BY created_at DESC, id DESC")
    suspend fun syncChangeIds(memoryId: String): List<String>

    @Query("SELECT id FROM memory_galaxy_change WHERE memory_id = :memoryId ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
    suspend fun changeIds(memoryId: String, limit: Int, offset: Int): List<String>

    // Limit the same history window as before, then select the kinds used by ProposalPlanner.
    @Query("""
        SELECT id FROM (
            SELECT id, created_at, kind, actor_kind FROM memory_galaxy_change
            WHERE memory_id = :memoryId ORDER BY created_at DESC, id DESC LIMIT :limit
        ) WHERE kind IN ('SPLIT', 'SPIN_OFF', 'MERGE')
            OR (kind = 'UNASSIGN' AND actor_kind IN ('USER', 'AIRE'))
        ORDER BY created_at DESC, id DESC
    """)
    suspend fun recentStructureIds(memoryId: String, limit: Int): List<String>

    @Query("SELECT basis_json FROM memory_galaxy_change WHERE memory_id = :memoryId AND kind = 'SYNC_RESOLVE' AND basis_json IS NOT NULL ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
    suspend fun syncResolutionBases(memoryId: String, limit: Int, offset: Int): List<String>

    @Query("SELECT * FROM memory_galaxy_change WHERE id = :id LIMIT 1")
    suspend fun change(id: String): MemoryGalaxyChangeEntity?

    @Query(
        """
        SELECT * FROM memory_galaxy_change
        WHERE memory_id = :memoryId
          AND created_at >= :fromInclusive
          AND created_at <= :throughInclusive
        ORDER BY created_at, id
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun changesForEvents(
        memoryId: String,
        fromInclusive: Long,
        throughInclusive: Long,
        limit: Int,
        offset: Int,
    ): List<MemoryGalaxyChangeEntity>


    @Query("SELECT * FROM memory_galaxy_change WHERE memory_id = :memoryId AND kind = :kind ORDER BY rowid LIMIT 1")
    suspend fun firstChangeOfKind(memoryId: String, kind: String): MemoryGalaxyChangeEntity?
    @Query("UPDATE memory_galaxy_change SET undone_by_change_id = :undoChangeId WHERE id = :changeId")
    suspend fun markChangeUndone(changeId: String, undoChangeId: String): Int

    @Query("SELECT id FROM memory_galaxy_change WHERE memory_id = :memoryId AND rowid > (SELECT rowid FROM memory_galaxy_change WHERE id = :changeId) AND undone_by_change_id IS NULL AND kind NOT IN ('ACCEPT_PROPOSAL', 'REJECT_PROPOSAL', 'UNDO') ORDER BY rowid DESC")
    suspend fun activeChangeIdsAfter(memoryId: String, changeId: String): List<String>

    @Query("SELECT id FROM memory_galaxy_change WHERE memory_id = :memoryId AND actor_kind IN ('USER', 'AIRE') AND kind IN ('ASSIGN', 'UNASSIGN', 'SET_ANCHOR', 'CREATE') AND undone_by_change_id IS NULL ORDER BY rowid DESC LIMIT :limit OFFSET :offset")
    suspend fun manualMembershipChangeIds(memoryId: String, limit: Int, offset: Int): List<String>

    @Query("SELECT * FROM memory_galaxy_proposal WHERE id = :id LIMIT 1")
    suspend fun proposal(id: String): MemoryGalaxyProposalEntity?

    @Query("SELECT * FROM memory_galaxy_proposal WHERE memory_id = :memoryId AND kind = :kind AND fingerprint = :fingerprint LIMIT 1")
    suspend fun proposalByFingerprint(memoryId: String, kind: String, fingerprint: String): MemoryGalaxyProposalEntity?

    @Upsert suspend fun upsertProposal(proposal: MemoryGalaxyProposalEntity)
    @Query("SELECT * FROM memory_galaxy_proposal WHERE memory_id = :memoryId AND status = :status ORDER BY updated_at DESC, id")
    suspend fun proposalsByStatus(memoryId: String, status: String): List<MemoryGalaxyProposalEntity>
    @Query("SELECT * FROM memory_galaxy_proposal WHERE memory_id = :memoryId ORDER BY updated_at DESC, id")
    suspend fun proposalsForAnalysis(memoryId: String): List<MemoryGalaxyProposalEntity>
    @Query("UPDATE memory_galaxy_proposal SET status = :status, decided_at = :decidedAt, decided_by_actor_id = :actorId, decision_note = :note, applied_change_id = :appliedChangeId, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateProposalStatus(id: String, status: String, decidedAt: Long?, actorId: String?, note: String?, appliedChangeId: String?, updatedAt: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertEvent(event: MemoryUniverseEventEntity): Long
    @Query(
        """
        SELECT * FROM memory_universe_event
        WHERE memory_id = :memoryId
          AND occurred_at >= :sinceInclusive
          AND occurred_at <= :throughInclusive
        ORDER BY occurred_at, id
        """
    )
    suspend fun eventsSinceForProjection(
        memoryId: String,
        sinceInclusive: Long,
        throughInclusive: Long,
    ): List<MemoryUniverseEventEntity>

    @Query("UPDATE memory_universe_event SET seen_at = :seenAt WHERE memory_id = :memoryId")
    suspend fun markAllEventsSeen(memoryId: String, seenAt: Long): Int

    @Query("SELECT * FROM memory_universe_event WHERE memory_id = :memoryId AND occurred_at <= :through ORDER BY occurred_at DESC, id DESC LIMIT :limit OFFSET :offset")
    suspend fun events(memoryId: String, through: Long, limit: Int, offset: Int): List<MemoryUniverseEventEntity>
    @Query("UPDATE memory_universe_event SET seen_at = :seenAt WHERE memory_id = :memoryId AND id IN (:ids) AND seen_at IS NULL")
    suspend fun markEventsSeen(memoryId: String, ids: List<String>, seenAt: Long): Int

    @Query("UPDATE memory_universe_event SET seen_at = :seenAt WHERE id = :id")
    suspend fun markEventSeen(id: String, seenAt: Long): Int
    @Query("DELETE FROM memory_universe_event WHERE memory_id = :memoryId")
    suspend fun clearEvents(memoryId: String): Int
}
