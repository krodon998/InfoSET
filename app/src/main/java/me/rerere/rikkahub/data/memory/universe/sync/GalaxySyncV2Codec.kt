package me.rerere.rikkahub.data.memory.universe.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.memory.universe.GalaxyChangeCodec

internal const val GALAXY_SYNC_V2_SCHEMA_VERSION = 2

@Serializable
internal data class GalaxySyncFileV2(
    val schemaVersion: Int = GALAXY_SYNC_V2_SCHEMA_VERSION,
    val galaxy: MemoryGalaxyEntity,
    val memberships: List<MemoryGalaxyMembershipEntity> = emptyList(),
    val aliases: List<MemoryGalaxyAliasEntity> = emptyList(),
)

@Serializable
internal data class GalaxyChangeRecordV2(
    val id: String,
    val memoryId: String,
    val kind: String,
    val actorKind: String,
    val actorId: String,
    val reason: String? = null,
    val basisJson: String? = null,
    val beforeJson: String,
    val afterJson: String,
    val galaxyIdsJson: String,
    val affectedAtomCount: Int,
    val proposalId: String? = null,
    val undoOfChangeId: String? = null,
    val undoneByChangeId: String? = null,
    val createdAt: Long,
) {
    fun toEntity(): MemoryGalaxyChangeEntity =
        MemoryGalaxyChangeEntity(
            id = id,
            memoryId = memoryId,
            kind = kind,
            actorKind = actorKind,
            actorId = actorId,
            reason = reason,
            basisJson = basisJson,
            beforeJson = beforeJson,
            afterJson = afterJson,
            galaxyIdsJson = galaxyIdsJson,
            affectedAtomCount = affectedAtomCount,
            proposalId = proposalId,
            undoOfChangeId = undoOfChangeId,
            undoneByChangeId = undoneByChangeId,
            createdAt = createdAt,
        )

    companion object {
        fun fromEntity(value: MemoryGalaxyChangeEntity): GalaxyChangeRecordV2 =
            GalaxyChangeRecordV2(
                id = value.id,
                memoryId = value.memoryId,
                kind = value.kind,
                actorKind = value.actorKind,
                actorId = value.actorId,
                reason = value.reason,
                basisJson = value.basisJson,
                beforeJson = value.beforeJson,
                afterJson = value.afterJson,
                galaxyIdsJson = value.galaxyIdsJson,
                affectedAtomCount = value.affectedAtomCount,
                proposalId = value.proposalId,
                undoOfChangeId = value.undoOfChangeId,
                undoneByChangeId = value.undoneByChangeId,
                createdAt = value.createdAt,
            )
    }
}

@Serializable
internal data class GalaxyChangeSyncFileV2(
    val schemaVersion: Int = GALAXY_SYNC_V2_SCHEMA_VERSION,
    val change: GalaxyChangeRecordV2,
)

@Serializable
internal data class GalaxySyncConflictPayload(
    val local: GalaxySyncFileV2,
    val remote: GalaxySyncFileV2,
)

@Serializable
enum class GalaxySyncConflictChoice {
    KEEP_LOCAL,
    TAKE_REMOTE,
    UNION_MEMBERSHIPS,
}

internal object GalaxySyncV2Layout {
    const val ROOT_LABEL = "星系与归属.v2"
    const val CHECKPOINT_NAMESPACE = "galaxy-v2"

    fun galaxyRelativePath(galaxyId: String): String = "galaxies/${safeFileId(galaxyId)}.json"

    fun changeRelativePath(changeId: String): String = "changes/${safeFileId(changeId)}.json"

    fun checkpointKey(
        library: String,
        bindingId: String,
        pathPrefix: String?,
        branch: String,
        path: String,
    ): String {
        require(library.isNotBlank()) { "library must not be blank" }
        require(bindingId.isNotBlank()) { "bindingId must not be blank" }
        require(branch.isNotBlank()) { "branch must not be blank" }
        require(path.isNotBlank()) { "path must not be blank" }
        val prefix = pathPrefix?.trim('/')?.takeIf { it.isNotEmpty() }
        return buildList {
            add(CHECKPOINT_NAMESPACE)
            add(library)
            add(bindingId)
            prefix?.let(::add)
            add(branch)
            add(path.trimStart('/'))
        }.joinToString("/")
    }

    private fun safeFileId(id: String): String =
        id.trim().also {
            require(it.isNotEmpty() && '/' !in it && '\\' !in it) { "sync id must be a single path segment" }
        }
}

internal class GalaxySyncV2Codec(
    private val json: Json =
        Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        },
) {
    private val changeCodec = GalaxyChangeCodec(json)

    fun galaxyFile(
        galaxy: MemoryGalaxyEntity,
        memberships: Collection<MemoryGalaxyMembershipEntity>,
        aliases: Collection<MemoryGalaxyAliasEntity>,
    ): GalaxySyncFileV2 =
        normalize(
            GalaxySyncFileV2(
                galaxy = galaxy,
                memberships = memberships.toList(),
                aliases = aliases.toList(),
            )
        )

    fun encodeGalaxy(value: GalaxySyncFileV2): String = json.encodeToString(normalize(value))

    fun decodeGalaxy(value: String): GalaxySyncFileV2 =
        normalize(json.decodeFromString<GalaxySyncFileV2>(value)).also(::requireV2)

    fun changeFile(value: MemoryGalaxyChangeEntity): GalaxyChangeSyncFileV2 =
        normalize(GalaxyChangeSyncFileV2(change = GalaxyChangeRecordV2.fromEntity(value)))

    // changeFile has already normalized both snapshots. Avoid a second decode/encode pass.
    fun encodeChangeEntity(value: MemoryGalaxyChangeEntity): String = json.encodeToString(changeFile(value))

    fun encodeChange(value: GalaxyChangeSyncFileV2): String = json.encodeToString(normalize(value))

    fun decodeChange(value: String): GalaxyChangeSyncFileV2 =
        normalize(json.decodeFromString<GalaxyChangeSyncFileV2>(value)).also(::requireV2)

    private fun normalize(value: GalaxySyncFileV2): GalaxySyncFileV2 {
        requireV2(value)
        require(value.galaxy.memoryId.isNotBlank()) { "galaxy memoryId must not be blank" }
        require(value.memberships.all { it.galaxyId == value.galaxy.id }) {
            "membership galaxyId must match sync galaxy"
        }
        require(value.aliases.all { it.galaxyId == value.galaxy.id && it.memoryId == value.galaxy.memoryId }) {
            "alias must belong to sync galaxy and library"
        }
        return value.copy(
            memberships = value.memberships.sortedWith(compareBy({ it.galaxyId }, { it.atomId })),
            aliases = value.aliases.sortedWith(compareBy({ it.galaxyId }, { it.aliasKey })),
        )
    }

    private fun normalize(value: GalaxyChangeSyncFileV2): GalaxyChangeSyncFileV2 {
        requireV2(value)
        val change = value.change
        require(change.id.isNotBlank() && change.memoryId.isNotBlank())
        return value.copy(
            change =
            change.copy(
                basisJson = canonicalSyncBasis(change.basisJson),
                beforeJson = normalizeSnapshot(change.beforeJson),
                afterJson = normalizeSnapshot(change.afterJson),
            )
        )
    }

    private fun canonicalSyncBasis(value: String?): String? {
        if (value == null) return null
        val parsed = runCatching { json.parseToJsonElement(value).jsonObject }.getOrNull() ?: return value
        return JsonObject(parsed.filterKeys { it != "syncedFrom" }.toSortedMap()).toString()
    }

    private fun normalizeSnapshot(value: String): String = changeCodec.encode(changeCodec.decode(value))

    private fun requireV2(value: GalaxySyncFileV2) {
        require(value.schemaVersion == GALAXY_SYNC_V2_SCHEMA_VERSION) {
            "unsupported galaxy sync schema ${value.schemaVersion}"
        }
    }

    private fun requireV2(value: GalaxyChangeSyncFileV2) {
        require(value.schemaVersion == GALAXY_SYNC_V2_SCHEMA_VERSION) {
            "unsupported galaxy change sync schema ${value.schemaVersion}"
        }
    }
}
