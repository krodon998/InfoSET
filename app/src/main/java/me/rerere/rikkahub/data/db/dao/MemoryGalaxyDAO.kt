package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity

@Dao
interface MemoryGalaxyDAO {
    @Query(
        "SELECT * FROM memory_galaxy WHERE memory_id = :memoryId " +
            "ORDER BY updated_at DESC, id"
    )
    fun observeGalaxies(memoryId: String): Flow<List<MemoryGalaxyEntity>>

    @Query(
        "SELECT m.* FROM memory_galaxy_membership m " +
            "INNER JOIN memory_galaxy g ON g.id = m.galaxy_id " +
            "WHERE g.memory_id = :memoryId ORDER BY m.created_at, m.galaxy_id, m.atom_id"
    )
    fun observeMemberships(memoryId: String): Flow<List<MemoryGalaxyMembershipEntity>>

    @Query("SELECT * FROM memory_galaxy WHERE id = :id LIMIT 1")
    suspend fun getGalaxy(id: String): MemoryGalaxyEntity?

    @Query(
        "SELECT m.* FROM memory_galaxy_membership m " +
            "INNER JOIN memory_galaxy g ON g.id = m.galaxy_id " +
            "WHERE g.memory_id = :memoryId ORDER BY m.created_at, m.galaxy_id, m.atom_id"
    )
    suspend fun getMemberships(memoryId: String): List<MemoryGalaxyMembershipEntity>

    @Query(
        "SELECT EXISTS(SELECT 1 FROM memory_atom WHERE id = :atomId AND memory_id = :memoryId LIMIT 1)"
    )
    suspend fun atomExists(memoryId: String, atomId: String): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGalaxy(row: MemoryGalaxyEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMembership(row: MemoryGalaxyMembershipEntity)

    @Query(
        "UPDATE memory_galaxy SET name = :name, color_index = :colorIndex, updated_at = :updatedAt " +
            "WHERE id = :id AND memory_id = :memoryId"
    )
    suspend fun updateGalaxy(
        id: String,
        memoryId: String,
        name: String,
        colorIndex: Int,
        updatedAt: Long,
    ): Int

    @Query("DELETE FROM memory_galaxy WHERE id = :id AND memory_id = :memoryId")
    suspend fun deleteGalaxy(id: String, memoryId: String): Int

    @Query(
        "DELETE FROM memory_galaxy_membership WHERE galaxy_id = :galaxyId AND atom_id = :atomId"
    )
    suspend fun deleteMembership(galaxyId: String, atomId: String): Int

    @Transaction
    suspend fun addMembership(
        memoryId: String,
        row: MemoryGalaxyMembershipEntity,
    ) {
        val galaxy = requireNotNull(getGalaxy(row.galaxyId)) { "galaxy not found" }
        check(galaxy.memoryId == memoryId) { "galaxy belongs to another memory library" }
        check(atomExists(memoryId, row.atomId)) { "atom belongs to another memory library or is missing" }
        upsertMembership(row)
    }
}
