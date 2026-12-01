package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.db.dao.MemoryGalaxyDAO
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import java.util.UUID

data class MemoryGalaxySnapshot(
    val galaxies: List<MemoryGalaxyEntity>,
    val memberships: List<MemoryGalaxyMembershipEntity>,
) {
    val membershipsByGalaxy: Map<String, List<MemoryGalaxyMembershipEntity>>
        get() = memberships.groupBy { it.galaxyId }

    val galaxyIdsByAtom: Map<String, Set<String>>
        get() = memberships.groupBy { it.atomId }
            .mapValues { (_, rows) -> rows.mapTo(linkedSetOf()) { it.galaxyId } }
}

class MemoryGalaxyRepository(
    private val dao: MemoryGalaxyDAO,
) {
    fun observe(memoryId: String): Flow<MemoryGalaxySnapshot> {
        require(memoryId.isNotBlank()) { "memoryId must not be blank" }
        return combine(
            dao.observeGalaxies(memoryId),
            dao.observeMemberships(memoryId),
        ) { galaxies, memberships ->
            MemoryGalaxySnapshot(galaxies, memberships)
        }
    }

    suspend fun snapshot(memoryId: String): MemoryGalaxySnapshot = observe(memoryId).first()

    suspend fun createGalaxy(
        memoryId: String,
        name: String,
        colorIndex: Int = 0,
        actorId: String,
        now: Long = System.currentTimeMillis(),
        id: String = UUID.randomUUID().toString(),
    ): MemoryGalaxyEntity {
        require(memoryId.isNotBlank()) { "memoryId must not be blank" }
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        val normalized = name.trim()
        require(normalized.isNotEmpty()) { "galaxy name must not be blank" }
        val row = MemoryGalaxyEntity(
            id = id,
            memoryId = memoryId,
            name = normalized,
            colorIndex = colorIndex.mod(GALAXY_COLOR_COUNT),
            createdByActorId = actorId,
            createdAt = now,
            updatedAt = now,
        )
        dao.insertGalaxy(row)
        return row
    }

    suspend fun updateGalaxy(
        memoryId: String,
        galaxyId: String,
        name: String,
        colorIndex: Int,
        actorId: String,
        now: Long = System.currentTimeMillis(),
    ): MemoryGalaxyEntity {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        val normalized = name.trim()
        require(normalized.isNotEmpty()) { "galaxy name must not be blank" }
        check(
            dao.updateGalaxy(
                id = galaxyId,
                memoryId = memoryId,
                name = normalized,
                colorIndex = colorIndex.mod(GALAXY_COLOR_COUNT),
                updatedAt = now,
            ) == 1
        ) { "galaxy not found" }
        return requireNotNull(dao.getGalaxy(galaxyId))
    }

    suspend fun deleteGalaxy(
        memoryId: String,
        galaxyId: String,
        actorId: String,
    ) {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        check(dao.deleteGalaxy(galaxyId, memoryId) == 1) { "galaxy not found" }
    }

    suspend fun addAtom(
        memoryId: String,
        galaxyId: String,
        atomId: String,
        actorId: String,
        now: Long = System.currentTimeMillis(),
    ) {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        dao.addMembership(
            memoryId = memoryId,
            row = MemoryGalaxyMembershipEntity(
                galaxyId = galaxyId,
                atomId = atomId,
                createdByActorId = actorId,
                createdAt = now,
            ),
        )
    }

    suspend fun removeAtom(
        memoryId: String,
        galaxyId: String,
        atomId: String,
        actorId: String,
    ) {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        val galaxy = requireNotNull(dao.getGalaxy(galaxyId)) { "galaxy not found" }
        check(galaxy.memoryId == memoryId) { "galaxy belongs to another memory library" }
        dao.deleteMembership(galaxyId, atomId)
    }

    companion object {
        const val GALAXY_COLOR_COUNT = 6
    }
}
