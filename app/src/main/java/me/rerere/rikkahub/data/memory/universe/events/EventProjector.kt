package me.rerere.rikkahub.data.memory.universe.events

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max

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
    val redirectToId: String? = null,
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
    val galaxyIds: List<String> = emptyList(),
    val proposalId: String? = null,
    val proposalKind: String? = null,
    val undoOfChangeId: String? = null,
    val undoOfKind: String? = null,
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

data class EventHistorySource(
    val kind: UniverseEventKind,
    val subjectId: String,
    val relatedIds: List<String> = emptyList(),
    val occurredAt: Long,
)

data class EventProjectorInput(
    val memoryId: String,
    val now: Long,
    val fromInclusive: Long = Long.MIN_VALUE,
    val atoms: List<EventAtomSource> = emptyList(),
    val atomFacts: List<EventAtomSource> = emptyList(),
    val recalls: List<EventRecallSource> = emptyList(),
    val changes: List<EventGalaxyChangeSource> = emptyList(),
    val audits: List<EventAtomAuditSource> = emptyList(),
    val currentMemberships: List<EventMembershipRef> = emptyList(),
    val usSeedGalaxyId: String? = null,
    val existingEvents: List<EventHistorySource> = emptyList(),
    val zoneId: String = "UTC",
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
        val allAtoms =
            (input.atomFacts + atoms)
                .asSequence()
                .filter { it.memoryId == input.memoryId }
                .distinctBy { it.id }
                .sortedWith(compareBy<EventAtomSource>({ it.createdAt }, { it.id }))
                .toList()
        val atomsById = allAtoms.associateBy { it.id }
        val realRecalls =
            input.recalls
                .asSequence()
                .filter { it.injected }
                .filter { it.destination != RECALL_INSPECTOR }
                .distinctBy { it.traceId to it.atomId }
                .sortedWith(compareBy<EventRecallSource>({ it.createdAt }, { it.traceId }, { it.atomId }))
                .toList()
        val changes =
            input.changes
                .distinctBy { it.id }
                .sortedWith(compareBy<EventGalaxyChangeSource>({ it.createdAt }, { it.id }))
        val audits =
            input.audits
                .filter { it.result == SUCCEEDED }
                .distinctBy { it.id }
                .sortedWith(compareBy<EventAtomAuditSource>({ it.occurredAt }, { it.id }))

        val events = buildList {
            addAll(projectIgniteAndStarburst(input.memoryId, atoms, audits))
            addAll(projectGalaxyEvents(input.memoryId, changes))
            addAll(projectRecallEvents(input, atomsById, realRecalls))
            addAll(projectAtomAuditEvents(input.memoryId, audits))
            addAll(projectAnniversaries(input, allAtoms))
        }

        return events
            .distinctBy { it.id }
            .sortedWith(compareBy<ProjectedUniverseEvent>({ it.occurredAt }, { it.id }))
    }

    private fun projectIgniteAndStarburst(
        memoryId: String,
        atoms: List<EventAtomSource>,
        audits: List<EventAtomAuditSource>,
    ): List<ProjectedUniverseEvent> {
        val creationAuditByAtom =
            audits
                .asSequence()
                .filter { it.action in CREATION_AUDIT_ACTIONS && !it.targetRef.isNullOrBlank() }
                .groupBy { requireNotNull(it.targetRef) }
                .mapValues { (_, rows) ->
                    rows.maxWith(compareBy<EventAtomAuditSource>({ it.occurredAt }, { it.id }))
                }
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
            val audit = creationAuditByAtom[atom.id]
            val creatorType =
                when {
                    audit?.action == "memory_atom_consolidate_create" -> "BACKGROUND_CONSOLIDATION"
                    audit != null -> audit.executionSource
                    atom.sourceKind?.uppercase() == "MARKDOWN" -> "MARKDOWN"
                    atom.sourceKind?.uppercase() == "CHAT" -> "CHAT_SOURCE"
                    else -> "UNKNOWN"
                }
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
                        "creatorType" to JsonPrimitive(creatorType),
                        "actorId" to JsonPrimitive(audit?.actorId ?: ""),
                        "auditId" to JsonPrimitive(audit?.id ?: ""),
                    ),
                )
        }
        return events
    }

    private fun projectGalaxyEvents(
        memoryId: String,
        changes: List<EventGalaxyChangeSource>,
    ): List<ProjectedUniverseEvent> {
        val reducer = GalaxyEvents(memoryId)
        for (change in changes) reducer.add(change)
        return reducer.finish()
    }

    /** Project each undo snapshot once, retaining the small event and its cross-page cancellation keys. */
    internal class GalaxyEvents(private val memoryId: String) {
        private val undone = hashSetOf<String>()
        private val births = hashSetOf<String>()
        private val events = mutableListOf<Pair<ProjectedUniverseEvent, String?>>()
        var latest: Long? = null
            private set

        fun add(change: EventGalaxyChangeSource) {
            latest = maxOf(latest ?: change.createdAt, change.createdAt)
            change.undoOfChangeId?.let(undone::add)
            if (change.kind == "ACCEPT_PROPOSAL" && change.proposalKind == "BIRTH") {
                change.proposalId?.let(births::add)
            }
            val event = when (change.kind) {
                "CREATE", "ACCEPT_PROPOSAL" -> projectGalaxyBorn(memoryId, change)
                "ASSIGN" -> projectCapture(memoryId, change)
                "MERGE", "SPLIT", "SPIN_OFF" -> projectGalaxyMergeOrSplit(memoryId, change)
                "UNDO" -> projectGalaxyUndo(memoryId, change)
                else -> null
            } ?: return
            events.add(event to change.proposalId?.takeIf { change.kind == "CREATE" })
        }

        fun finish(): List<ProjectedUniverseEvent> = events.mapNotNull { (event, proposal) ->
            if (event.kind == UniverseEventKind.GALAXY_UNMERGE || event.kind == UniverseEventKind.GALAXY_UNSPLIT ||
                (event.sourceId !in undone && proposal !in births)) event else null
        }
    }

    private fun projectGalaxyBorn(
        memoryId: String,
        change: EventGalaxyChangeSource,
    ): ProjectedUniverseEvent? {
        val qualifies =
            change.kind == "CREATE" ||
                (change.kind == "ACCEPT_PROPOSAL" && change.proposalKind == "BIRTH")
        if (!qualifies) return null
        if (change.before.galaxies.any { it.status in NON_ANIMATED_STATUSES }) return null

        val born =
            when (change.kind) {
                "CREATE" -> {
                    val beforeIds = change.before.galaxies.mapTo(hashSetOf()) { it.id }
                    change.after.galaxies
                        .filter { it.status == ACTIVE && it.id !in beforeIds }
                        .map { it.id }
                        .sorted()
                }
                else ->
                    change.galaxyIds
                        .ifEmpty { change.after.galaxies.map { it.id } }
                        .distinct()
                        .sorted()
            }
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

    private fun projectGalaxyMergeOrSplit(
        memoryId: String,
        change: EventGalaxyChangeSource,
    ): ProjectedUniverseEvent? {
        if (change.kind !in setOf("MERGE", "SPLIT", "SPIN_OFF")) return null
        if (change.before.galaxies.any { it.status in NON_ANIMATED_STATUSES }) return null

        return if (change.kind == "MERGE") {
            val mergedSources =
                change.after.galaxies
                    .filter { it.status == "MERGED" && it.redirectToId != null }
                    .sortedBy { it.id }
            val target =
                mergedSources.mapNotNull { it.redirectToId }.distinct().singleOrNull()
                    ?: change.after.galaxies
                        .filter { it.status == ACTIVE }
                        .map { it.id }
                        .firstOrNull()
                    ?: return null
            if (mergedSources.isEmpty()) return null
            ProjectedUniverseEvent(
                id = "merge:${change.id}",
                memoryId = memoryId,
                kind = UniverseEventKind.GALAXY_MERGE,
                subjectKind = "GALAXY",
                subjectId = target,
                relatedIds = mergedSources.map { it.id },
                occurredAt = change.createdAt,
                sourceKind = SOURCE_CHANGE,
                sourceId = change.id,
                intensity = intensityFor(UniverseEventKind.GALAXY_MERGE, change.affectedAtomCount),
                payloadJson =
                payload(
                    "sourceGalaxyIds" to mergedSources.map { it.id }.jsonArray(),
                    "targetGalaxyId" to JsonPrimitive(target),
                    "affectedCount" to JsonPrimitive(change.affectedAtomCount),
                    "actorKind" to JsonPrimitive(change.actorKind),
                    "actorId" to JsonPrimitive(change.actorId),
                    "reason" to JsonPrimitive(change.reason ?: ""),
                ),
            )
        } else {
            val beforeIds = change.before.galaxies.mapTo(hashSetOf()) { it.id }
            val childIds =
                change.after.galaxies
                    .filter { it.id !in beforeIds && it.status == ACTIVE }
                    .map { it.id }
                    .sorted()
            val source =
                change.before.galaxies
                    .filter { it.status == ACTIVE }
                    .map { it.id }
                    .sorted()
                    .firstOrNull()
                    ?: return null
            if (childIds.isEmpty()) return null
            ProjectedUniverseEvent(
                id = "split:${change.id}",
                memoryId = memoryId,
                kind = UniverseEventKind.GALAXY_SPLIT,
                subjectKind = "GALAXY",
                subjectId = source,
                relatedIds = childIds,
                occurredAt = change.createdAt,
                sourceKind = SOURCE_CHANGE,
                sourceId = change.id,
                intensity = intensityFor(UniverseEventKind.GALAXY_SPLIT, childIds.size),
                payloadJson =
                payload(
                    "sourceGalaxyId" to JsonPrimitive(source),
                    "childGalaxyIds" to childIds.jsonArray(),
                    "affectedCount" to JsonPrimitive(change.affectedAtomCount),
                    "actorKind" to JsonPrimitive(change.actorKind),
                    "actorId" to JsonPrimitive(change.actorId),
                    "reason" to JsonPrimitive(change.reason ?: ""),
                    "operation" to JsonPrimitive(change.kind),
                ),
            )
        }
    }

    private fun projectGalaxyUndo(
        memoryId: String,
        change: EventGalaxyChangeSource,
    ): ProjectedUniverseEvent? {
        if (change.kind != "UNDO" || change.undoOfChangeId == null) return null
        val kind =
            when (change.undoOfKind) {
                "MERGE" -> UniverseEventKind.GALAXY_UNMERGE
                "SPLIT", "SPIN_OFF" -> UniverseEventKind.GALAXY_UNSPLIT
                else -> return null
            }
        val ids = change.galaxyIds.ifEmpty { change.after.galaxies.map { it.id } }.distinct().sorted()
        if (ids.isEmpty()) return null
        val prefix = if (kind == UniverseEventKind.GALAXY_UNMERGE) "unmerge" else "unsplit"
        return ProjectedUniverseEvent(
            id = "$prefix:${change.id}",
            memoryId = memoryId,
            kind = kind,
            subjectKind = "GALAXY",
            subjectId = ids.first(),
            relatedIds = ids.drop(1),
            occurredAt = change.createdAt,
            sourceKind = SOURCE_CHANGE,
            sourceId = change.id,
            intensity = intensityFor(kind, ids.size),
            payloadJson =
            payload(
                "galaxyIds" to ids.jsonArray(),
                "undoOfChangeId" to JsonPrimitive(change.undoOfChangeId),
                "undoOfKind" to JsonPrimitive(change.undoOfKind ?: ""),
                "actorKind" to JsonPrimitive(change.actorKind),
                "actorId" to JsonPrimitive(change.actorId),
                "reason" to JsonPrimitive(change.reason ?: ""),
            ),
        )
    }

    private fun projectRecallEvents(
        input: EventProjectorInput,
        atomsById: Map<String, EventAtomSource>,
        recalls: List<EventRecallSource>,
    ): List<ProjectedUniverseEvent> {
        val events = mutableListOf<ProjectedUniverseEvent>()
        events += projectComets(input, recalls)
        events += projectFlares(input, recalls)
        events += projectLenses(input, atomsById, recalls)
        return events
    }

    private fun projectComets(
        input: EventProjectorInput,
        recalls: List<EventRecallSource>,
    ): List<ProjectedUniverseEvent> {
        val lastByAtom =
            input.existingEvents
                .filter { it.kind == UniverseEventKind.COMET }
                .groupBy { it.subjectId }
                .mapValuesTo(mutableMapOf()) { (_, rows) -> rows.maxOf { it.occurredAt } }
        val events = mutableListOf<ProjectedUniverseEvent>()

        recalls.forEach { row ->
            if (row.createdAt < input.fromInclusive) return@forEach
            if (row.stateAtSelection != "DORMANT") return@forEach
            if (row.mode !in REAL_RECALL_MODES) return@forEach
            val last = lastByAtom[row.atomId]
            if (last != null && row.createdAt - last < COMET_COOLDOWN_MS) return@forEach
            events +=
                ProjectedUniverseEvent(
                    id = "comet:${row.traceId}:${row.atomId}",
                    memoryId = input.memoryId,
                    kind = UniverseEventKind.COMET,
                    subjectKind = "ATOM",
                    subjectId = row.atomId,
                    relatedIds = emptyList(),
                    occurredAt = row.createdAt,
                    sourceKind = SOURCE_TRACE,
                    sourceId = row.traceId,
                    intensity = intensityFor(UniverseEventKind.COMET, 1),
                    payloadJson =
                    payload(
                        "traceId" to JsonPrimitive(row.traceId),
                        "atomId" to JsonPrimitive(row.atomId),
                        "query" to JsonPrimitive(row.query),
                        "mode" to JsonPrimitive(row.mode),
                        "sourceTime" to JsonPrimitive(row.createdAt),
                    ),
                )
            lastByAtom[row.atomId] = row.createdAt
        }
        return events
    }

    private fun projectFlares(
        input: EventProjectorInput,
        recalls: List<EventRecallSource>,
    ): List<ProjectedUniverseEvent> {
        val recentStart = input.now - FLARE_RECENT_MS
        val baselineStart = recentStart - FLARE_BASELINE_MS
        val bucket = input.now / FLARE_RECENT_MS

        return recalls
            .groupBy { it.atomId }
            .toSortedMap()
            .mapNotNull { (atomId, rows) ->
                val recent = rows.filter { it.createdAt in recentStart..input.now }
                if (recent.isEmpty()) return@mapNotNull null
                val baselineCount = rows.count { it.createdAt >= baselineStart && it.createdAt < recentStart }
                val baselineWeeklyAverage = baselineCount * 7.0 / 60.0
                val threshold = max(3.0, 3.0 * baselineWeeklyAverage)
                if (recent.size.toDouble() < threshold) return@mapNotNull null
                val ratio = recent.size / threshold
                ProjectedUniverseEvent(
                    id = "flare:$atomId:$bucket",
                    memoryId = input.memoryId,
                    kind = UniverseEventKind.FLARE,
                    subjectKind = "ATOM",
                    subjectId = atomId,
                    relatedIds = emptyList(),
                    occurredAt = recent.maxOf { it.createdAt },
                    sourceKind = SOURCE_TRACE,
                    sourceId = recent.maxWith(compareBy<EventRecallSource>({ it.createdAt }, { it.traceId })).traceId,
                    intensity = ratio.coerceIn(0.0, 1.0),
                    payloadJson =
                    payload(
                        "atomId" to JsonPrimitive(atomId),
                        "recentCount" to JsonPrimitive(recent.size),
                        "baselineWeeklyAverage" to JsonPrimitive(baselineWeeklyAverage),
                        "bucket" to JsonPrimitive(bucket),
                    ),
                )
            }
    }

    private fun projectLenses(
        input: EventProjectorInput,
        atomsById: Map<String, EventAtomSource>,
        recalls: List<EventRecallSource>,
    ): List<ProjectedUniverseEvent> {
        val lastByPair =
            input.existingEvents
                .filter { it.kind == UniverseEventKind.LENS && it.relatedIds.isNotEmpty() }
                .groupBy { it.subjectId to it.relatedIds.first() }
                .mapValuesTo(mutableMapOf()) { (_, rows) -> rows.maxOf { it.occurredAt } }
        val events = mutableListOf<ProjectedUniverseEvent>()

        recalls.groupBy { it.traceId }.toSortedMap().forEach { (_, rows) ->
            val byAtom = rows.associateBy { it.atomId }
            rows
                .filter { it.lexicalScore == 0.0 && it.relationScore > 0.0 }
                .sortedBy { it.atomId }
                .forEach { candidate ->
                    if (candidate.createdAt < input.fromInclusive) return@forEach
                    val atomA = atomsById[candidate.atomId] ?: return@forEach
                    if (atomA.pinned) return@forEach
                    val anchor =
                        rows.asSequence()
                            .filter { it.atomId != candidate.atomId && it.lexicalScore > 0.0 }
                            .filter { other ->
                                val atomB = atomsById[other.atomId]
                                other.atomId in atomA.relations ||
                                    atomB?.relations?.contains(atomA.id) == true
                            }
                            .sortedWith(
                                compareByDescending<EventRecallSource> { it.lexicalScore }
                                    .thenBy { it.atomId }
                            )
                            .firstOrNull()
                            ?: return@forEach
                    if (byAtom[anchor.atomId] == null) return@forEach
                    val pair = candidate.atomId to anchor.atomId
                    val last = lastByPair[pair]
                    if (last != null && candidate.createdAt - last < LENS_COOLDOWN_MS) return@forEach
                    events +=
                        ProjectedUniverseEvent(
                            id = "lens:${candidate.traceId}:${candidate.atomId}",
                            memoryId = input.memoryId,
                            kind = UniverseEventKind.LENS,
                            subjectKind = "ATOM",
                            subjectId = candidate.atomId,
                            relatedIds = listOf(anchor.atomId),
                            occurredAt = candidate.createdAt,
                            sourceKind = SOURCE_TRACE,
                            sourceId = candidate.traceId,
                            intensity = candidate.relationScore.coerceIn(0.0, 1.0),
                            payloadJson =
                            payload(
                                "traceId" to JsonPrimitive(candidate.traceId),
                                "atomA" to JsonPrimitive(candidate.atomId),
                                "atomB" to JsonPrimitive(anchor.atomId),
                                "relationScore" to JsonPrimitive(candidate.relationScore),
                                "query" to JsonPrimitive(candidate.query),
                                "sourceTime" to JsonPrimitive(candidate.createdAt),
                            ),
                        )
                    lastByPair[pair] = candidate.createdAt
                }
        }
        return events
    }

    private fun projectAtomAuditEvents(
        memoryId: String,
        audits: List<EventAtomAuditSource>,
    ): List<ProjectedUniverseEvent> {
        val undone =
            audits
                .asSequence()
                .filter { it.action in ATOM_UNDO_ACTIONS }
                .mapNotNull { it.detail?.takeIf(String::isNotBlank) }
                .toSet()

        return audits.mapNotNull { audit ->
            if (audit.id in undone) return@mapNotNull null
            val kind =
                when (audit.action) {
                    "memory_atom_merge" -> UniverseEventKind.ATOM_MERGE
                    "memory_atom_split" -> UniverseEventKind.ATOM_SPLIT
                    else -> return@mapNotNull null
                }
            val related =
                runCatching { Json.decodeFromString<List<String>>(audit.detail.orEmpty()) }
                    .getOrDefault(emptyList())
                    .distinct()
                    .sorted()
            val target = audit.targetRef?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val prefix = if (kind == UniverseEventKind.ATOM_MERGE) "atom-merge" else "atom-split"
            ProjectedUniverseEvent(
                id = "$prefix:${audit.id}",
                memoryId = memoryId,
                kind = kind,
                subjectKind = "ATOM",
                subjectId = target,
                relatedIds = related,
                occurredAt = audit.occurredAt,
                sourceKind = SOURCE_AUDIT,
                sourceId = audit.id,
                intensity = intensityFor(kind, related.size.coerceAtLeast(1)),
                payloadJson =
                payload(
                    "targetAtomId" to JsonPrimitive(target),
                    "relatedAtomIds" to related.jsonArray(),
                    "actorId" to JsonPrimitive(audit.actorId),
                    "executionSource" to JsonPrimitive(audit.executionSource),
                ),
            )
        }
    }

    private fun projectAnniversaries(
        input: EventProjectorInput,
        atoms: List<EventAtomSource>,
    ): List<ProjectedUniverseEvent> {
        val zone = ZoneId.of(input.zoneId)
        val today = Instant.ofEpochMilli(input.now).atZone(zone).toLocalDate()
        val usAtoms =
            input.usSeedGalaxyId?.let { galaxyId ->
                input.currentMemberships
                    .filter { it.galaxyId == galaxyId }
                    .mapTo(hashSetOf()) { it.atomId }
            }.orEmpty()

        return atoms
            .asSequence()
            .mapNotNull { atom ->
                val occurredAt = atom.occurredAt ?: return@mapNotNull null
                val occurred = Instant.ofEpochMilli(occurredAt).atZone(zone).toLocalDate()
                if (occurred.monthValue != today.monthValue || occurred.dayOfMonth != today.dayOfMonth) {
                    return@mapNotNull null
                }
                val years = today.year - occurred.year
                if (years < 1) return@mapNotNull null
                if (!atom.pinned && (atom.importance ?: 0.0) < ANNIVERSARY_IMPORTANCE && atom.id !in usAtoms) {
                    return@mapNotNull null
                }
                AnniversaryCandidate(atom, years, occurredAt)
            }
            .sortedWith(
                compareByDescending<AnniversaryCandidate> { it.atom.importance ?: 0.0 }
                    .thenByDescending { it.atom.pinned }
                    .thenBy { it.atom.id }
            )
            .take(ANNIVERSARY_LIMIT)
            .map { candidate ->
                val atom = candidate.atom
                ProjectedUniverseEvent(
                    id = "anniversary:${atom.id}:${today.year}",
                    memoryId = input.memoryId,
                    kind = UniverseEventKind.ANNIVERSARY,
                    subjectKind = "ATOM",
                    subjectId = atom.id,
                    relatedIds = emptyList(),
                    occurredAt = input.now,
                    sourceKind = SOURCE_ATOM,
                    sourceId = atom.id,
                    intensity =
                    max(
                        atom.importance ?: 0.0,
                        if (atom.pinned || atom.id in usAtoms) 0.7 else 0.0,
                    ).coerceIn(0.0, 1.0),
                    payloadJson =
                    payload(
                        "atomId" to JsonPrimitive(atom.id),
                        "years" to JsonPrimitive(candidate.years),
                        "occurredAt" to JsonPrimitive(candidate.occurredAt),
                        "year" to JsonPrimitive(today.year),
                    ),
                )
            }
            .toList()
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
            UniverseEventKind.FLARE -> (0.55 + count.coerceAtMost(6) * 0.05).coerceIn(0.0, 1.0)
            UniverseEventKind.LENS -> 0.6
            UniverseEventKind.GALAXY_MERGE -> (0.75 + count.coerceAtMost(10) * 0.02).coerceIn(0.0, 1.0)
            UniverseEventKind.GALAXY_SPLIT -> (0.7 + count.coerceAtMost(5) * 0.04).coerceIn(0.0, 1.0)
            UniverseEventKind.GALAXY_UNMERGE -> 0.8
            UniverseEventKind.GALAXY_UNSPLIT -> 0.8
            UniverseEventKind.ATOM_SPLIT -> (0.55 + count.coerceAtMost(5) * 0.05).coerceIn(0.0, 1.0)
            UniverseEventKind.ATOM_MERGE -> (0.55 + count.coerceAtMost(5) * 0.05).coerceIn(0.0, 1.0)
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

    private fun List<String>.jsonArray() = JsonArray(map { JsonPrimitive(it) })

    private fun payload(vararg values: Pair<String, JsonElement>): String =
        buildJsonObject {
            values.forEach { (key, value) -> put(key, value) }
        }.toString()

    private data class StarburstKey(
        val source: String,
        val hourBucket: Long,
    )

    private data class AnniversaryCandidate(
        val atom: EventAtomSource,
        val years: Int,
        val occurredAt: Long,
    )

    private const val ACTIVE = "ACTIVE"
    private const val SUCCEEDED = "SUCCEEDED"
    private const val SOURCE_ATOM = "ATOM"
    private const val SOURCE_TRACE = "TRACE"
    private const val SOURCE_CHANGE = "CHANGE"
    private const val SOURCE_AUDIT = "AUDIT"
    private const val RECALL_INSPECTOR = "RECALL_INSPECTOR"
    private const val STARBURST_THRESHOLD = 5
    private const val ANNIVERSARY_LIMIT = 3
    private const val ANNIVERSARY_IMPORTANCE = 0.7
    private const val HOUR_MS = 60L * 60 * 1000
    private const val DAY_MS = 24L * HOUR_MS
    private const val COMET_COOLDOWN_MS = 7L * DAY_MS
    private const val LENS_COOLDOWN_MS = DAY_MS
    private const val FLARE_RECENT_MS = 72L * HOUR_MS
    private const val FLARE_BASELINE_MS = 60L * DAY_MS
    private val REAL_RECALL_MODES = setOf("PASSIVE_SURFACE", "ACTIVE_RECALL")
    private val NON_ANIMATED_STATUSES = setOf("REVIEW", "ARCHIVED")
    private val ATOM_UNDO_ACTIONS = setOf("memory_atom_undo_merge", "memory_atom_undo_split")
    private val CREATION_AUDIT_ACTIONS =
        setOf("memory_atom_create", "memory_atom_import", "memory_atom_consolidate_create")
}
