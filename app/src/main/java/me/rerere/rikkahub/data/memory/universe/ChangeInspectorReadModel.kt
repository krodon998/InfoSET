package me.rerere.rikkahub.data.memory.universe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity

internal enum class ChangeActorFilter {
    ALL,
    USER,
    AIRE,
    AUTO,
    MIGRATION_SYNC,
    UNDOABLE,
}

internal data class InspectorGalaxyState(
    val id: String,
    val name: String,
    val description: String?,
    val lockLevel: String,
    val status: String,
)

internal data class InspectorLineageEdge(
    val parentId: String,
    val childId: String,
    val kind: String,
)

internal data class InspectorChangeItem(
    val id: String,
    val kind: String,
    val actorKind: String,
    val actorId: String,
    val headline: String,
    val actorLabel: String,
    val executionSource: String,
    val reason: String?,
    val basisLines: List<String>,
    val affectedAtomCount: Int,
    val createdAt: Long,
    val undoable: Boolean,
    val undone: Boolean,
    val beforeGalaxies: List<InspectorGalaxyState>,
    val afterGalaxies: List<InspectorGalaxyState>,
    val addedAtomIds: List<String>,
    val removedAtomIds: List<String>,
    val lineage: List<InspectorLineageEdge>,
    val conversationIds: List<String>,
    val technicalInfo: Map<String, String>,
)

internal data class InspectorChangePage(
    val page: Int,
    val items: List<InspectorChangeItem>,
    val hasMore: Boolean,
)

internal class ChangeInspectorReadModel(
    private val service: MemoryGalaxyService,
) {
    private val codec = GalaxyChangeCodec()
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    suspend fun loadPage(
        library: String,
        filter: ChangeActorFilter = ChangeActorFilter.ALL,
        galaxyId: String? = null,
        atomId: String? = null,
        page: Int = 0,
        pageSize: Int = PAGE_SIZE,
    ): InspectorChangePage {
        require(page >= 0)
        require(pageSize in 1..PAGE_SIZE)

        val wantedStart = page * pageSize
        val wantedEndExclusive = wantedStart + pageSize
        val wantedWithSentinel = wantedEndExclusive + 1
        val matched = ArrayList<InspectorChangeItem>(wantedWithSentinel)
        var sourcePage = 0

        while (matched.size < wantedWithSentinel) {
            val batch =
                service.history(
                    library = library,
                    galaxyId = galaxyId,
                    atomId = atomId,
                    page = sourcePage,
                    pageSize = SOURCE_PAGE_SIZE,
                )
            if (batch.isEmpty()) break
            batch.asSequence()
                .map(::toItem)
                .filter { it.matches(filter) }
                .forEach { item ->
                    if (matched.size < wantedWithSentinel) matched += item
                }
            if (batch.size < SOURCE_PAGE_SIZE) break
            sourcePage += 1
        }

        return InspectorChangePage(
            page = page,
            items = matched.drop(wantedStart).take(pageSize),
            hasMore = matched.size > wantedEndExclusive,
        )
    }

    suspend fun loadById(
        library: String,
        changeId: String,
    ): InspectorChangeItem? =
        service.change(library, changeId)?.let(::toItem)

    fun toItem(change: MemoryGalaxyChangeEntity): InspectorChangeItem {
        val before = runCatching { codec.decode(change.beforeJson) }.getOrElse { emptySnapshot() }
        val after = runCatching { codec.decode(change.afterJson) }.getOrElse { emptySnapshot() }
        val narration = ChangeNarrator.narrate(change, before, after)
        val beforeMemberships = before.memberships.associateBy { it.galaxyId to it.atomId }
        val afterMemberships = after.memberships.associateBy { it.galaxyId to it.atomId }
        val added =
            afterMemberships
                .filter { (key, value) -> beforeMemberships[key] != value }
                .values
                .map { it.atomId }
                .distinct()
        val removed =
            beforeMemberships
                .filter { (key, value) -> afterMemberships[key] != value }
                .values
                .map { it.atomId }
                .distinct()
        val oldLineage = before.lineage.toSet()
        val lineage =
            after.lineage
                .filterNot { it in oldLineage }
                .map { InspectorLineageEdge(it.parentId, it.childId, it.kind) }

        val semanticChanged =
            before.galaxies != after.galaxies ||
                before.memberships != after.memberships ||
                before.aliases != after.aliases ||
                before.lineage != after.lineage

        return InspectorChangeItem(
            id = change.id,
            kind = change.kind,
            actorKind = change.actorKind,
            actorId = change.actorId,
            headline = narration.headline,
            actorLabel = narration.actorLabel,
            executionSource = narration.executionSource,
            reason = change.reason,
            basisLines = narration.basisLines,
            affectedAtomCount = change.affectedAtomCount,
            createdAt = change.createdAt,
            undoable =
            change.undoneByChangeId == null &&
                semanticChanged &&
                change.kind.uppercase() !in NON_UNDOABLE_KINDS,
            undone = change.undoneByChangeId != null,
            beforeGalaxies = before.galaxies.map(::galaxyState),
            afterGalaxies = after.galaxies.map(::galaxyState),
            addedAtomIds = added,
            removedAtomIds = removed,
            lineage = lineage,
            conversationIds = conversationIds(change.basisJson),
            technicalInfo = technicalInfo(change),
        )
    }

    private fun InspectorChangeItem.matches(filter: ChangeActorFilter): Boolean =
        when (filter) {
            ChangeActorFilter.ALL -> true
            ChangeActorFilter.USER -> actorKind.equals("USER", ignoreCase = true)
            ChangeActorFilter.AIRE -> actorKind.equals("AIRE", ignoreCase = true)
            ChangeActorFilter.AUTO -> actorKind.equals("AUTO", ignoreCase = true)
            ChangeActorFilter.MIGRATION_SYNC ->
                actorKind.equals("MIGRATION", ignoreCase = true) ||
                    actorKind.equals("SYNC", ignoreCase = true) ||
                    kind.startsWith("SYNC_", ignoreCase = true)
            ChangeActorFilter.UNDOABLE -> undoable
        }

    private fun galaxyState(row: me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity) =
        InspectorGalaxyState(
            id = row.id,
            name = row.name,
            description = row.description,
            lockLevel = row.lockLevel,
            status = row.status,
        )

    private fun conversationIds(raw: String?): List<String> {
        val root = parseObject(raw) ?: return emptyList()
        val result = linkedSetOf<String>()
        collectByKey(root, CONVERSATION_KEYS, result)
        return result.toList()
    }

    private fun technicalInfo(change: MemoryGalaxyChangeEntity): Map<String, String> =
        buildMap {
            put("changeId", change.id)
            change.proposalId?.let { put("proposalId", it) }
            put("actorId", change.actorId)
            change.undoOfChangeId?.let { put("undoOfChangeId", it) }
            change.undoneByChangeId?.let { put("undoneByChangeId", it) }
            parseObject(change.basisJson)?.let { root ->
                collectTechnical(root, this)
            }
        }

    private fun collectTechnical(
        element: JsonElement,
        output: MutableMap<String, String>,
        path: String = "",
    ) {
        when (element) {
            is JsonObject ->
                element.forEach { (key, value) ->
                    val nextPath = if (path.isBlank()) key else "$path.$key"
                    if (key.lowercase() in TECHNICAL_KEYS) {
                        primitiveText(value)?.let { output[nextPath] = it }
                    } else {
                        collectTechnical(value, output, nextPath)
                    }
                }
            is JsonArray -> element.forEachIndexed { index, value -> collectTechnical(value, output, "$path[$index]") }
            else -> Unit
        }
    }

    private fun collectByKey(
        element: JsonElement,
        keys: Set<String>,
        output: MutableSet<String>,
    ) {
        when (element) {
            is JsonObject ->
                element.forEach { (key, value) ->
                    if (key.lowercase() in keys) {
                        when (value) {
                            is JsonPrimitive -> value.content.takeIf(String::isNotBlank)?.let(output::add)
                            is JsonArray ->
                                value.forEach { child ->
                                    (child as? JsonPrimitive)?.content?.takeIf(String::isNotBlank)?.let(output::add)
                                }
                            else -> Unit
                        }
                    }
                    collectByKey(value, keys, output)
                }
            is JsonArray -> element.forEach { collectByKey(it, keys, output) }
            is JsonPrimitive -> {
                val nested = parseObject(element.content)
                if (nested != null) collectByKey(nested, keys, output)
            }
        }
    }

    private fun parseObject(raw: String?): JsonObject? =
        raw?.takeIf(String::isNotBlank)?.let {
            runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull()
        }

    private fun primitiveText(value: JsonElement): String? =
        (value as? JsonPrimitive)?.content?.takeIf(String::isNotBlank)

    private fun emptySnapshot() =
        GalaxyChangeSnapshot(
            galaxies = emptyList(),
            memberships = emptyList(),
        )

    private companion object {
        const val PAGE_SIZE = 20
        const val SOURCE_PAGE_SIZE = 100

        val NON_UNDOABLE_KINDS =
            setOf(
                "ACCEPT_PROPOSAL",
                "REJECT_PROPOSAL",
                "FOLLOW_ATOM_ID",
                "UNDO",
                "MIGRATION",
            )

        val CONVERSATION_KEYS =
            setOf(
                "conversation_id",
                "conversationid",
                "conversation_ids",
                "conversationids",
            )

        val TECHNICAL_KEYS =
            setOf(
                "binding",
                "binding_id",
                "branch",
                "path",
                "local_hash",
                "remote_hash",
                "source_id",
                "sourceid",
                "trace_id",
                "traceid",
            )
    }
}
