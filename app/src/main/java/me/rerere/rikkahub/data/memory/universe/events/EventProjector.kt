package me.rerere.rikkahub.data.memory.universe.events

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

data class EventAtomSource(
    val id: String,
    val memoryId: String,
    val createdAt: Long,
    val occurredAt: Long? = null,
    val sourceKind: String? = null,
    val sourceRef: String? = null,
    val pinned: Boolean = false,
    val importance: Double? = null,
    val relations: List<String> = emptyList(),
)

data class EventRecallSource(
    val traceId: String,
    val atomId: String,
    val injected: Boolean,
    val lexicalScore: Double,
    val relationScore: Double,
    val stateAtSelection: String?,
    val mode: String,
    val createdAt: Long,
    val destination: String,
    val query: String,
    val conversationId: String? = null,
)

data class EventGalaxySnapshot(
    val galaxies: List<EventGalaxyRef> = emptyList(),
    val memberships: List<EventMembershipRef> = emptyList(),
)

data class EventGalaxyRef(
    val id: String,
    val status: String,
)

data class EventMembershipRef(
    val atomId: String,
    val galaxyId: String,
)

data class EventGalaxyChangeSource(
    val id: String,
    val kind: String,
    val actorKind: String,
    val actorId: String,
    val reason: String?,
    val before: EventGalaxySnapshot,
    val after: EventGalaxySnapshot,
    val affectedAtomCount: Int,
    val createdAt: Long,
    val proposalKind: String? = null,
    val undoOfChangeId: String? = null,
)

data class EventAtomAuditSource(
    val id: String,
    val action: String,
    val actorId: String,
    val executionSource: String,
    val sourceRef: String?,
    val targetRef: String?,
    val result: String,
    val detail: String?,
    val occurredAt: Long,
)

data class EventProjectorInput(
    val memoryId: String,
    val now: Long,
    val atoms: List<EventAtomSource> = emptyList(),
    val recalls: List<EventRecallSource> = emptyList(),
    val changes: List<EventGalaxyChangeSource> = emptyList(),
    val audits: List<EventAtomAuditSource> = emptyList(),
    val usSeedGalaxyId: String? = null,
)

data class ProjectedUniverseEvent(
    val id: String,
    val memoryId: String,
    val kind: UniverseEventKind,
    val subjectKind: String,
    val subjectId: String,
    val relatedIds: List<String>,
    val occurredAt: Long,
    val sourceKind: String,
    val sourceId: String,
    val intensity: Double,
    val payloadJson: String,
)

object EventProjector {
    fun project(input: EventProjectorInput): List<ProjectedUniverseEvent> {
        val atoms =
            input.atoms
                .asSequence()
                .filter { it.memoryId == input.memoryId }
                .distinctBy { it.id }
                .sortedWith(compareBy<EventAtomSource>({ it.createdAt }, { it.id }))
                .toList()
        val realRecalls =
            input.recalls
                .asSequence()
                .filter { it.destination != RECALL_INSPECTOR }
                .distinctBy { it.traceId to it.atomId }
                .toList()
        val changes =
            input.changes
                .distinctBy { it.id }
                .sortedWith(compareBy<EventGalaxyChangeSource>({ it.createdAt }, { it.id }))
        val audits =
            input.audits
                .distinctBy { it.id }
                .sortedWith(compareBy<EventAtomAuditSource>({ it.occurredAt }, { it.id }))

        val events = buildList {
            addAll(projectIgniteAndStarburst(input.memoryId, atoms))
            changes.forEach { change ->
                projectGalaxyBorn(input.memoryId, change)?.let(::add)
                projectCapture(input.memoryId, change)?.let(::add)
            }

            // Retain the filtered source boundaries now so later P6 slices add recall/audit events
            // without changing the pure projector contract.
            realRecalls.size
            audits.size
        }

        return events
            .distinctBy { it.id }
            .sortedWith(compareBy<ProjectedUniverseEvent>({ it.occurredAt }, { it.id }))
    }

    private fun projectIgniteAndStarburst(
        memoryId: String,
        atoms: List<EventAtomSource>,
    ): List<ProjectedUniverseEvent> {
        val grouped =
            atoms.mapNotNull { atom ->
                atom.normalizedSource()?.let { source ->
                    StarburstKey(source, atom.createdAt.floorHour()) to atom
                }
            }.groupBy({ it.first }, { it.second })

        val starbursts =
            grouped
                .filterValues { it.size >= STARBURST_THRESHOLD }
                .toSortedMap(compareBy<StarburstKey>({ it.hourBucket }, { it.source }))
        val suppressed = starbursts.values.flatten().mapTo(hashSetOf()) { it.id }

        val events = mutableListOf<ProjectedUniverseEvent>()
        starbursts.forEach { (key, rows) ->
            val ordered = rows.sortedWith(compareBy<EventAtomSource>({ it.createdAt }, { it.id }))
            val ids = ordered.map { it.id }
            events +=
                ProjectedUniverseEvent(
                    id = "starburst:${key.source}:${key.hourBucket}",
                    memoryId = memoryId,
                    kind = UniverseEventKind.STARBURST,
                    subjectKind = "SOURCE",
                    subjectId = key.source,
                    relatedIds = ids,
                    occurredAt = ordered.maxOf { it.createdAt },
                    sourceKind = SOURCE_ATOM,
                    sourceId = ids.first(),
                    intensity = intensityFor(UniverseEventKind.STARBURST, ids.size),
                    payloadJson =
                        payload(
                            "source" to JsonPrimitive(key.source),
                            "atomIds" to ids.jsonArray(),
                            "count" to JsonPrimitive(ids.size),
                            "hourBucket" to JsonPrimitive(key.hourBucket),
                        ),
                )
        }

        atoms.filterNot { it.id in suppressed }.forEach { atom ->
            events +=
                ProjectedUniverseEvent(
                    id = "ignite:${atom.id}",
                    memoryId = memoryId,
                    kind = UniverseEventKind.IGNITE,
                    subjectKind = "ATOM",
                    subjectId = atom.id,
                    relatedIds = emptyList(),
                    occurredAt = atom.createdAt,
                    sourceKind = SOURCE_ATOM,
                    sourceId = atom.id,
                    intensity = intensityFor(UniverseEventKind.IGNITE, 1),
                    payloadJson =
                        payload(
                            "atomId" to JsonPrimitive(atom.id),
                            "createdAt" to JsonPrimitive(atom.createdAt),
                            "sourceKind" to JsonPrimitive(atom.sourceKind ?: "UNKNOWN"),
                            "sourceRef" to JsonPrimitive(atom.sourceRef ?: ""),
                        ),
                )
        }
        return events
    }

    private fun projectGalaxyBorn(
        memoryId: String,
        change: EventGalaxyChangeSource,
    ): ProjectedUniverseEvent? {
        val qualifies =
            change.kind == "CREATE" ||
                (change.kind == "ACCEPT_PROPOSAL" && change.proposalKind == "BIRTH")
        if (!qualifies) return null

        val beforeIds = change.before.galaxies.mapTo(hashSetOf()) { it.id }
        val born =
            change.after.galaxies
                .filter { it.status == ACTIVE && it.id !in beforeIds }
                .map { it.id }
                .sorted()
        if (born.isEmpty()) return null

        return ProjectedUniverseEvent(
            id = "galaxy-born:${change.id}",
            memoryId = memoryId,
            kind = UniverseEventKind.GALAXY_BORN,
            subjectKind = "GALAXY",
            subjectId = born.first(),
            relatedIds = born.drop(1),
            occurredAt = change.createdAt,
            sourceKind = SOURCE_CHANGE,
            sourceId = change.id,
            intensity = intensityFor(UniverseEventKind.GALAXY_BORN, born.size),
            payloadJson =
                payload(
                    "galaxyIds" to born.jsonArray(),
                    "actorKind" to JsonPrimitive(change.actorKind),
                    "actorId" to JsonPrimitive(change.actorId),
                    "reason" to JsonPrimitive(change.reason ?: ""),
                    "proposalKind" to JsonPrimitive(change.proposalKind ?: ""),
                ),
        )
    }

    private fun projectCapture(
        memoryId: String,
        change: EventGalaxyChangeSource,
    ): ProjectedUniverseEvent? {
        if (change.kind != "ASSIGN") return null

        val beforeActiveGalaxies =
            change.before.galaxies.filter { it.status == ACTIVE }.mapTo(hashSetOf()) { it.id }
        val afterActiveGalaxies =
            change.after.galaxies.filter { it.status == ACTIVE }.mapTo(hashSetOf()) { it.id }
        val beforeActiveMemberships =
            change.before.memberships
                .filter { it.galaxyId in beforeActiveGalaxies }
                .mapTo(hashSetOf()) { it.atomId to it.galaxyId }
        val afterActiveMemberships =
            change.after.memberships
                .filter { it.galaxyId in afterActiveGalaxies }
                .mapTo(hashSetOf()) { it.atomId to it.galaxyId }
        val beforeActiveAtoms = beforeActiveMemberships.mapTo(hashSetOf()) { it.first }
        val newlyAssigned = afterActiveMemberships - beforeActiveMemberships
        val capturedAtoms =
            newlyAssigned
                .asSequence()
                .map { it.first }
                .filter { it !in beforeActiveAtoms }
                .distinct()
                .sorted()
                .toList()
        if (capturedAtoms.isEmpty()) return null

        val capturedSet = capturedAtoms.toSet()
        val targetGalaxies =
            newlyAssigned
                .asSequence()
                .filter { it.first in capturedSet }
                .map { it.second }
                .distinct()
                .sorted()
                .toList()
        if (targetGalaxies.isEmpty()) return null

        return ProjectedUniverseEvent(
            // Batch ASSIGN intentionally maps to one visible event. The change id is the stable batch identity.
            id = "capture:${change.id}",
            memoryId = memoryId,
            kind = UniverseEventKind.CAPTURE,
            subjectKind = "GALAXY",
            subjectId = targetGalaxies.first(),
            relatedIds = capturedAtoms,
            occurredAt = change.createdAt,
            sourceKind = SOURCE_CHANGE,
            sourceId = change.id,
            intensity = intensityFor(UniverseEventKind.CAPTURE, capturedAtoms.size),
            payloadJson =
                payload(
                    "atomIds" to capturedAtoms.jsonArray(),
                    "galaxyIds" to targetGalaxies.jsonArray(),
                    "count" to JsonPrimitive(capturedAtoms.size),
                    "actorKind" to JsonPrimitive(change.actorKind),
                    "actorId" to JsonPrimitive(change.actorId),
                    "reason" to JsonPrimitive(change.reason ?: ""),
                ),
        )
    }

    internal fun intensityFor(
        kind: UniverseEventKind,
        count: Int,
    ): Double =
        when (kind) {
            UniverseEventKind.IGNITE -> 0.35
            UniverseEventKind.STARBURST -> (0.55 + count.coerceAtMost(9) * 0.05).coerceIn(0.0, 1.0)
            UniverseEventKind.GALAXY_BORN -> (0.75 + count.coerceAtMost(2) * 0.05).coerceIn(0.0, 1.0)
            UniverseEventKind.CAPTURE -> (0.4 + count.coerceAtMost(6) * 0.07).coerceIn(0.0, 1.0)
            UniverseEventKind.COMET -> 0.7
            UniverseEventKind.FLARE -> 0.65
            UniverseEventKind.LENS -> 0.6
            UniverseEventKind.GALAXY_MERGE -> 0.95
            UniverseEventKind.GALAXY_SPLIT -> 0.9
            UniverseEventKind.GALAXY_UNMERGE -> 0.8
            UniverseEventKind.GALAXY_UNSPLIT -> 0.8
            UniverseEventKind.ATOM_SPLIT -> 0.75
            UniverseEventKind.ATOM_MERGE -> 0.75
            UniverseEventKind.ANNIVERSARY -> 0.5
        }

    private fun EventAtomSource.normalizedSource(): String? {
        val ref = sourceRef?.takeIf { it.isNotBlank() } ?: return null
        return when (sourceKind?.uppercase()) {
            "CHAT" -> "chat:" + ref.substringBefore('#')
            "MARKDOWN" -> "markdown:$ref"
            else -> null
        }
    }

    private fun Long.floorHour(): Long = this / HOUR_MS

    private fun List<String>.jsonArray() = JsonArray(map(::JsonPrimitive))

    private fun payload(vararg values: Pair<String, JsonElement>): String =
        buildJsonObject {
            values.forEach { (key, value) -> put(key, value) }
        }.toString()

    private data class StarburstKey(
        val source: String,
        val hourBucket: Long,
    )

    private const val ACTIVE = "ACTIVE"
    private const val SOURCE_ATOM = "ATOM"
    private const val SOURCE_CHANGE = "CHANGE"
    private const val RECALL_INSPECTOR = "RECALL_INSPECTOR"
    private const val STARBURST_THRESHOLD = 5
    private const val HOUR_MS = 60L * 60 * 1000
}
