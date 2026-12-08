package me.rerere.rikkahub.data.memory.universe

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity

@Serializable
internal data class GalaxyChangeSnapshot(
    val galaxies: List<MemoryGalaxyEntity>,
    val memberships: List<MemoryGalaxyMembershipEntity>,
    val aliases: List<MemoryGalaxyAliasEntity> = emptyList(),
    val lineage: List<MemoryGalaxyLineageEntity> = emptyList(),
)

internal class GalaxyChangeCodec(
    private val json: Json =
        Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        },
) {
    fun snapshot(
        galaxies: Collection<MemoryGalaxyEntity>,
        memberships: Collection<MemoryGalaxyMembershipEntity>,
        aliases: Collection<MemoryGalaxyAliasEntity> = emptyList(),
        lineage: Collection<MemoryGalaxyLineageEntity> = emptyList(),
    ): GalaxyChangeSnapshot =
        GalaxyChangeSnapshot(
            galaxies = galaxies.sortedBy { it.id },
            memberships = memberships.sortedWith(compareBy({ it.galaxyId }, { it.atomId })),
            aliases = aliases.sortedWith(compareBy({ it.galaxyId }, { it.aliasKey })),
            lineage = lineage.distinct().sortedWith(compareBy({ it.parentId }, { it.childId }, { it.changeId })),
        )

    fun encode(snapshot: GalaxyChangeSnapshot): String = json.encodeToString(snapshot)

    fun decode(value: String): GalaxyChangeSnapshot = json.decodeFromString(value)

    fun matchesAfter(
        afterJson: String,
        currentGalaxies: Collection<MemoryGalaxyEntity>,
        currentMemberships: Collection<MemoryGalaxyMembershipEntity>,
    ): Boolean =
        semanticallyEquals(
            decode(afterJson),
            snapshot(currentGalaxies, currentMemberships),
        )

    fun semanticallyEquals(
        expected: GalaxyChangeSnapshot,
        current: GalaxyChangeSnapshot,
    ): Boolean = semanticallyEquals(expected, current, ignoreRevision = false)

    fun semanticallyEqualsIgnoringRevision(
        expected: GalaxyChangeSnapshot,
        current: GalaxyChangeSnapshot,
    ): Boolean = semanticallyEquals(expected, current, ignoreRevision = true)

    private fun semanticallyEquals(
        expected: GalaxyChangeSnapshot,
        current: GalaxyChangeSnapshot,
        ignoreRevision: Boolean,
    ): Boolean {
        val leftGalaxies =
            expected.galaxies.sortedBy { it.id }.map { semanticGalaxy(it, ignoreRevision) }
        val rightGalaxies =
            current.galaxies.sortedBy { it.id }.map { semanticGalaxy(it, ignoreRevision) }
        if (leftGalaxies != rightGalaxies) return false

        val leftMemberships =
            expected.memberships.sortedWith(compareBy({ it.galaxyId }, { it.atomId })).map(::semanticMembership)
        val rightMemberships =
            current.memberships.sortedWith(compareBy({ it.galaxyId }, { it.atomId })).map(::semanticMembership)
        return leftMemberships == rightMemberships &&
            expected.aliases.sortedWith(compareBy({ it.galaxyId }, { it.aliasKey })) ==
            current.aliases.sortedWith(compareBy({ it.galaxyId }, { it.aliasKey })) &&
            expected.lineage.sortedWith(compareBy({ it.parentId }, { it.childId }, { it.changeId })) ==
            current.lineage.sortedWith(compareBy({ it.parentId }, { it.childId }, { it.changeId }))
    }

    /*
     * updated_at is a write timestamp, not organization meaning. Revision is compared on Galaxy,
     * and every other persisted semantic field remains part of the equality check. Membership has
     * no revision, so only its updated_at is ignored; created_at, role, origin, lock and confidence
     * still participate. This is the only timestamp drift intentionally ignored by undo conflict checks.
     */
    private fun semanticGalaxy(
        value: MemoryGalaxyEntity,
        ignoreRevision: Boolean,
    ): MemoryGalaxyEntity =
        value.copy(
            updatedAt = 0L,
            revision = if (ignoreRevision) 0 else value.revision,
        )

    private fun semanticMembership(value: MemoryGalaxyMembershipEntity): MemoryGalaxyMembershipEntity =
        value.copy(updatedAt = 0L)
}
