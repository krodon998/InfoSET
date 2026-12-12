package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import me.rerere.rikkahub.data.db.dao.MemoryAtomDAO
import me.rerere.rikkahub.data.db.dao.MemoryGalaxyDAO
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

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
    @kotlinx.serialization.Transient val seedKey: String? = null,
    @kotlinx.serialization.Transient val status: String = "ACTIVE",
    @kotlinx.serialization.Transient val lockLevel: String = "OPEN",
    @kotlinx.serialization.Transient val revision: Int = 0,
)

data class MemoryPrimaryGalaxySpec(
    val seedKey: String,
    val name: String,
    val description: String,
    val colorKey: String,
)

val PRIMARY_MEMORY_GALAXIES = listOf(
    MemoryPrimaryGalaxySpec("about_yin", "关于隐", "关于隐的长期偏好、经历、状态与个人信息", "blue"),
    MemoryPrimaryGalaxySpec("about_aire", "关于 Aire", "Aire 自己的行动、经历、偏好与连续性", "silver"),
    MemoryPrimaryGalaxySpec("us", "我们", "隐与 Aire 的共同经历、关系与约定", "gold"),
    MemoryPrimaryGalaxySpec("others", "其他人事物", "其他人物、事件、物件与外部关系", "violet"),
    MemoryPrimaryGalaxySpec("long_arcs", "长期板块", "长期项目、世界观、工具与持续主题", "cobalt"),
    MemoryPrimaryGalaxySpec("current_focus", "当前关注", "当前阶段正在推进或持续关注的事项", "cyan"),
)

private val primaryMemoryGalaxySeedOrder =
    PRIMARY_MEMORY_GALAXIES.mapIndexed { index, spec -> spec.seedKey to index }.toMap()
private val primaryMemoryGalaxyNameOrder =
    PRIMARY_MEMORY_GALAXIES.mapIndexed { index, spec -> spec.name to index }.toMap()

@Deprecated("Seed identity is seedKey; name is display-only compatibility")
fun isPrimaryMemoryGalaxyName(name: String): Boolean = name in primaryMemoryGalaxyNameOrder

fun primaryMemoryGalaxies(galaxies: List<MemoryGalaxy>): List<MemoryGalaxy> =
    galaxies
        .filter { it.seedKey in primaryMemoryGalaxySeedOrder && it.status == "ACTIVE" }
        .sortedBy { primaryMemoryGalaxySeedOrder.getValue(requireNotNull(it.seedKey)) }

data class MemoryStarGroups(
    val galaxies: List<MemoryGalaxy>,
    val members: Map<String, List<MemoryAtom>>,
    val unassigned: List<MemoryAtom>,
)

fun projectMemoryStars(
    atoms: List<MemoryAtom>,
    galaxies: List<MemoryGalaxy>,
    focus: String? = null,
): MemoryStarGroups {
    val visible =
        atoms
            .filter { it.state != MemoryAtomState.TOMBSTONED }
            .sortedWith(compareBy({ it.occurredAt ?: it.importedAt ?: it.createdAt }, { it.id }))
    val byId = visible.associateBy { it.id }
    val sorted =
        galaxies
            .filter { focus == null || it.id == focus }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
    val indexed = visible.mapIndexed { index, atom -> atom.id to index }.toMap()
    val members =
        sorted.associate { galaxy ->
            galaxy.id to
                galaxy.atomIds.mapNotNull(byId::get).sortedBy { indexed.getValue(it.id) }
        }
    val assigned = sorted.flatMapTo(hashSetOf()) { it.atomIds }
    return MemoryStarGroups(
        sorted,
        members,
        if (focus == null) visible.filter { it.id !in assigned } else emptyList(),
    )
}

class MemoryGalaxyRepository(
    private val dao: MemoryGalaxyDAO,
    private val atomDao: MemoryAtomDAO,
    private val service: MemoryGalaxyService? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun observe(memoryId: String): Flow<List<MemoryGalaxy>> =
        observeAll(memoryId).map { galaxies -> galaxies.filter { it.status == "ACTIVE" } }

    fun observeReview(memoryId: String): Flow<List<MemoryGalaxy>> =
        observeAll(memoryId).map { galaxies -> galaxies.filter { it.status == "REVIEW" } }

    fun observeAll(memoryId: String): Flow<List<MemoryGalaxy>> {
        require(memoryId.isNotBlank()) { "memoryId must not be blank" }
        return combine(
            dao.observeGalaxies(memoryId),
            dao.observeMemberships(memoryId),
        ) { galaxies, memberships ->
            val membersByGalaxy = memberships.groupBy(MemoryGalaxyMembershipEntity::galaxyId)
            galaxies.map { row ->
                row.galaxy.toModel(
                    membersByGalaxy[row.galaxy.id].orEmpty().mapTo(linkedSetOf()) { it.atomId }
                )
            }
        }
    }

    suspend fun ensurePrimaryGalaxies(
        memoryId: String,
        actorId: String = "infoset:memory-universe",
    ) {
        require(actorId.isNotBlank())
        requireService().ensureUniverseBootstrap(memoryId)
    }

    @Deprecated("use MemoryGalaxyService")
    internal suspend fun create(
        memoryId: String,
        name: String,
        actorId: String,
        description: String? = null,
        colorKey: String? = null,
        id: String = java.util.UUID.randomUUID().toString(),
        seedKey: String? = null,
        origin: String = "MANUAL",
        status: String = "ACTIVE",
        lockLevel: String = "OPEN",
    ): MemoryGalaxy {
        require(seedKey == null && status == "ACTIVE") { "Seed and lifecycle writes use MemoryGalaxyService bootstrap" }
        require(origin in setOf("MANUAL", "AIRE")) { "legacy create only supports human actors" }
        val actor = actor(actorId)
        require(lockLevel == if (actor === UniverseActor.User) "CONFIRM" else "OPEN") {
            "legacy create cannot override lock policy"
        }
        requireService().create(
            library = memoryId,
            actor = actor,
            name = name,
            description = description,
            colorKey = colorKey,
            reason = "legacy repository create",
            id = id,
        )
        return requireNotNull(dao.getGalaxy(id)).toModel(emptySet())
    }

    @Deprecated("use MemoryGalaxyService")
    internal suspend fun update(
        galaxyId: String,
        name: String,
        description: String?,
        colorKey: String?,
    ): MemoryGalaxy {
        val current = requireNotNull(dao.getGalaxy(galaxyId)) { "galaxy not found" }
        requireService().updateDetails(
            library = current.memoryId,
            actor = UniverseActor.User,
            galaxyId = current.id,
            name = name,
            description = description,
            colorKey = colorKey,
            expectedRevision = current.revision,
            reason = "legacy repository update",
        )
        val updated = requireNotNull(dao.getGalaxy(galaxyId))
        val atomIds = dao.getMembershipsForGalaxy(galaxyId).mapTo(linkedSetOf()) { it.atomId }
        return updated.toModel(atomIds)
    }

    @Deprecated("use MemoryGalaxyService")
    internal suspend fun delete(galaxyId: String): Boolean {
        val current = requireNotNull(dao.getGalaxy(galaxyId)) { "galaxy not found" }
        requireService().archive(
            library = current.memoryId,
            actor = UniverseActor.User,
            galaxyId = current.id,
            expectedRevision = current.revision,
            reason = "legacy repository delete maps to archive",
        )
        return dao.getGalaxy(galaxyId)?.status == "ARCHIVED"
    }

    @Deprecated("use MemoryGalaxyService")
    internal suspend fun setAtomMemberships(
        atomId: String,
        galaxyIds: Set<String>,
        actorId: String,
    ) {
        val atom = requireNotNull(atomDao.getAtom(atomId)) { "atom not found" }
        requireService().setMemberships(
            library = atom.memoryId,
            actor = actor(actorId),
            atomId = atom.id,
            galaxyIds = galaxyIds,
            reason = "legacy repository membership replace",
        )
    }

    @Deprecated("use MemoryGalaxyService")
    internal suspend fun addAtomToGalaxy(
        atomId: String,
        galaxyId: String,
        actorId: String,
    ): Boolean {
        val atom = requireNotNull(atomDao.getAtom(atomId)) { "atom not found" }
        requireService().assign(
            library = atom.memoryId,
            actor = actor(actorId),
            atomIds = listOf(atom.id),
            galaxyId = galaxyId,
            reason = "legacy repository membership add",
        )
        return dao.getMembershipsForAtom(atomId).any { it.galaxyId == galaxyId }
    }

    @Deprecated("use MemoryGalaxyService")
    internal suspend fun removeAtomFromGalaxy(atomId: String, galaxyId: String): Boolean {
        val atom = requireNotNull(atomDao.getAtom(atomId)) { "atom not found" }
        requireService().unassign(
            library = atom.memoryId,
            actor = UniverseActor.User,
            atomIds = listOf(atom.id),
            galaxyId = galaxyId,
            reason = "legacy repository membership remove",
        )
        return dao.getMembershipsForAtom(atomId).none { it.galaxyId == galaxyId }
    }

    suspend fun galaxyIdsForAtom(atomId: String): Set<String> =
        dao.getMembershipsForAtom(atomId).mapTo(linkedSetOf()) { it.galaxyId }

    suspend fun membershipsForAtom(atomId: String): List<MemoryGalaxyMembershipEntity> =
        dao.getMembershipsForAtom(atomId)

    /**
     * Library-level reset is the one physical Galaxy deletion business path.
     * Individual Galaxy deletion does not exist; legacy delete maps to archive.
     */
    suspend fun deleteAll(memoryId: String): Int {
        require(memoryId.isNotBlank()) { "memoryId must not be blank" }
        return dao.deleteGalaxies(memoryId)
    }

    private fun requireService(): MemoryGalaxyService =
        requireNotNull(service) { "MemoryGalaxyService is required for galaxy writes" }

    private fun actor(actorId: String): UniverseActor =
        if (actorId == INFOSET_USER_ACTOR_ID) UniverseActor.User else UniverseActor.Aire(actorId)
}

private fun MemoryGalaxyEntity.toModel(atomIds: Set<String>) =
    MemoryGalaxy(
        id = id,
        memoryId = memoryId,
        name = name,
        description = description,
        colorKey = colorKey,
        createdByActorId = createdByActorId,
        createdAt = createdAt,
        updatedAt = updatedAt,
        atomIds = atomIds,
        seedKey = seedKey,
        status = status,
        lockLevel = lockLevel,
        revision = revision,
    )

private fun String?.normalized(): String? = this?.trim()?.takeIf(String::isNotEmpty)
