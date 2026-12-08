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

    @Insert
    suspend fun insertGalaxy(galaxy: MemoryGalaxyEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGalaxyIfAbsent(galaxy: MemoryGalaxyEntity): Long

    @Upsert
    suspend fun upsertGalaxy(galaxy: MemoryGalaxyEntity)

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
