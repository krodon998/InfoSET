package me.rerere.rikkahub.data.db.dao

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity

data class MemoryGalaxyRow(
    @Embedded val galaxy: MemoryGalaxyEntity,
    @ColumnInfo("atom_count") val atomCount: Int,
)

data class VisibleGalaxyCount(
    @androidx.room.ColumnInfo(name = "galaxy_id") val galaxyId: String,
    @androidx.room.ColumnInfo(name = "atom_count") val atomCount: Int,
)

@Dao
interface MemoryGalaxyDAO {
    @Query(
        "SELECT g.*, COUNT(m.atom_id) AS atom_count FROM memory_galaxy g " +
            "LEFT JOIN memory_galaxy_membership m ON m.galaxy_id = g.id " +
            "WHERE g.memory_id = :memoryId GROUP BY g.id " +
            "ORDER BY g.updated_at DESC, g.created_at DESC, g.id"
    )
    fun observeGalaxies(memoryId: String): Flow<List<MemoryGalaxyRow>>

    @Query(
        "SELECT m.* FROM memory_galaxy_membership m " +
            "JOIN memory_galaxy g ON g.id = m.galaxy_id " +
            "WHERE g.memory_id = :memoryId ORDER BY m.created_at, m.galaxy_id, m.atom_id"
    )
    fun observeMemberships(memoryId: String): Flow<List<MemoryGalaxyMembershipEntity>>

    // Same visible membership scope as UniverseSnapshot, without loading atom bodies.
    @Query("SELECT m.galaxy_id, COUNT(DISTINCT m.atom_id) AS atom_count FROM memory_galaxy_membership m " +
        "JOIN memory_galaxy g ON g.id = m.galaxy_id JOIN memory_atom a ON a.id = m.atom_id " +
        "WHERE g.memory_id = :memoryId AND a.memory_id = :memoryId AND a.state != 'TOMBSTONED' GROUP BY m.galaxy_id")
    fun observeVisibleMembershipCounts(memoryId: String): Flow<List<VisibleGalaxyCount>>

    @Query("SELECT id FROM memory_galaxy WHERE memory_id = :memoryId ORDER BY id")
    suspend fun syncGalaxyIds(memoryId: String): List<String>

    @Query("SELECT * FROM memory_galaxy WHERE id = :id LIMIT 1")
    suspend fun getGalaxy(id: String): MemoryGalaxyEntity?

    @Query(
        "SELECT * FROM memory_galaxy WHERE memory_id = :memoryId AND name = :name " +
            "ORDER BY updated_at DESC LIMIT 1"
    )
    suspend fun findByName(memoryId: String, name: String): MemoryGalaxyEntity?

    @Query("SELECT * FROM memory_galaxy WHERE memory_id = :memoryId AND seed_key = :seedKey LIMIT 1")
    suspend fun findBySeedKey(memoryId: String, seedKey: String): MemoryGalaxyEntity?

    @Query("SELECT * FROM memory_galaxy WHERE memory_id = :memoryId ORDER BY created_at, id")
    suspend fun getGalaxies(memoryId: String): List<MemoryGalaxyEntity>

    @Query(
        "SELECT * FROM memory_galaxy_membership WHERE galaxy_id = :galaxyId " +
            "ORDER BY created_at, atom_id"
    )
    suspend fun getMembershipsForGalaxy(galaxyId: String): List<MemoryGalaxyMembershipEntity>

    @Query(
        "SELECT * FROM memory_galaxy_membership WHERE atom_id = :atomId " +
            "ORDER BY created_at, galaxy_id"
    )
    suspend fun getMembershipsForAtom(atomId: String): List<MemoryGalaxyMembershipEntity>

    @Query("SELECT * FROM memory_galaxy_membership WHERE atom_id IN (:ids) ORDER BY atom_id, galaxy_id")
    suspend fun getMembershipsForAtoms(ids: List<String>): List<MemoryGalaxyMembershipEntity>

    @Insert
    suspend fun insertGalaxy(galaxy: MemoryGalaxyEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGalaxyIfAbsent(galaxy: MemoryGalaxyEntity): Long

    @Upsert
    suspend fun upsertGalaxy(galaxy: MemoryGalaxyEntity)

    @Query(
        "UPDATE memory_galaxy SET name = :name, description = :description, color_key = :colorKey, " +
            "created_by_actor_id = :createdByActorId, created_at = :createdAt, origin = :origin, " +
            "status = :status, redirect_to_id = :redirectToId, archived_at = :archivedAt, " +
            "lock_level = :lockLevel, locked_by_actor_id = :lockedByActorId, locked_at = :lockedAt, " +
            "manual_hold_until = :manualHoldUntil, form_hint = :formHint, updated_at = :updatedAt, " +
            "revision = :revision WHERE id = :id AND memory_id = :memoryId AND revision = :expectedRevision"
    )
    suspend fun updateGalaxyIfRevision(
        id: String,
        memoryId: String,
        expectedRevision: Int,
        name: String,
        description: String?,
        colorKey: String?,
        createdByActorId: String,
        createdAt: Long,
        origin: String,
        status: String,
        redirectToId: String?,
        archivedAt: Long?,
        lockLevel: String,
        lockedByActorId: String?,
        lockedAt: Long?,
        manualHoldUntil: Long?,
        formHint: String?,
        updatedAt: Long,
        revision: Int,
    ): Int

    @Upsert
    suspend fun upsertMembership(membership: MemoryGalaxyMembershipEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMembership(membership: MemoryGalaxyMembershipEntity): Long

    @Query("DELETE FROM memory_galaxy_membership WHERE galaxy_id = :galaxyId AND atom_id = :atomId")
    suspend fun deleteMembership(galaxyId: String, atomId: String): Int

    @Query("DELETE FROM memory_galaxy_membership WHERE atom_id = :atomId")
    suspend fun deleteMembershipsForAtom(atomId: String): Int

    @Transaction
    suspend fun replaceAtomMemberships(
        atomId: String,
        memberships: List<MemoryGalaxyMembershipEntity>,
    ) {
        deleteMembershipsForAtom(atomId)
        memberships.forEach { insertMembership(it) }
    }

    @Query("DELETE FROM memory_galaxy WHERE id = :id")
    suspend fun deleteGalaxy(id: String): Int

    @Query("DELETE FROM memory_galaxy WHERE memory_id = :memoryId")
    suspend fun deleteGalaxies(memoryId: String): Int
}
