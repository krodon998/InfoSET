package me.rerere.rikkahub.data.memory

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.Closeable
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.ai.AtomicMemoryRecallEngine
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.MemoryRecallCandidate
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.GalaxyTransferService
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GalaxyRecallInvarianceTest {
    @Test
    fun r1_galaxyStructureChangesDoNotChangeGoldenRecall() = runBlocking {
        TestWorld().use { world ->
            val baseline = QUERIES.map { world.engineSnapshot(it) }
            assertCoverage(baseline)
            for (stage in 1..6) {
                world.applyNextStage(stage)
                assertEquals("R1 changed after galaxy stage " + stage, baseline, QUERIES.map { world.engineSnapshot(it) })
            }
        }
    }

    @Test
    fun r2_passiveSurfaceAndPersistedTraceIgnoreGalaxyStructure() = runBlocking {
        val baseline = repositorySnapshots(stage = 0)
        for (stage in 1..6) {
            assertEquals("R2 changed after galaxy stage " + stage, baseline, repositorySnapshots(stage))
        }
    }

    private suspend fun repositorySnapshots(stage: Int): List<RepositorySnapshot> =
        TestWorld().use { world ->
            for (current in 1..stage) world.applyNextStage(current)
            QUERIES.mapIndexed { index, query ->
                val result = world.atoms.passiveSurface(
                    memoryId = MEMORY_ID,
                    query = query,
                    tokenBudget = TOKEN_BUDGET,
                    conversationId = "p0-conversation",
                    traceKey = "p0-query-" + index,
                )
                RepositorySnapshot(
                    result = result.candidates.toRecallSnapshot(result.injectedContent),
                    trace = requireNotNull(world.atoms.trace(result.traceId)),
                    candidates = world.atoms.candidates(result.traceId),
                )
            }
        }

    private fun assertCoverage(snapshots: List<RecallSnapshot>) {
        val tagOnly = snapshots[12].candidates.first { it.atomId == "atom-020" }
        assertTrue(tagOnly.lexicalScore > 0.0)
        val relationOnly = snapshots[14].candidates.first { it.atomId == "atom-041" }
        assertEquals(0.0, relationOnly.lexicalScore, 0.0)
        assertTrue(relationOnly.injected)
        val dormantWeak = snapshots[16].candidates.first { it.atomId == "atom-030" }
        assertEquals("DORMANT_WEAK_CUE", dormantWeak.filteredReason)
        val dormantStrong = snapshots[17].candidates.first { it.atomId == "atom-030" }
        assertTrue(dormantStrong.injected)
    }

    private inner class TestWorld : Closeable {
        val db: AppDatabase = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        val atoms = AtomicMemoryRepository(db.memoryAtomDao(), db.objectReferenceDao()) { NOW }
        private val galaxies = MemoryGalaxyRepository(db.memoryGalaxyDao(), db.memoryAtomDao()) { NOW }
        private val snapshotDir = File(
            InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir,
            "p0-galaxy-invariance-" + UUID.randomUUID(),
        ).apply { mkdirs() }
        private val transfer = GalaxyTransferService(db, snapshotDir)
        private var splitReceipt: String? = null

        init {
            runBlocking {
                deterministicAtoms().forEach { atoms.upsert(it) }
            }
        }

        suspend fun engineSnapshot(query: String): RecallSnapshot {
            val selection = AtomicMemoryRecallEngine.recall(
                atoms = atoms.getAtoms(MEMORY_ID),
                query = query,
                tokenBudget = TOKEN_BUDGET,
                now = NOW,
            )
            return selection.candidates.toRecallSnapshot(selection.content)
        }

        suspend fun applyNextStage(stage: Int) {
            when (stage) {
                1 -> {
                    galaxies.create(MEMORY_ID, "P0 source", ACTOR, id = "g-source")
                    listOf(0, 1, 2).forEach { galaxies.addAtomToGalaxy(atomId(it), "g-source", ACTOR) }
                }
                2 -> {
                    galaxies.create(MEMORY_ID, "P0 target", ACTOR, id = "g-target")
                    galaxies.addAtomToGalaxy(atomId(3), "g-target", ACTOR)
                    transfer.transfer(MEMORY_ID, ACTOR, "g-source", "g-target", null, null)
                }
                3 -> {
                    galaxies.create(MEMORY_ID, "P0 split source", ACTOR, id = "g-split-source")
                    listOf(4, 5, 6).forEach { galaxies.addAtomToGalaxy(atomId(it), "g-split-source", ACTOR) }
                    splitReceipt = transfer.transfer(
                        MEMORY_ID, ACTOR, "g-split-source", null, "P0 split target", setOf(atomId(4)),
                    ).first
                }
                4 -> transfer.undo(MEMORY_ID, ACTOR, requireNotNull(splitReceipt))
                5 -> galaxies.setAtomMemberships(atomId(0), emptySet(), ACTOR)
                6 -> {
                    galaxies.create(MEMORY_ID, "P0 disposable", ACTOR, id = "g-delete")
                    galaxies.addAtomToGalaxy(atomId(7), "g-delete", ACTOR)
                    assertTrue(galaxies.delete("g-delete"))
                }
                else -> error("unknown stage " + stage)
            }
        }

        override fun close() {
            db.close()
            snapshotDir.deleteRecursively()
        }
    }

    private data class CandidateSnapshot(
        val atomId: String,
        val rank: Int,
        val totalScore: Double,
        val lexicalScore: Double,
        val filteredReason: String?,
        val injected: Boolean,
    )

    private data class RecallSnapshot(
        val candidates: List<CandidateSnapshot>,
        val injectedContent: String,
    )

    private data class RepositorySnapshot(
        val result: RecallSnapshot,
        val trace: MemoryRecallTraceEntity,
        val candidates: List<MemoryRecallCandidateEntity>,
    )

    private fun List<MemoryRecallCandidate>.toRecallSnapshot(content: String) = RecallSnapshot(
        candidates = map {
            CandidateSnapshot(
                atomId = it.atom.id,
                rank = it.rank,
                totalScore = it.totalScore,
                lexicalScore = it.lexicalScore,
                filteredReason = it.filteredReason?.name,
                injected = it.injected,
            )
        },
        injectedContent = content,
    )

    companion object {
        private const val MEMORY_ID = "p0-recall-invariance"
        private const val ACTOR = "p0:test"
        private const val TOKEN_BUDGET = 16_000
        private const val DAY_MS = 86_400_000L
        private const val NOW = 1_800_000_000_000L

        private val QUERIES = listOf(
            "星河计划", "记忆整理", "咖啡散步",
            "distributed systems", "compiler pipeline", "render benchmark",
            "Aire 记忆", "Kotlin 星图", "Galaxy 性能",
            "隐", "Aire", "张三",
            "blueprint-tag", "archive-tag",
            "relation-anchor-alpha", "relation-anchor-beta",
            "沉", "沉睡灯塔遗忘很久",
            "marker60", "marker61", "marker62", "marker63", "marker64", "marker65",
            "marker66", "marker67", "marker68", "marker69", "marker70", "marker71",
        )

        private fun atomId(index: Int) = "atom-" + index.toString().padStart(3, '0')

        private fun deterministicAtoms(): List<MemoryAtom> = List(200) { index ->
            val id = atomId(index)
            val statement = when (index) {
                0 -> "星河计划 轨道校准"
                1 -> "记忆整理 周期检查"
                2 -> "咖啡散步 河边路线"
                3 -> "distributed systems consistency notes"
                4 -> "compiler pipeline lowering pass"
                5 -> "render benchmark frame timing"
                6 -> "Aire 记忆 continuity note"
                7 -> "Kotlin 星图 renderer note"
                8 -> "Galaxy 性能 profiling note"
                9 -> "人物索引记录"
                10 -> "人物偏好记录"
                11 -> "人物协作记录"
                20 -> "标签专用命中记录"
                21 -> "第二标签专用命中记录"
                30 -> "沉睡灯塔遗忘很久"
                40 -> "relation-anchor-alpha"
                41 -> "quiet linked target"
                42 -> "relation-anchor-beta"
                43 -> "second quiet linked target"
                else -> "synthetic memory marker" + index
            }
            val people = when (index) {
                9 -> listOf("隐")
                10 -> listOf("Aire")
                11 -> listOf("张三")
                else -> emptyList()
            }
            val tags = when (index) {
                20 -> listOf("blueprint-tag")
                21 -> listOf("archive-tag")
                else -> emptyList()
            }
            val relations = when (index) {
                40 -> listOf(atomId(41))
                42 -> listOf(atomId(43))
                else -> emptyList()
            }
            val state = when {
                index == 30 -> MemoryAtomState.DORMANT
                index >= 100 && index % 37 == 0 -> MemoryAtomState.TOMBSTONED
                else -> MemoryAtomState.ACTIVE
            }
            val updatedAt = if (state == MemoryAtomState.DORMANT) NOW - 130 * DAY_MS else NOW
            MemoryAtom(
                id = id,
                memoryId = MEMORY_ID,
                statement = statement,
                occurredAt = NOW - (index % 180) * DAY_MS,
                people = people,
                topic = "topic-" + (index % 47),
                sourceKind = "P0_TEST",
                sourceRef = "fixture/" + index,
                importance = 0.35 + (index % 6) * 0.1,
                stability = 0.5,
                confidence = 0.9,
                tags = tags,
                relations = relations,
                activation = if (state == MemoryAtomState.DORMANT) 0.42 else 1.0,
                state = state,
                createdAt = updatedAt,
                updatedAt = updatedAt,
            )
        }
    }
}
