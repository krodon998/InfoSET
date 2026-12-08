package me.rerere.rikkahub.data.memory

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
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
    private val supportedSizes = setOf(100, 1_000, 5_000)
    private val json = Json

    data class Installed(
        val memoryId: String,
        val atomCount: Int,
        val galaxyIds: List<String>,
    )

    suspend fun install(db: AppDatabase, atomCount: Int): Installed {
        require(atomCount in supportedSizes) { "unsupported benchmark fixture size: " + atomCount }
        val memoryId = "bench:" + atomCount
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

    private fun atomId(memoryId: String, index: Int) = memoryId + ":atom:" + index
    private fun traceId(memoryId: String, index: Int) = memoryId + ":trace:" + index
}
