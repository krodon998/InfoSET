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

    @Insert suspend fun insertLineage(lineage: MemoryGalaxyLineageEntity): Long
    @Query("SELECT * FROM memory_galaxy_lineage WHERE parent_id = :parentId ORDER BY created_at, child_id")
    suspend fun lineageByParent(parentId: String): List<MemoryGalaxyLineageEntity>
    @Query("SELECT * FROM memory_galaxy_lineage WHERE child_id = :childId ORDER BY created_at, parent_id")
    suspend fun lineageByChild(childId: String): List<MemoryGalaxyLineageEntity>

    @Insert suspend fun insertChange(change: MemoryGalaxyChangeEntity): Long
    @Query("SELECT * FROM memory_galaxy_change WHERE memory_id = :memoryId ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
    suspend fun changes(memoryId: String, limit: Int, offset: Int): List<MemoryGalaxyChangeEntity>
    @Query("SELECT * FROM memory_galaxy_change WHERE id = :id LIMIT 1")
    suspend fun change(id: String): MemoryGalaxyChangeEntity?
    @Query("UPDATE memory_galaxy_change SET undone_by_change_id = :undoChangeId WHERE id = :changeId")
    suspend fun markChangeUndone(changeId: String, undoChangeId: String): Int

    @Upsert suspend fun upsertProposal(proposal: MemoryGalaxyProposalEntity)
    @Query("SELECT * FROM memory_galaxy_proposal WHERE memory_id = :memoryId AND status = :status ORDER BY updated_at DESC, id")
    suspend fun proposalsByStatus(memoryId: String, status: String): List<MemoryGalaxyProposalEntity>
    @Query("UPDATE memory_galaxy_proposal SET status = :status, decided_at = :decidedAt, decided_by_actor_id = :actorId, decision_note = :note, applied_change_id = :appliedChangeId, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateProposalStatus(id: String, status: String, decidedAt: Long?, actorId: String?, note: String?, appliedChangeId: String?, updatedAt: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertEvent(event: MemoryUniverseEventEntity): Long
    @Query("SELECT * FROM memory_universe_event WHERE memory_id = :memoryId AND occurred_at <= :through ORDER BY occurred_at DESC, id DESC LIMIT :limit OFFSET :offset")
    suspend fun events(memoryId: String, through: Long, limit: Int, offset: Int): List<MemoryUniverseEventEntity>
    @Query("UPDATE memory_universe_event SET seen_at = :seenAt WHERE id = :id")
    suspend fun markEventSeen(id: String, seenAt: Long): Int
    @Query("DELETE FROM memory_universe_event WHERE memory_id = :memoryId")
    suspend fun clearEvents(memoryId: String): Int
}
