package me.rerere.rikkahub.data.memory

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import me.rerere.rikkahub.data.ai.tools.MEMORY_UNIVERSE_PROPOSALS_TOOL
import me.rerere.rikkahub.data.ai.tools.buildMemoryGalaxyTools
import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.UniverseAutoMode
import me.rerere.rikkahub.data.datastore.ensureMemoryUniversePolicy
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.memory.universe.ActorNotAllowed
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.PendingGalaxyOperation
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.memory.universe.analyzer.ActiveGalaxyMembership
import me.rerere.rikkahub.data.memory.universe.analyzer.AnalysisResult
import me.rerere.rikkahub.data.memory.universe.analyzer.AnalyzerProposal
import me.rerere.rikkahub.data.memory.universe.analyzer.GalaxyAnalysisSnapshot
import me.rerere.rikkahub.data.memory.universe.analyzer.RoomUniverseAnalysisSource
import me.rerere.rikkahub.data.memory.universe.analyzer.RoomUniverseProposalPersistence
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalysisInput
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalysisMetrics
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalyzer
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseProposalBasis
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseProposalKind
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseProposalPayload
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP5Test {
    private lateinit var db: AppDatabase
    private lateinit var atoms: AtomicMemoryRepository
    private lateinit var service: MemoryGalaxyService
    private lateinit var repository: MemoryGalaxyRepository
    private var now = 1_700_000_000_000L
    private val library = "test:universe-p5"
    private val user = UniverseActor.User
    private val aire = UniverseActor.Aire("aire:p5")
    private val dao get() = db.memoryGalaxyDao()
    private val universe get() = db.memoryUniverseDao()

    @Before
    fun setUp() {
        db =
            Room.inMemoryDatabaseBuilder(
                InstrumentationRegistry.getInstrumentation().targetContext,
                AppDatabase::class.java,
            ).allowMainThreadQueries().build()
        atoms = AtomicMemoryRepository(db.memoryAtomDao(), db.objectReferenceDao()) { now++ }
        service = MemoryGalaxyService(db, clock = { now++ })
        repository = MemoryGalaxyRepository(dao, db.memoryAtomDao(), service) { now++ }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun p5_acceptsBirthCaptureAndFollowAtomIdWithoutRewritingAtoms() = runBlocking<Unit> {
        val birthAtoms =
            (0 until 5).map { index ->
                atoms.create(
                    memoryId = library,
                    statement = "长期世界观主题的第$index条实质记忆内容",
                    topic = "世界观",
                    tags = listOf("Infoset", "世界观"),
                )
            }
        val birthId =
            insertProposal(
                id = "p5-birth",
                kind = UniverseProposalKind.BIRTH,
                operation =
                    PendingGalaxyOperation(
                        kind = "BIRTH",
                        sourceIds = emptyList(),
                        atomIds = birthAtoms.map { it.id },
                        reason = "accept analyzer birth",
                    ),
                basis =
                    UniverseProposalBasis(
                        memberIds = birthAtoms.map { it.id },
                        substantiveSize = 5,
                        cohesion = 0.8,
                        distinctDays = 5,
                        distinctSources = 3,
                        spanDays = 10,
                        runsObserved = 3,
                    ),
            )
        val birth = service.acceptProposal(library, user, birthId)
        val deterministic =
            MemoryGalaxyService.deterministicBirthId(library, birthAtoms.map { it.id })
        assertEquals(deterministic, birth.galaxyId)
        val born = requireNotNull(dao.getGalaxy(deterministic))
        assertEquals("ACTIVE", born.status)
        assertEquals("MANUAL", born.origin)
        assertEquals("CONFIRM", born.lockLevel)
        assertEquals(
            birthAtoms.map { it.id }.toSet(),
            dao.getMembershipsForGalaxy(deterministic).map { it.atomId }.toSet(),
        )
        assertTrue(dao.getMembershipsForGalaxy(deterministic).all { it.origin == "MANUAL" })
        assertEquals("ACCEPTED", requireNotNull(universe.proposal(birthId)).status)

        service.create(library, user, "Capture target", reason = "fixture", id = "capture-target")
        val drift = atoms.create(library, "这是一颗等待被人工接受捕获的漂流原子")
        val targetBefore = requireNotNull(dao.getGalaxy("capture-target"))
        val captureId =
            insertProposal(
                id = "p5-capture",
                kind = UniverseProposalKind.CAPTURE,
                operation =
                    PendingGalaxyOperation(
                        kind = "CAPTURE",
                        sourceIds = emptyList(),
                        targetId = "capture-target",
                        atomIds = listOf(drift.id),
                        expectedRevisions = mapOf("capture-target" to targetBefore.revision),
                        reason = "accept analyzer capture",
                    ),
                basis =
                    UniverseProposalBasis(
                        memberIds = listOf(drift.id),
                        affinity = 1.4,
                        affinityRatio = 2.0,
                    ),
            )
        service.acceptProposal(library, user, captureId)
        val captured = dao.getMembershipsForAtom(drift.id).single()
        assertEquals("capture-target", captured.galaxyId)
        assertEquals("ANCHOR", captured.role)
        assertEquals("MANUAL", captured.origin)

        service.create(
            library = library,
            actor = aire,
            name = "Follow target",
            reason = "fixture",
            id = "follow-target",
        )
        val old =
            MemoryAtom(
                id = "md_old",
                memoryId = library,
                statement = "长期项目的世界观角色设定与主要关系已经整理完成",
                topic = "世界观",
                sourceKind = "MARKDOWN",
                sourceRef = "memory/world.md",
                state = MemoryAtomState.TOMBSTONED,
                activation = 0.0,
                createdAt = now++,
                updatedAt = now++,
            )
        val newer =
            old.copy(
                id = "md_new",
                statement = "长期项目世界观的角色设定与主要关系已经整理完成",
                state = MemoryAtomState.ACTIVE,
                activation = 1.0,
                createdAt = now++,
                updatedAt = now++,
            )
        atoms.upsert(old)
        atoms.upsert(newer)
        service.assign(
            library = library,
            actor = aire,
            atomIds = listOf(old.id),
            galaxyId = "follow-target",
            anchor = true,
            reason = "fixture old membership",
        )
        val followRevision = requireNotNull(dao.getGalaxy("follow-target")).revision
        val followId =
            insertProposal(
                id = "p5-follow",
                kind = UniverseProposalKind.FOLLOW_ATOM_ID,
                operation =
                    PendingGalaxyOperation(
                        kind = "FOLLOW_ATOM_ID",
                        sourceIds = listOf("follow-target"),
                        oldAtomId = old.id,
                        newAtomId = newer.id,
                        expectedRevisions = mapOf("follow-target" to followRevision),
                        reason = "accept follow atom id",
                    ),
                basis =
                    UniverseProposalBasis(
                        memberIds = listOf(old.id, newer.id),
                        similarity = 0.9,
                    ),
            )
        val oldStatement = requireNotNull(atoms.getAtom(library, old.id)).statement
        val newStatement = requireNotNull(atoms.getAtom(library, newer.id)).statement
        service.acceptProposal(library, aire, followId)
        val followed = dao.getMembershipsForAtom(newer.id)
        assertTrue(followed.any { it.galaxyId == "follow-target" && it.origin == "AIRE" })
        assertTrue(followed.count { it.role == "ANCHOR" } <= 1)
        assertEquals(oldStatement, requireNotNull(atoms.getAtom(library, old.id)).statement)
        assertEquals(newStatement, requireNotNull(atoms.getAtom(library, newer.id)).statement)
        assertTrue(dao.getMembershipsForAtom(old.id).any { it.galaxyId == "follow-target" })
    }

    @Test
    fun p5_d20_reviewMembershipIsIgnoredByAnalyzerInput() = runBlocking<Unit> {
        val atom = atoms.create(library, "待整理 REVIEW 星系里的原子仍应作为漂流事实参与分析")
        dao.insertGalaxy(
            MemoryGalaxyEntity(
                id = "review",
                memoryId = library,
                name = "Review only",
                createdByActorId = "migration",
                createdAt = now++,
                updatedAt = now++,
                status = "REVIEW",
                lockLevel = "CONFIRM",
                revision = 1,
            )
        )
        dao.insertMembership(
            MemoryGalaxyMembershipEntity(
                galaxyId = "review",
                atomId = atom.id,
                addedByActorId = "migration",
                createdAt = now++,
                updatedAt = now++,
            )
        )
        val source = RoomUniverseAnalysisSource(db, atoms)
        val input = source.load(library, now, MemoryUniversePolicy())
        assertTrue(input.memberships.any { it.galaxyId == "review" })

        val analysis =
            UniverseAnalyzer.analyze(
                input = input,
                previousProposals = emptyList(),
                recentChanges = emptyList(),
                policy = MemoryUniversePolicy(),
                now = now,
            )
        assertEquals(0, analysis.metrics.activeGalaxyCount)
        assertTrue(analysis.proposals.none { "review" in it.payload.sourceIds || it.payload.targetId == "review" })
    }

    @Test
    fun p5_d21_autoCannotAcceptAndConsolidationToolSetHasNoProposalTool() = runBlocking<Unit> {
        service.create(
            library = library,
            actor = aire,
            name = "Open",
            reason = "fixture",
            id = "open",
        )
        val atom = atoms.create(library, "auto actor must never accept this capture proposal")
        val revision = requireNotNull(dao.getGalaxy("open")).revision
        val proposalId =
            insertProposal(
                id = "p5-auto-denied",
                kind = UniverseProposalKind.CAPTURE,
                operation =
                    PendingGalaxyOperation(
                        kind = "CAPTURE",
                        sourceIds = emptyList(),
                        targetId = "open",
                        atomIds = listOf(atom.id),
                        expectedRevisions = mapOf("open" to revision),
                    ),
                basis = UniverseProposalBasis(memberIds = listOf(atom.id), affinity = 1.2, affinityRatio = 2.0),
            )
        val error =
            runCatching {
                service.acceptProposal(
                    library,
                    UniverseActor.Auto("aire:p5", "analyzer"),
                    proposalId,
                )
            }.exceptionOrNull()
        assertTrue(error is ActorNotAllowed)
        assertEquals("PENDING", requireNotNull(universe.proposal(proposalId)).status)
        assertTrue(dao.getMembershipsForAtom(atom.id).isEmpty())

        val organizationTools =
            buildMemoryGalaxyTools(
                assistant = Assistant(enableMemory = true),
                repository = repository,
                service = service,
                organizeOnly = true,
            )
        assertFalse(organizationTools.any { it.name == MEMORY_UNIVERSE_PROPOSALS_TOOL })

        val off =
            Settings(
                memoryUniversePolicies =
                    mapOf(
                        library to
                            MemoryUniversePolicy(
                                autoMode = UniverseAutoMode.OFF,
                                calibrationUntil = now - DAY_MS,
                            )
                    )
            )
        val afterCalibration = off.ensureMemoryUniversePolicy(library, now + 100L * DAY_MS)
        assertEquals(UniverseAutoMode.OFF, afterCalibration.memoryUniversePolicies.getValue(library).autoMode)
        assertEquals(off.memoryUniversePolicies.getValue(library).calibrationUntil,
            afterCalibration.memoryUniversePolicies.getValue(library).calibrationUntil)
    }

    @Test
    fun p5_t6_userAndAireRaceSameProposalOnlyOneStructuralChangeSucceeds() = runBlocking<Unit> {
        service.create(
            library = library,
            actor = aire,
            name = "Race target",
            reason = "fixture",
            id = "race-target",
        )
        val atom = atoms.create(library, "same proposal concurrent acceptance atom")
        val revision = requireNotNull(dao.getGalaxy("race-target")).revision
        val proposalId =
            insertProposal(
                id = "p5-race",
                kind = UniverseProposalKind.CAPTURE,
                operation =
                    PendingGalaxyOperation(
                        kind = "CAPTURE",
                        sourceIds = emptyList(),
                        targetId = "race-target",
                        atomIds = listOf(atom.id),
                        expectedRevisions = mapOf("race-target" to revision),
                        reason = "race",
                    ),
                basis = UniverseProposalBasis(memberIds = listOf(atom.id), affinity = 1.3, affinityRatio = 2.2),
            )

        val gate = CompletableDeferred<Unit>()
        val actors = listOf<UniverseActor>(user, aire)
        val results =
            actors.map { actor ->
                async(Dispatchers.Default) {
                    gate.await()
                    runCatching { service.acceptProposal(library, actor, proposalId) }
                }
            }.also { gate.complete(Unit) }.awaitAll()

        assertEquals(1, results.count { it.isSuccess })
        assertEquals(1, results.count { it.isFailure })
        assertEquals("ACCEPTED", requireNotNull(universe.proposal(proposalId)).status)
        assertEquals(1, dao.getMembershipsForAtom(atom.id).count { it.galaxyId == "race-target" })
        assertEquals(
            1,
            universe.changes(library, 200, 0).count {
                it.kind == "ASSIGN" && it.proposalId == proposalId
            },
        )
    }

    @Test
    fun p5_runnerProposalLifecycleExpiresAndStalesPendingPayloads() = runBlocking<Unit> {
        val persistence = RoomUniverseProposalPersistence(db)
        val policy = MemoryUniversePolicy(proposalTtlDays = 21)
        val galaxy = GalaxyAnalysisSnapshot("life-g", "ACTIVE", revision = 1)
        val current =
            UniverseAnalysisInput(
                memoryId = library,
                atoms = emptyList(),
                galaxies = listOf(galaxy),
            )
        val first =
            AnalyzerProposal(
                kind = UniverseProposalKind.CAPTURE,
                fingerprint = "life-expire",
                score = 1.2,
                runsObserved = 1,
                firstSeenAt = now,
                lastSeenAt = now,
                payload =
                    UniverseProposalPayload(
                        targetId = "life-g",
                        atomIds = listOf("atom-expire"),
                        expectedRevisions = mapOf("life-g" to 1),
                    ),
                basis =
                    UniverseProposalBasis(
                        memberIds = listOf("atom-expire"),
                        affinity = 1.2,
                        affinityRatio = 2.0,
                    ),
            )
        persistence.reconcile(
            library,
            AnalysisResult(
                proposals = listOf(first),
                nebulae = emptyList(),
                metrics = UniverseAnalysisMetrics(0, 1, 0, 0, 1, 0),
            ),
            current,
            policy,
            now,
        )
        val pending = requireNotNull(universe.proposalByFingerprint(library, "CAPTURE", "life-expire"))
        assertEquals("PENDING", pending.status)
        assertNotNull(pending.expiresAt)

        persistence.reconcile(
            library,
            AnalysisResult(emptyList(), emptyList(), UniverseAnalysisMetrics(0, 1, 0, 0, 0, 0)),
            current,
            policy,
            now + 22L * DAY_MS,
        )
        assertEquals("EXPIRED", requireNotNull(universe.proposal(pending.id)).status)

        val staleCandidate =
            first.copy(
                fingerprint = "life-stale",
                lastSeenAt = now + 23L * DAY_MS,
                payload =
                    first.payload.copy(
                        atomIds = listOf("atom-stale"),
                        expectedRevisions = mapOf("life-g" to 1),
                    ),
                basis = first.basis.copy(memberIds = listOf("atom-stale")),
            )
        persistence.reconcile(
            library,
            AnalysisResult(
                proposals = listOf(staleCandidate),
                nebulae = emptyList(),
                metrics = UniverseAnalysisMetrics(0, 1, 0, 0, 1, 0),
            ),
            current,
            policy,
            now + 23L * DAY_MS,
        )
        val stale = requireNotNull(universe.proposalByFingerprint(library, "CAPTURE", "life-stale"))
        persistence.reconcile(
            library,
            AnalysisResult(emptyList(), emptyList(), UniverseAnalysisMetrics(0, 1, 0, 0, 0, 0)),
            current.copy(galaxies = listOf(galaxy.copy(revision = 2))),
            policy,
            now + 24L * DAY_MS,
        )
        assertEquals("STALE", requireNotNull(universe.proposal(stale.id)).status)
    }

    private suspend fun insertProposal(
        id: String,
        kind: UniverseProposalKind,
        operation: PendingGalaxyOperation,
        basis: UniverseProposalBasis,
    ): String {
        val created = now++
        universe.upsertProposal(
            MemoryGalaxyProposalEntity(
                id = id,
                memoryId = library,
                kind = kind.name,
                status = "PENDING",
                fingerprint = "fp:$id",
                payloadJson = JsonInstant.encodeToString(operation),
                basisJson = JsonInstant.encodeToString(basis),
                score = 1.0,
                runsObserved = basis.runsObserved,
                firstSeenAt = created,
                lastSeenAt = created,
                expiresAt = created + 21L * DAY_MS,
                createdAt = created,
                updatedAt = created,
            )
        )
        return id
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
