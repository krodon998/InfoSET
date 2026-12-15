package me.rerere.rikkahub.data.memory

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.db.entity.MemoryUniverseEventEntity
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseProposalBasis
import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.data.model.MemoryAccessMode
import me.rerere.rikkahub.data.repository.PRIMARY_MEMORY_GALAXIES
import kotlin.random.Random

/**
 * Synthetic-only data for P0 macrobenchmarks. There is no user-memory input path here:
 * the library id is derived from an allowed fixture size and every body is generated below.
 */
internal object MemoryUniverseFixtures {
    private const val ACTOR = "infoset:benchmark"
    private const val DAY_MS = 86_400_000L
    private const val BASE_TIME = 1_800_000_000_000L
    const val P8_EVIDENCE_MEMORY_ID = "bench:p8-evidence"
    private val supportedSizes = setOf(100, 1_000, 5_000)
    private val json = Json

    data class Installed(
        val memoryId: String,
        val atomCount: Int,
        val galaxyIds: List<String>,
    )

    suspend fun install(
        db: AppDatabase,
        atomCount: Int,
        memoryId: String = "bench:" + atomCount,
    ): Installed {
        require(atomCount in supportedSizes) { "unsupported benchmark fixture size: " + atomCount }
        val atomDao = db.memoryAtomDao()
        val galaxyDao = db.memoryGalaxyDao()

        repeat(8) { index -> atomDao.deleteTrace(memoryId, traceId(memoryId, index)) }
        galaxyDao.deleteGalaxies(memoryId)
        atomDao.deleteAtoms(memoryId)

        val random = Random(0x51F0 + atomCount)
        val atoms = List(atomCount) { index ->
            val state = if (index > 0 && index % 97 == 0) "TOMBSTONED" else "ACTIVE"
            val relationIds = buildList {
                if (index + 1 < atomCount && index % 13 == 0) add(atomId(memoryId, index + 1))
                if (index > 1 && index % 29 == 0) add(atomId(memoryId, index - 2))
            }
            val people = when (index % 9) {
                0 -> listOf("bench-person-a")
                1 -> listOf("bench-person-b")
                else -> emptyList()
            }
            val tags = listOf("bench-tag-" + (index % 17), "sector-" + (index % 6))
            val occurredAt = BASE_TIME - (index % 180) * DAY_MS
            MemoryAtomEntity(
                id = atomId(memoryId, index),
                memoryId = memoryId,
                statement = if (state == "TOMBSTONED") {
                    "[benchmark tombstone]"
                } else {
                    "Benchmark synthetic atom " + index + " · sector " + (index % 6) +
                        " · sample " + random.nextInt(10_000)
                },
                occurredAt = occurredAt,
                importedAt = occurredAt + 1_000,
                peopleJson = people.takeIf { it.isNotEmpty() }?.let { json.encodeToString(it) },
                place = "bench-place-" + (index % 5),
                topic = "bench-topic-" + (index % 31),
                sourceKind = "BENCHMARK",
                sourceRef = "fixture/" + index,
                sourceExcerpt = null,
                importance = (0.2 + (index % 8) * 0.1).coerceAtMost(0.9),
                stability = 0.4 + (index % 5) * 0.1,
                confidence = 0.9,
                tagsJson = json.encodeToString(tags),
                relationsJson = relationIds.takeIf { it.isNotEmpty() }?.let { json.encodeToString(it) },
                activation = if (state == "TOMBSTONED") 0.0 else 0.55 + (index % 4) * 0.1,
                state = state,
                pinned = index % 211 == 0,
                createdAt = occurredAt,
                updatedAt = occurredAt + 2_000,
            )
        }
        atomDao.upsertAtoms(atoms)

        val galaxyIds = PRIMARY_MEMORY_GALAXIES.mapIndexed { index, spec ->
            val id = memoryId + ":seed:" + index
            galaxyDao.upsertGalaxy(
                MemoryGalaxyEntity(
                    id = id,
                    memoryId = memoryId,
                    name = spec.name,
                    description = spec.description,
                    colorKey = spec.colorKey,
                    createdByActorId = ACTOR,
                    createdAt = BASE_TIME + index,
                    updatedAt = BASE_TIME + index,
                )
            )
            id
        }

        atoms.forEachIndexed { index, atom ->
            val primary = index % galaxyIds.size
            galaxyDao.insertMembership(
                MemoryGalaxyMembershipEntity(
                    galaxyId = galaxyIds[primary],
                    atomId = atom.id,
                    addedByActorId = ACTOR,
                    createdAt = BASE_TIME + index,
                )
            )
            if (index % 11 == 0) {
                galaxyDao.insertMembership(
                    MemoryGalaxyMembershipEntity(
                        galaxyId = galaxyIds[(primary + 1) % galaxyIds.size],
                        atomId = atom.id,
                        addedByActorId = ACTOR,
                        createdAt = BASE_TIME + index + 1,
                    )
                )
            }
        }

        repeat(8) { traceIndex ->
            val trace = MemoryRecallTraceEntity(
                id = traceId(memoryId, traceIndex),
                memoryId = memoryId,
                conversationId = "bench-conversation-" + (traceIndex % 2),
                query = "benchmark cue " + traceIndex,
                createdAt = BASE_TIME + traceIndex * 10L,
                tokenBudget = 512,
                injectedContent = "<atomic_memory>benchmark trace " + traceIndex + "</atomic_memory>",
                injectedTokens = 16,
                destination = if (traceIndex % 2 == 0) "PASSIVE_SURFACE" else "ACTIVE_RECALL",
                mode = if (traceIndex % 2 == 0) {
                    MemoryAccessMode.PASSIVE_SURFACE.name
                } else {
                    MemoryAccessMode.ACTIVE_RECALL.name
                },
            )
            val candidates = (0 until minOf(6, atomCount)).map { offset ->
                val atomIndex = (traceIndex * 7 + offset) % atomCount
                val atom = atoms[atomIndex]
                MemoryRecallCandidateEntity(
                    traceId = trace.id,
                    atomId = atom.id,
                    rank = offset + 1,
                    statement = atom.statement,
                    sourceSummary = "BENCHMARK:fixture/" + atomIndex,
                    totalScore = 1.0 - offset * 0.05,
                    lexicalScore = 0.9 - offset * 0.05,
                    activationScore = atom.activation,
                    importanceScore = atom.importance ?: 0.5,
                    filteredReason = if (atom.state == "TOMBSTONED") "SOURCE_DELETED" else null,
                    injected = offset < 3 && atom.state != "TOMBSTONED",
                    tokenCost = if (offset < 3 && atom.state != "TOMBSTONED") 8 else 0,
                )
            }
            atomDao.recordAccess(trace, candidates, emptyList())
        }

        return Installed(memoryId, atomCount, galaxyIds)
    }

    suspend fun installP12EventHeavy(
        db: AppDatabase,
        atomCount: Int,
    ): Installed {
        require(atomCount in setOf(1_000, 5_000))
        val memoryId = "bench:p12:" + atomCount
        val installed = install(db, atomCount, memoryId)
        val universeDao = db.memoryUniverseDao()
        val now = System.currentTimeMillis()
        universeDao.clearEvents(memoryId)

        val kinds = UniverseEventKind.entries
        repeat(20) { index ->
            val kind = kinds[index % kinds.size]
            val galaxySubject =
                kind in setOf(
                    UniverseEventKind.GALAXY_BORN,
                    UniverseEventKind.CAPTURE,
                    UniverseEventKind.GALAXY_MERGE,
                    UniverseEventKind.GALAXY_SPLIT,
                    UniverseEventKind.GALAXY_UNMERGE,
                    UniverseEventKind.GALAXY_UNSPLIT,
                )
            val sourceSubject = kind == UniverseEventKind.STARBURST
            val subjectKind = if (sourceSubject) {
                "SOURCE"
            } else if (galaxySubject) {
                "GALAXY"
            } else {
                "ATOM"
            }
            val subjectId =
                when {
                    sourceSubject -> "bench-source-" + index
                    galaxySubject -> installed.galaxyIds[index % installed.galaxyIds.size]
                    else -> atomId(memoryId, index % atomCount)
                }
            val related =
                when (kind) {
                    UniverseEventKind.STARBURST ->
                        List(6) { offset -> atomId(memoryId, (index + offset) % atomCount) }
                    UniverseEventKind.CAPTURE ->
                        List(3) { offset -> atomId(memoryId, (index + offset + 7) % atomCount) }
                    UniverseEventKind.LENS ->
                        listOf(atomId(memoryId, (index + 1) % atomCount))
                    UniverseEventKind.GALAXY_MERGE,
                    UniverseEventKind.GALAXY_SPLIT,
                    UniverseEventKind.GALAXY_UNMERGE,
                    UniverseEventKind.GALAXY_UNSPLIT ->
                        listOf(
                            installed.galaxyIds[(index + 1) % installed.galaxyIds.size],
                            installed.galaxyIds[(index + 2) % installed.galaxyIds.size],
                        )
                    UniverseEventKind.ATOM_SPLIT,
                    UniverseEventKind.ATOM_MERGE ->
                        listOf(
                            atomId(memoryId, (index + 1) % atomCount),
                            atomId(memoryId, (index + 2) % atomCount),
                        )
                    else -> emptyList()
                }
            universeDao.insertEvent(
                MemoryUniverseEventEntity(
                    id = "p12-event-" + index,
                    memoryId = memoryId,
                    kind = kind.name,
                    subjectKind = subjectKind,
                    subjectId = subjectId,
                    relatedIdsJson = json.encodeToString(related),
                    occurredAt = now - (20 - index) * 1_000L,
                    sourceKind =
                    when (kind) {
                        UniverseEventKind.COMET,
                        UniverseEventKind.FLARE,
                        UniverseEventKind.LENS -> "TRACE"
                        UniverseEventKind.GALAXY_BORN,
                        UniverseEventKind.CAPTURE,
                        UniverseEventKind.GALAXY_MERGE,
                        UniverseEventKind.GALAXY_SPLIT,
                        UniverseEventKind.GALAXY_UNMERGE,
                        UniverseEventKind.GALAXY_UNSPLIT -> "CHANGE"
                        UniverseEventKind.ATOM_SPLIT,
                        UniverseEventKind.ATOM_MERGE -> "AUDIT"
                        else -> "ATOM"
                    },
                    sourceId = "p12-source-" + index,
                    intensity = 0.55 + (index % 4) * 0.1,
                    payloadJson = "{}",
                    seenAt = null,
                    createdAt = now,
                )
            )
        }

        repeat(4) { index ->
            val members =
                List(5) { offset ->
                    atomId(memoryId, (index * 17 + offset * 3) % atomCount)
                }
            val basis =
                UniverseProposalBasis(
                    memberIds = members,
                    substantiveSize = members.size,
                    cohesion = 0.86 - index * 0.08,
                    distinctDays = 4 + index,
                    distinctSources = 3 + index,
                    runsObserved = 2 + index,
                )
            universeDao.upsertProposal(
                MemoryGalaxyProposalEntity(
                    id = "p12-nebula-" + index,
                    memoryId = memoryId,
                    kind = "BIRTH",
                    status = "PENDING",
                    fingerprint = "p12-nebula-fp-" + index,
                    payloadJson = "{}",
                    basisJson = json.encodeToString(basis),
                    score = 0.86 - index * 0.08,
                    runsObserved = 2 + index,
                    firstSeenAt = now - (index + 2L) * DAY_MS,
                    lastSeenAt = now,
                    expiresAt = now + 30L * DAY_MS,
                    createdAt = now,
                    updatedAt = now,
                )
            )
        }

        return installed
    }

    suspend fun installP8OverviewEvidence(db: AppDatabase): Installed {
        val memoryId = P8_EVIDENCE_MEMORY_ID
        val atomDao = db.memoryAtomDao()
        val galaxyDao = db.memoryGalaxyDao()
        val universeDao = db.memoryUniverseDao()
        val now = System.currentTimeMillis()

        universeDao.clearEvents(memoryId)
        galaxyDao.deleteGalaxies(memoryId)
        atomDao.deleteAtoms(memoryId)

        val galaxyIds =
            List(12) { index ->
                memoryId + ":galaxy:" + index.toString().padStart(2, '0')
            }
        galaxyIds.forEachIndexed { index, id ->
            galaxyDao.upsertGalaxy(
                MemoryGalaxyEntity(
                    id = id,
                    memoryId = memoryId,
                    name =
                    when (index) {
                        0 -> "当前关注 · P8"
                        1 -> "沉寂远场"
                        2 -> "融合环"
                        3 -> "桥左岸"
                        4 -> "桥右岸"
                        else -> "P8 星系 " + index
                    },
                    description = "P8 overview deterministic evidence",
                    colorKey =
                    listOf(
                        "cyan",
                        "violet",
                        "gold",
                        "blue",
                        "silver",
                        "cobalt",
                    )[index % 6],
                    createdByActorId = ACTOR,
                    createdAt = now - (120L - index) * DAY_MS,
                    updatedAt = now - index * 1_000L,
                    seedKey =
                    listOf(
                        "current_focus",
                        "about_yin",
                        "about_aire",
                        "us",
                        "others",
                        "long_arcs",
                    ).getOrNull(index),
                    origin = "BENCHMARK",
                    status = "ACTIVE",
                    formHint = null,
                )
            )
        }

        val reviewGalaxyId = memoryId + ":review"
        galaxyDao.upsertGalaxy(
            MemoryGalaxyEntity(
                id = reviewGalaxyId,
                memoryId = memoryId,
                name = "历史待整理",
                description = "P8 REVIEW-only evidence",
                colorKey = "silver",
                createdByActorId = ACTOR,
                createdAt = now - 90L * DAY_MS,
                updatedAt = now,
                origin = "BENCHMARK",
                status = "REVIEW",
            )
        )

        val activeAtoms =
            List(120) { index ->
                val galaxyIndex = index / 10
                val id = memoryId + ":member:" + index.toString().padStart(3, '0')
                val related =
                    when (index) {
                        33 -> listOf(memoryId + ":member:44")
                        44 -> listOf(memoryId + ":member:33")
                        else -> emptyList()
                    }
                MemoryAtomEntity(
                    id = id,
                    memoryId = memoryId,
                    statement = "P8 synthetic galaxy memory " + index,
                    occurredAt = now - (index % 80) * DAY_MS,
                    topic = "P8 galaxy " + galaxyIndex,
                    importance = 0.35 + (index % 6) * 0.10,
                    stability = if (galaxyIndex == 1) 0.92 else 0.68,
                    confidence = 0.92,
                    relationsJson =
                    related.takeIf { it.isNotEmpty() }?.let {
                        json.encodeToString(it)
                    },
                    recallCount = if (galaxyIndex == 0) 4 else 0,
                    lastRecalledAt =
                    if (galaxyIndex == 0) {
                        now - (index % 3) * DAY_MS
                    } else {
                        null
                    },
                    state = if (galaxyIndex == 1) "DORMANT" else "ACTIVE",
                    pinned = index % 37 == 0,
                    createdAt = now - (index % 100) * DAY_MS,
                    updatedAt = now - (index % 5) * 1_000L,
                )
            }

        val driftingAtoms =
            List(300) { index ->
                MemoryAtomEntity(
                    id = memoryId + ":free:" + index.toString().padStart(3, '0'),
                    memoryId = memoryId,
                    statement = "P8 drifting memory " + index,
                    occurredAt = now - (index % 60) * DAY_MS,
                    topic = "漂流 " + index,
                    importance = 0.20 + (index % 7) * 0.10,
                    stability = 0.55,
                    confidence = 0.9,
                    state = "ACTIVE",
                    pinned = index % 113 == 0,
                    createdAt = now - (index % 70) * DAY_MS,
                    updatedAt = now - (index % 11) * 1_000L,
                )
            }
        atomDao.upsertAtoms(activeAtoms + driftingAtoms)

        activeAtoms.forEachIndexed { index, atom ->
            val galaxyIndex = index / 10
            galaxyDao.upsertMembership(
                MemoryGalaxyMembershipEntity(
                    galaxyId = galaxyIds[galaxyIndex],
                    atomId = atom.id,
                    addedByActorId = ACTOR,
                    createdAt = now + index,
                    role = if (index % 10 == 0) "ANCHOR" else "MEMBER",
                    origin = "BENCHMARK",
                )
            )
        }

        listOf(30, 31, 32).forEachIndexed { offset, atomIndex ->
            galaxyDao.upsertMembership(
                MemoryGalaxyMembershipEntity(
                    galaxyId = galaxyIds[4],
                    atomId = activeAtoms[atomIndex].id,
                    addedByActorId = ACTOR,
                    createdAt = now + 10_000L + offset,
                    role = "MEMBER",
                    origin = "BENCHMARK",
                )
            )
        }

        galaxyDao.upsertMembership(
            MemoryGalaxyMembershipEntity(
                galaxyId = reviewGalaxyId,
                atomId = driftingAtoms.first().id,
                addedByActorId = ACTOR,
                createdAt = now + 20_000L,
                role = "MEMBER",
                origin = "BENCHMARK",
            )
        )

        universeDao.insertLineageIfAbsent(
            MemoryGalaxyLineageEntity(
                memoryId = memoryId,
                parentId = memoryId + ":merged-source",
                childId = galaxyIds[2],
                kind = "MERGE",
                changeId = memoryId + ":merge-change",
                createdAt = now - 7L * DAY_MS,
            )
        )

        return Installed(
            memoryId = memoryId,
            atomCount = activeAtoms.size + driftingAtoms.size,
            galaxyIds = galaxyIds,
        )
    }

    private fun atomId(memoryId: String, index: Int) = memoryId + ":atom:" + index
    private fun traceId(memoryId: String, index: Int) = memoryId + ":trace:" + index
}
