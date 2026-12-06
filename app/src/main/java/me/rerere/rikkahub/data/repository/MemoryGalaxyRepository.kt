package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import me.rerere.rikkahub.data.db.dao.MemoryAtomDAO
import me.rerere.rikkahub.data.db.dao.MemoryGalaxyDAO
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import java.util.UUID

@kotlinx.serialization.Serializable
data class MemoryGalaxy(
    val id: String,
    val memoryId: String,
    val name: String,
    val description: String?,
    val colorKey: String?,
    val createdByActorId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val atomIds: Set<String>,
)

data class MemoryPrimaryGalaxySpec(
    val name: String,
    val description: String,
    val colorKey: String,
)

val PRIMARY_MEMORY_GALAXIES = listOf(
    MemoryPrimaryGalaxySpec("关于隐", "关于隐的长期偏好、经历、状态与个人信息", "blue"),
    MemoryPrimaryGalaxySpec("关于 Aire", "Aire 自己的行动、经历、偏好与连续性", "silver"),
    MemoryPrimaryGalaxySpec("我们", "隐与 Aire 的共同经历、关系与约定", "gold"),
    MemoryPrimaryGalaxySpec("其他人事物", "其他人物、事件、物件与外部关系", "violet"),
    MemoryPrimaryGalaxySpec("长期板块", "长期项目、世界观、工具与持续主题", "cobalt"),
    MemoryPrimaryGalaxySpec("当前关注", "当前阶段正在推进或持续关注的事项", "cyan"),
)

private val primaryMemoryGalaxyOrder = PRIMARY_MEMORY_GALAXIES
    .mapIndexed { index, spec -> spec.name to index }
    .toMap()

fun isPrimaryMemoryGalaxyName(name: String): Boolean = name in primaryMemoryGalaxyOrder

fun primaryMemoryGalaxies(galaxies: List<MemoryGalaxy>): List<MemoryGalaxy> =
    galaxies
        .filter { isPrimaryMemoryGalaxyName(it.name) }
        .sortedBy { primaryMemoryGalaxyOrder.getValue(it.name) }

data class MemoryStarGroups(
    val galaxies: List<MemoryGalaxy>,
    val members: Map<String, List<MemoryAtom>>,
    val unassigned: List<MemoryAtom>,
)

/** Canonical membership and visual order for both the star map and its tool. */
fun projectMemoryStars(
    atoms: List<MemoryAtom>, galaxies: List<MemoryGalaxy>, focus: String? = null,
): MemoryStarGroups {
    val visible = atoms.filter { it.state != MemoryAtomState.TOMBSTONED }
        .sortedWith(compareBy({ it.occurredAt ?: it.importedAt ?: it.createdAt }, { it.id }))
    val byId = visible.associateBy { it.id }
    val sorted = galaxies.filter { focus == null || it.id == focus }.sortedWith(compareBy({ it.createdAt }, { it.id }))
    val indexed = visible.mapIndexed { index, atom -> atom.id to index }.toMap()
    val members = sorted.associate { galaxy ->
        galaxy.id to galaxy.atomIds.mapNotNull(byId::get).sortedBy { indexed.getValue(it.id) }
    }
    val assigned = sorted.flatMapTo(hashSetOf()) { it.atomIds }
    return MemoryStarGroups(sorted, members, if (focus == null) visible.filter { it.id !in assigned } else emptyList())
}

class MemoryGalaxyRepository(
    private val dao: MemoryGalaxyDAO,
    private val atomDao: MemoryAtomDAO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun observe(memoryId: String): Flow<List<MemoryGalaxy>> {
        require(memoryId.isNotBlank()) { "memoryId must not be blank" }
        return combine(
            dao.observeGalaxies(memoryId),
            dao.observeMemberships(memoryId),
        ) { galaxies, memberships ->
            val membersByGalaxy = memberships.groupBy(MemoryGalaxyMembershipEntity::galaxyId)
            galaxies.map { row ->
                val galaxy = row.galaxy
                MemoryGalaxy(
                    id = galaxy.id,
                    memoryId = galaxy.memoryId,
                    name = galaxy.name,
                    description = galaxy.description,
                    colorKey = galaxy.colorKey,
                    createdByActorId = galaxy.createdByActorId,
                    createdAt = galaxy.createdAt,
                    updatedAt = galaxy.updatedAt,
                    atomIds = membersByGalaxy[galaxy.id].orEmpty().mapTo(linkedSetOf()) { it.atomId },
                )
            }
        }
    }

    suspend fun ensurePrimaryGalaxies(
        memoryId: String,
        actorId: String = "infoset:memory-universe",
    ) {
        require(memoryId.isNotBlank()) { "memoryId must not be blank" }
        PRIMARY_MEMORY_GALAXIES.forEach { spec ->
            if (dao.findByName(memoryId, spec.name) == null) {
                create(
                    memoryId = memoryId,
                    name = spec.name,
                    description = spec.description,
                    colorKey = spec.colorKey,
                    actorId = actorId,
                    id = UUID.nameUUIDFromBytes(
                        "infoset-primary-galaxy:$memoryId:${spec.name}".toByteArray()
                    ).toString(),
                )
            }
        }
    }

    suspend fun create(
        memoryId: String,
        name: String,
        actorId: String,
        description: String? = null,
        colorKey: String? = null,
        id: String = UUID.randomUUID().toString(),
    ): MemoryGalaxy {
        require(memoryId.isNotBlank()) { "memoryId must not be blank" }
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        val normalizedName = name.trim()
        require(normalizedName.isNotEmpty()) { "galaxy name must not be blank" }
        val now = clock()
        val entity = MemoryGalaxyEntity(
            id = id,
            memoryId = memoryId,
            name = normalizedName,
            description = description.normalized(),
            colorKey = colorKey.normalized(),
            createdByActorId = actorId,
            createdAt = now,
            updatedAt = now,
        )
        dao.upsertGalaxy(entity)
        return entity.toModel(emptySet())
    }

    suspend fun update(
        galaxyId: String,
        name: String,
        description: String?,
        colorKey: String?,
    ): MemoryGalaxy {
        val current = requireNotNull(dao.getGalaxy(galaxyId)) { "galaxy not found" }
        val normalizedName = name.trim()
        require(normalizedName.isNotEmpty()) { "galaxy name must not be blank" }
        if (isPrimaryMemoryGalaxyName(current.name)) {
            require(normalizedName == current.name) { "primary memory galaxy names are fixed" }
        }
        val updated = current.copy(
            name = normalizedName,
            description = description.normalized(),
            colorKey = colorKey.normalized(),
            updatedAt = clock(),
        )
        dao.upsertGalaxy(updated)
        val atomIds = dao.getMembershipsForGalaxy(galaxyId).mapTo(linkedSetOf()) { it.atomId }
        return updated.toModel(atomIds)
    }

    suspend fun delete(galaxyId: String): Boolean {
        val current = requireNotNull(dao.getGalaxy(galaxyId)) { "galaxy not found" }
        require(!isPrimaryMemoryGalaxyName(current.name)) { "primary memory galaxies cannot be deleted" }
        return dao.deleteGalaxy(galaxyId) == 1
    }

    suspend fun setAtomMemberships(
        atomId: String,
        galaxyIds: Set<String>,
        actorId: String,
    ) {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        val atom = requireNotNull(atomDao.getAtom(atomId)) { "atom not found" }
        val galaxies = galaxyIds.map { galaxyId ->
            requireNotNull(dao.getGalaxy(galaxyId)) { "galaxy not found: $galaxyId" }
        }
        require(galaxies.all { it.memoryId == atom.memoryId }) {
            "atom and galaxy must belong to the same memory"
        }
        val now = clock()
        dao.replaceAtomMemberships(
            atomId = atomId,
            memberships = galaxies.map { galaxy ->
                MemoryGalaxyMembershipEntity(
                    galaxyId = galaxy.id,
                    atomId = atomId,
                    addedByActorId = actorId,
                    createdAt = now,
                )
            },
        )
    }

    suspend fun addAtomToGalaxy(
        atomId: String,
        galaxyId: String,
        actorId: String,
    ): Boolean {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        val atom = requireNotNull(atomDao.getAtom(atomId)) { "atom not found" }
        val galaxy = requireNotNull(dao.getGalaxy(galaxyId)) { "galaxy not found" }
        require(galaxy.memoryId == atom.memoryId) { "atom and galaxy must belong to the same memory" }
        return dao.insertMembership(
            MemoryGalaxyMembershipEntity(
                galaxyId = galaxyId,
                atomId = atomId,
                addedByActorId = actorId,
                createdAt = clock(),
            )
        ) != -1L
    }

    suspend fun removeAtomFromGalaxy(atomId: String, galaxyId: String): Boolean =
        dao.deleteMembership(galaxyId, atomId) == 1

    suspend fun galaxyIdsForAtom(atomId: String): Set<String> =
        dao.getMembershipsForAtom(atomId).mapTo(linkedSetOf()) { it.galaxyId }

    suspend fun deleteAll(memoryId: String): Int {
        require(memoryId.isNotBlank()) { "memoryId must not be blank" }
        return dao.deleteGalaxies(memoryId)
    }
}

private fun MemoryGalaxyEntity.toModel(atomIds: Set<String>) = MemoryGalaxy(
    id = id,
    memoryId = memoryId,
    name = name,
    description = description,
    colorKey = colorKey,
    createdByActorId = createdByActorId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    atomIds = atomIds,
)

private fun String?.normalized(): String? = this?.trim()?.takeIf(String::isNotEmpty)
