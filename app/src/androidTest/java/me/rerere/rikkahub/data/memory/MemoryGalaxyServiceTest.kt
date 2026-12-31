package me.rerere.rikkahub.data.memory

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.MemoryGalaxyToolNames
import me.rerere.rikkahub.data.ai.tools.buildMemoryGalaxyTools
import me.rerere.rikkahub.data.ai.tools.galaxyTransferTool
import me.rerere.rikkahub.data.ai.tools.memoryUniverseProposalsTool
import me.rerere.rikkahub.data.ai.tools.memoryUniverseHistoryTool
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.memory.universe.*
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncConflictChoice
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncV2Codec
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncFileV2
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalysisRunner
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.AireLedger
import me.rerere.rikkahub.data.repository.AIRE_LEDGER_LOCAL
import me.rerere.rikkahub.data.repository.AIRE_LEDGER_REMOTE
import me.rerere.rikkahub.data.repository.GitHubTextFile
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.MemoryWriteResult
import me.rerere.rikkahub.data.repository.ledgerRevision
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.GalaxyTransferService
import me.rerere.rikkahub.data.repository.LegacyGalaxyTransferChange
import me.rerere.rikkahub.data.repository.LegacyGalaxyTransferState
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.repository.projectMemoryStars
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveControls
import me.rerere.rikkahub.ui.pages.memory.universe.buildArchiveUiState
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSearch
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class MemoryGalaxyServiceTest {
    private lateinit var db: AppDatabase
    private lateinit var atoms: AtomicMemoryRepository
    private lateinit var service: MemoryGalaxyService
    private lateinit var repository: MemoryGalaxyRepository
    private var now = 1000L
    private val library = "test:universe-p2"
    private val user = UniverseActor.User
    private val aire = UniverseActor.Aire("aire:p2")
    private val auto = UniverseActor.Auto("aire:p2", "consolidation")
    private val dao get() = db.memoryGalaxyDao()
    private val universe get() = db.memoryUniverseDao()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        atoms = AtomicMemoryRepository(db.memoryAtomDao(), db.objectReferenceDao()) { now++ }
        service = MemoryGalaxyService(db, clock = { now++ })
        repository = MemoryGalaxyRepository(dao, db.memoryAtomDao(), service) { now++ }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun create(id: String, name: String = id, actor: UniverseActor = user): ChangeReceipt =
        service.create(library, actor, name, reason = "test", id = id)

    private suspend fun row(id: String) = requireNotNull(dao.getGalaxy(id))

    private suspend fun anchor(atomId: String): String? {
        val values = dao.getMembershipsForAtom(atomId).filter { it.role == "ANCHOR" }
        assertTrue("one anchor per atom", values.size <= 1)
        values.forEach { assertEquals("ACTIVE", row(it.galaxyId).status) }
        return values.singleOrNull()?.galaxyId
    }

    private suspend fun changes() = universe.changes(library, 1000, 0)

    @Test
    fun ledgerRefreshIsScopedVersionedAndPreservesManualPlacement() = runBlocking<Unit> {
        val files = MemoryRepository(db.memoryDao(), atoms)
        val source = AireLedger(db, files, service)
        val revision = "1".repeat(40)
        val first = GitHubTextFile(AIRE_LEDGER_REMOTE, "a".repeat(40),
            "## 关于隐\n- 喜欢海边\n- 喜欢海边\n## 当前关注\n- 合成项目甲")
        assertTrue(runCatching { source.install(library, aire, null, revision, first) }.isFailure)
        val initial = source.install(library, user, null, revision, first)
        assertEquals(2, initial.total)
        assertEquals(2, initial.placed)
        val old = requireNotNull(files.getFile(library, AIRE_LEDGER_LOCAL))
        assertEquals(revision, old.ledgerRevision())
        val profile = atoms.getAtoms(library).single { it.topic == "关于隐" }
        assertEquals(AIRE_LEDGER_LOCAL, profile.sourceRef)
        assertEquals("喜欢海边", profile.sourceExcerpt)
        assertEquals("about_yin", row(requireNotNull(anchor(profile.id))).seedKey)
        val other = requireNotNull(dao.findBySeedKey(library, "others"))
        service.assign(library, user, listOf(profile.id), other.id, anchor = true)
        val repeat = source.install(library, aire, old, revision, first)
        assertTrue(repeat.unchanged)
        assertEquals(0, repeat.added)
        val newer = first.copy(sha = "b".repeat(40), text = first.text.replace("甲", "乙"))
        val result = source.install(library, aire, old, "2".repeat(40), newer)
        assertEquals(1, result.added)
        assertEquals(1, result.retired)
        assertEquals(other.id, anchor(profile.id))
        assertTrue(runCatching { source.install(library, user, old, revision, first) }.isFailure)
        val latest = requireNotNull(files.getFile(library, AIRE_LEDGER_LOCAL))
        assertTrue(runCatching { source.install(library, user, latest, revision, first.copy(text = "invalid")) }.isFailure)
        assertTrue(files.writeFile(library, AIRE_LEDGER_LOCAL, "rewrite") is MemoryWriteResult.Rejected)
        assertEquals(latest, files.getFile(library, AIRE_LEDGER_LOCAL))
        assertTrue(atoms.getAtoms("other").isEmpty())
        assertNull(files.getFile("other", AIRE_LEDGER_LOCAL))
        val restored = source.install(library, user, latest, revision, first)
        assertEquals(2, restored.total)
        assertEquals(other.id, anchor(profile.id))
        assertTrue(files.deleteFile(library, AIRE_LEDGER_LOCAL) is MemoryWriteResult.Success)
        assertEquals(2, source.install(library, user, null, revision, first).total)
        assertTrue(atoms.getAtoms(library).any { it.topic == "关于隐" && it.id != profile.id })
    }

    @Test
    fun p3_syncConflictIsIdempotentBlocksAutoAndProtectsSeedIdentity() = runBlocking<Unit> {
        service.ensureUniverseBootstrap(library)
        val seed = requireNotNull(dao.findBySeedKey(library, "about_yin"))
        val codec = GalaxySyncV2Codec()
        val localFile =
            codec.galaxyFile(
                seed,
                dao.getMembershipsForGalaxy(seed.id),
                universe.aliasesForGalaxy(seed.id),
            )
        val remoteFile = localFile.copy(galaxy = seed.copy(seedKey = null, name = "Remote renamed seed"))
        assertEquals(
            GalaxySyncV2ApplyResult.CONFLICT,
            service.applySyncedGalaxyV2(
                library,
                remoteFile,
                seed.revision,
                GalaxySyncSource("binding", "branch", "galaxies/${seed.id}.json"),
            ),
        )
        val first =
            service.recordSyncConflict(
                library,
                localFile,
                remoteFile,
                GalaxySyncSource("binding", "branch", "galaxies/${seed.id}.json"),
                "local-hash",
                "remote-hash",
            )
        val second =
            service.recordSyncConflict(
                library,
                localFile,
                remoteFile,
                GalaxySyncSource("binding", "branch", "galaxies/${seed.id}.json"),
                "local-hash",
                "remote-hash",
            )
        assertEquals(first, second)
        assertEquals(
            1,
            universe.proposalsByStatus(library, "PENDING").count { it.kind == "SYNC_CONFLICT" },
        )

        val atom = atoms.create(library, "blocked auto membership")
        val failure =
            runCatching {
                service.assign(library, auto, listOf(atom.id), seed.id, reason = "auto")
            }.exceptionOrNull()
        assertTrue(failure is SyncConflictPending)
        assertEquals("about_yin", row(seed.id).seedKey)
    }

    @Test
    fun p3_resolveSyncConflictSupportsKeepRemoteAndMembershipUnion() = runBlocking<Unit> {
        val codec = GalaxySyncV2Codec()

        suspend fun conflict(
            id: String,
            remoteName: String,
            remoteMembers: List<MemoryGalaxyMembershipEntity> = emptyList(),
        ): String {
            create(id, "Local $id")
            val local = row(id)
            val localFile =
                codec.galaxyFile(
                    local,
                    dao.getMembershipsForGalaxy(id),
                    universe.aliasesForGalaxy(id),
                )
            val remoteFile =
                codec.galaxyFile(
                    local.copy(name = remoteName),
                    remoteMembers,
                    emptyList(),
                )
            return service.recordSyncConflict(
                library,
                localFile,
                remoteFile,
                GalaxySyncSource("binding", "branch", "galaxies/$id.json"),
                "local-$id",
                "remote-$id",
            )
        }

        val keep = conflict("keep", "Remote keep")
        val keepReceipt = service.resolveSyncConflict(keep, GalaxySyncConflictChoice.KEEP_LOCAL)
        assertEquals("SYNC_RESOLVE", keepReceipt.summary)
        assertEquals("Local keep", row("keep").name)
        assertEquals("ACCEPTED", requireNotNull(universe.proposal(keep)).status)
        assertEquals(
            GalaxySyncConflictChoice.KEEP_LOCAL,
            service.resolvedSyncConflictChoice(library, "keep", "remote-keep"),
        )

        val take = conflict("take", "Remote take")
        val takeReceipt = service.resolveSyncConflict(take, GalaxySyncConflictChoice.TAKE_REMOTE)
        assertEquals("SYNC_RESOLVE", takeReceipt.summary)
        assertEquals("Remote take", row("take").name)
        assertEquals("ACCEPTED", requireNotNull(universe.proposal(take)).status)

        create("union", "Local union")
        val a = atoms.create(library, "local member")
        val b = atoms.create(library, "remote member")
        service.assign(library, user, listOf(a.id), "union")
        val local = row("union")
        val localMember = dao.getMembershipsForGalaxy("union").single()
        val remoteMember =
            MemoryGalaxyMembershipEntity(
                galaxyId = "union",
                atomId = b.id,
                addedByActorId = "remote:user",
                createdAt = now++,
                role = "MEMBER",
                origin = "MANUAL",
                locked = true,
                confidence = null,
                updatedAt = now++,
            )
        val localFile =
            codec.galaxyFile(local, listOf(localMember), universe.aliasesForGalaxy("union"))
        val remoteFile =
            codec.galaxyFile(local.copy(name = "Remote ignored"), listOf(remoteMember), emptyList())
        val unionProposal =
            service.recordSyncConflict(
                library,
                localFile,
                remoteFile,
                GalaxySyncSource("binding", "branch", "galaxies/union.json"),
                "local-union",
                "remote-union",
            )
        service.resolveSyncConflict(unionProposal, GalaxySyncConflictChoice.UNION_MEMBERSHIPS)
        assertEquals("Local union", row("union").name)
        assertEquals(setOf(a.id, b.id), dao.getMembershipsForGalaxy("union").map { it.atomId }.toSet())
        assertTrue(dao.getMembershipsForAtom(a.id).count { it.role == "ANCHOR" } <= 1)
        assertTrue(dao.getMembershipsForAtom(b.id).count { it.role == "ANCHOR" } <= 1)

        val resolveKinds = changes().filter { it.kind == "SYNC_RESOLVE" }
        assertTrue(resolveKinds.size >= 3)
    }

    @Test
    fun p3_d18_reviewSeedAndMembershipRoundTripPreservesOrganizationFacts() = runBlocking<Unit> {
        val atom = atoms.create(library, "review member")
        val review =
            MemoryGalaxyEntity(
                id = "review-sync",
                memoryId = library,
                name = "Review synced",
                description = "review body",
                colorKey = "violet",
                createdByActorId = "remote:aire",
                createdAt = 10,
                updatedAt = 20,
                origin = "SYNC",
                status = "REVIEW",
                lockLevel = "CONFIRM",
                formHint = "RING",
                revision = 4,
            )
        val member =
            MemoryGalaxyMembershipEntity(
                galaxyId = review.id,
                atomId = atom.id,
                addedByActorId = "remote:aire",
                createdAt = 11,
                role = "MEMBER",
                origin = "AIRE",
                locked = true,
                confidence = 0.73,
                updatedAt = 19,
            )
        val codec = GalaxySyncV2Codec()
        assertEquals(
            GalaxySyncV2ApplyResult.APPLIED,
            service.applySyncedGalaxyV2(
                library,
                codec.galaxyFile(review, listOf(member), emptyList()),
                expectedRevision = null,
                source = GalaxySyncSource("binding", "branch", "galaxies/review-sync.json"),
            ),
        )
        assertEquals("REVIEW", row(review.id).status)
        assertEquals(member, dao.getMembershipsForGalaxy(review.id).single())
        assertTrue(repository.observeReview(library).first().any { it.id == review.id })
        assertFalse(repository.observe(library).first().any { it.id == review.id })

        service.ensureUniverseBootstrap(library)
        val seed = requireNotNull(dao.findBySeedKey(library, "about_yin"))
        val remoteSeed =
            codec.galaxyFile(
                seed.copy(
                    name = "关于隐 · renamed elsewhere",
                    status = "ARCHIVED",
                    archivedAt = now++,
                    revision = seed.revision + 3,
                    updatedAt = now++,
                ),
                dao.getMembershipsForGalaxy(seed.id).map { it.copy(role = "MEMBER") },
                universe.aliasesForGalaxy(seed.id),
            )
        assertEquals(
            GalaxySyncV2ApplyResult.APPLIED,
            service.applySyncedGalaxyV2(
                library,
                remoteSeed,
                expectedRevision = seed.revision,
                source = GalaxySyncSource("binding", "branch", "galaxies/${seed.id}.json"),
            ),
        )
        val renamedSeed = row(seed.id)
        assertEquals("about_yin", renamedSeed.seedKey)
        assertEquals("ARCHIVED", renamedSeed.status)
        assertEquals("关于隐 · renamed elsewhere", renamedSeed.name)
    }

    @Test
    fun p3_d18_changeImportIsAppendOnlyAndConvergesLineageAliasesAndActor() = runBlocking<Unit> {
        create("parent", "Parent")
        create("child", "Child")
        val merge = service.merge(library, user, listOf("parent"), "child")
        val remoteChange = requireNotNull(universe.change(merge.changeId))
        val codec = GalaxySyncV2Codec()

        val otherDb =
            Room.inMemoryDatabaseBuilder(
                InstrumentationRegistry.getInstrumentation().targetContext,
                AppDatabase::class.java,
            ).allowMainThreadQueries().build()
        val otherService = MemoryGalaxyService(otherDb, clock = { now++ })
        try {
            otherService.create(library, user, "Parent", id = "parent")
            otherService.create(library, user, "Child", id = "child")
            val source = GalaxySyncSource("binding", "branch", "changes/${remoteChange.id}.json")
            val file = codec.changeFile(remoteChange)

            assertEquals(
                GalaxySyncV2ChangeImportResult.IMPORTED,
                otherService.importSyncedChange(library, file, source),
            )
            val imported = requireNotNull(otherDb.memoryUniverseDao().change(remoteChange.id))
            assertEquals(remoteChange.id, imported.id)
            assertEquals(remoteChange.actorKind, imported.actorKind)
            assertEquals(remoteChange.actorId, imported.actorId)
            assertTrue(imported.basisJson.orEmpty().contains("syncedFrom"))
            assertEquals(
                remoteChange.id,
                otherDb.memoryUniverseDao().lineageByParent("parent").single().changeId,
            )

            assertEquals(
                GalaxySyncV2ChangeImportResult.IDENTICAL,
                otherService.importSyncedChange(library, file, source),
            )
            assertEquals(
                1,
                otherDb.memoryUniverseDao().changes(library, 1000, 0).count { it.id == remoteChange.id },
            )
        } finally {
            otherDb.close()
        }
    }

    @Test
    fun p3_d18_differentGalaxyEditsConvergeWithoutConflict() = runBlocking<Unit> {
        val otherDb =
            Room.inMemoryDatabaseBuilder(
                InstrumentationRegistry.getInstrumentation().targetContext,
                AppDatabase::class.java,
            ).allowMainThreadQueries().build()
        var otherNow = 1000L
        val otherService = MemoryGalaxyService(otherDb, clock = { otherNow++ })
        val codec = GalaxySyncV2Codec()

        suspend fun baseline(target: MemoryGalaxyService) {
            target.create(library, user, "A one", id = "a1")
            target.create(library, user, "A two", id = "a2")
            target.create(library, user, "B one", id = "b1")
        }

        suspend fun file(database: AppDatabase, id: String): GalaxySyncFileV2 {
            val g = requireNotNull(database.memoryGalaxyDao().getGalaxy(id))
            return codec.galaxyFile(
                g,
                database.memoryGalaxyDao().getMembershipsForGalaxy(id),
                database.memoryUniverseDao().aliasesForGalaxy(id),
            )
        }

        try {
            baseline(service)
            baseline(otherService)

            val merge = service.merge(library, user, listOf("a1"), "a2")
            val rename = otherService.rename(library, user, "b1", "B renamed")

            for (id in listOf("a1", "a2")) {
                val localRevision = requireNotNull(otherDb.memoryGalaxyDao().getGalaxy(id)).revision
                assertEquals(
                    GalaxySyncV2ApplyResult.APPLIED,
                    otherService.applySyncedGalaxyV2(
                        library,
                        file(db, id),
                        localRevision,
                        GalaxySyncSource("binding", "branch", "galaxies/$id.json"),
                    ),
                )
            }
            val aRevision = requireNotNull(dao.getGalaxy("b1")).revision
            assertEquals(
                GalaxySyncV2ApplyResult.APPLIED,
                service.applySyncedGalaxyV2(
                    library,
                    file(otherDb, "b1"),
                    aRevision,
                    GalaxySyncSource("binding", "branch", "galaxies/b1.json"),
                ),
            )

            val mergeChange = requireNotNull(universe.change(merge.changeId))
            val renameChange = requireNotNull(otherDb.memoryUniverseDao().change(rename.changeId))
            assertEquals(
                GalaxySyncV2ChangeImportResult.IMPORTED,
                otherService.importSyncedChange(
                    library,
                    codec.changeFile(mergeChange),
                    GalaxySyncSource("binding", "branch", "changes/${merge.changeId}.json"),
                ),
            )
            assertEquals(
                GalaxySyncV2ChangeImportResult.IMPORTED,
                service.importSyncedChange(
                    library,
                    codec.changeFile(renameChange),
                    GalaxySyncSource("binding", "branch", "changes/${rename.changeId}.json"),
                ),
            )

            assertEquals("MERGED", row("a1").status)
            assertEquals("MERGED", requireNotNull(otherDb.memoryGalaxyDao().getGalaxy("a1")).status)
            assertEquals("a2", row("a1").redirectToId)
            assertEquals("a2", requireNotNull(otherDb.memoryGalaxyDao().getGalaxy("a1")).redirectToId)
            assertEquals("B renamed", row("b1").name)
            assertEquals("B renamed", requireNotNull(otherDb.memoryGalaxyDao().getGalaxy("b1")).name)
            assertEquals(
                universe.aliasesForGalaxy("a2"),
                otherDb.memoryUniverseDao().aliasesForGalaxy("a2"),
            )
            assertEquals(
                universe.lineageByParent("a1"),
                otherDb.memoryUniverseDao().lineageByParent("a1"),
            )
            assertEquals(
                (service.resolve(library, "a1") as GalaxyResolution.Resolved).galaxy.id,
                (otherService.resolve(library, "a1") as GalaxyResolution.Resolved).galaxy.id,
            )
            assertTrue(
                universe.proposalsByStatus(library, "PENDING").none { it.kind == "SYNC_CONFLICT" }
            )
            assertTrue(
                otherDb.memoryUniverseDao().proposalsByStatus(library, "PENDING")
                    .none { it.kind == "SYNC_CONFLICT" }
            )
        } finally {
            otherDb.close()
        }
    }

    @Test
    fun p3_d18_deterministicBirthCreatesOneIdentityAcrossIndependentDatabases() = runBlocking<Unit> {
        val otherDb =
            Room.inMemoryDatabaseBuilder(
                InstrumentationRegistry.getInstrumentation().targetContext,
                AppDatabase::class.java,
            ).allowMainThreadQueries().build()
        val otherAtoms = AtomicMemoryRepository(otherDb.memoryAtomDao(), otherDb.objectReferenceDao()) { now++ }
        val otherService = MemoryGalaxyService(otherDb, clock = { now++ })
        val codec = GalaxySyncV2Codec()
        try {
            val sourceAtoms =
                listOf(
                    atoms.create(library, "core one"),
                    atoms.create(library, "core two"),
                    atoms.create(library, "core three"),
                )
            for (atom in sourceAtoms) otherAtoms.upsert(atom)
            val ids = sourceAtoms.map { it.id }
            val aId = MemoryGalaxyService.deterministicBirthId(library, ids)
            val bId = MemoryGalaxyService.deterministicBirthId(library, ids.reversed())
            assertEquals(aId, bId)

            service.create(library, user, "Birth result", atomIds = ids, id = aId)
            otherService.create(library, user, "Birth result", atomIds = ids.reversed(), id = bId)
            val sourceRow = requireNotNull(dao.getGalaxy(aId))
            val sourceFile =
                codec.galaxyFile(
                    sourceRow,
                    dao.getMembershipsForGalaxy(aId),
                    universe.aliasesForGalaxy(aId),
                )
            val otherRevision = requireNotNull(otherDb.memoryGalaxyDao().getGalaxy(bId)).revision
            assertEquals(
                GalaxySyncV2ApplyResult.APPLIED,
                otherService.applySyncedGalaxyV2(
                    library,
                    sourceFile,
                    otherRevision,
                    GalaxySyncSource("binding", "branch", "galaxies/$aId.json"),
                ),
            )
            assertEquals(
                1,
                otherDb.memoryGalaxyDao().getGalaxies(library).count { it.id == aId },
            )
        } finally {
            otherDb.close()
        }
    }

    @Test
    fun d7_crudWritesOneChangeAndAdvancesRevision() = runBlocking<Unit> {
        val created = create("g", "Original")
        assertEquals(1, created.revision)
        val rename = service.rename(library, user, "g", "Renamed", 1)
        assertEquals(2, rename.revision)
        assertEquals("Original", universe.aliasesForGalaxy("g").single().alias)
        assertEquals("g", (service.resolve(library, "Original") as GalaxyResolution.Resolved).galaxy.id)
        assertEquals(3, service.describe(library, user, "g", "Description", 2).revision)
        assertEquals(4, service.setVisual(library, user, "g", "blue", "spiral", 3).revision)
        assertEquals(5, service.archive(library, user, "g", 4).revision)
        assertEquals("ARCHIVED", row("g").status)
        assertEquals(6, service.restore(library, user, "g", 5).revision)
        val restored = row("g")
        assertEquals("ACTIVE", restored.status)
        assertEquals("Description", restored.description)
        assertEquals("spiral", restored.formHint)
        assertEquals("blue", restored.colorKey)
        assertEquals(6, changes().size)
        assertEquals(
            setOf("CREATE", "RENAME", "DESCRIBE", "VISUAL", "ARCHIVE", "RESTORE"),
            changes().map { it.kind }.toSet(),
        )
        assertEquals(6, db.daddyHomeDao().observeRecentAudit(user.id).first().size)
        val failure = runCatching { service.rename(library, user, "g", "Stale", 2) }.exceptionOrNull()
        assertTrue(failure is StaleRevision)
        assertEquals("Renamed", row("g").name)
        assertEquals(6, changes().size)
    }

    @Test
    fun d8_membershipReplacementAndAnchorMigrationPreserveHistory() = runBlocking<Unit> {
        create("g1")
        create("g2")
        create("g3")
        val atom = atoms.create(library, "one shared memory")
        service.assign(library, user, listOf(atom.id), "g1")
        service.assign(library, user, listOf(atom.id), "g2")
        assertEquals("g1", anchor(atom.id))
        service.setAnchor(library, user, atom.id, "g2")
        assertEquals("g2", anchor(atom.id))
        service.archive(library, user, "g2")
        assertEquals("g1", anchor(atom.id))
        assertEquals(
            "MEMBER",
            dao.getMembershipsForGalaxy("g2").single().role,
        )
        service.setMemberships(library, user, atom.id, listOf("g3"))
        assertEquals("g3", anchor(atom.id))
        assertEquals(setOf("g2", "g3"), dao.getMembershipsForAtom(atom.id).map { it.galaxyId }.toSet())
        assertTrue(runCatching { service.unassign(library, user, listOf(atom.id), "g3") }.isFailure)
        assertEquals("g3", anchor(atom.id))
        assertEquals(setOf("g2", "g3"), dao.getMembershipsForAtom(atom.id).map { it.galaxyId }.toSet())
        service.restore(library, user, "g2")
        service.unassign(library, user, listOf(atom.id), "g3")
        assertEquals("g2", dao.getMembershipsForAtom(atom.id).single().galaxyId)
        assertEquals("g2", anchor(atom.id))
        assertNotNull(db.memoryAtomDao().getAtom(atom.id))
    }

    @Test
    fun membershipEditCannotCreateDriftAndBatchRollsBack() = runBlocking<Unit> {
        create("g1")
        create("g2")
        val shared = atoms.create(library, "shared memory")
        val single = atoms.create(library, "single home")
        val drift = atoms.create(library, "new memory awaiting classification")
        service.assign(library, user, listOf(shared.id, single.id), "g1")
        service.assign(library, user, listOf(shared.id), "g2")
        val before = changes().map { it.id }.toSet()
        assertTrue(runCatching { service.unassign(library, user, listOf(shared.id, single.id), "g1") }.isFailure)
        assertEquals(before, changes().map { it.id }.toSet())
        assertEquals(setOf("g1", "g2"), dao.getMembershipsForAtom(shared.id).map { it.galaxyId }.toSet())
        assertEquals("g1", dao.getMembershipsForAtom(single.id).single().galaxyId)
        assertTrue(runCatching { service.setMemberships(library, user, single.id, emptyList()) }.isFailure)
        assertEquals("g1", anchor(single.id))
        assertTrue(dao.getMembershipsForAtom(drift.id).isEmpty())
        service.assign(library, user, listOf(drift.id), "g2")
        service.unassign(library, user, listOf(shared.id), "g1")
        assertEquals("g2", anchor(shared.id))
        assertEquals("g2", anchor(drift.id))
    }

    @Test
    fun d9_threeMembershipsProjectTheSameUpdatedAtom() = runBlocking<Unit> {
        val atom = atoms.create(library, "original body")
        for (id in listOf("g1", "g2", "g3")) create(id)
        service.setMemberships(library, user, atom.id, listOf("g1", "g2", "g3"))
        atoms.upsert(atom.copy(statement = "updated body"))
        val projection = projectMemoryStars(atoms.getAtoms(library), repository.observe(library).first())
        for (id in listOf("g1", "g2", "g3")) {
            val member = projection.members.getValue(id).single()
            assertEquals(atom.id, member.id)
            assertEquals("updated body", member.statement)
        }
        assertEquals(1, atoms.getAtoms(library).size)
    }

    @Test
    fun d10_mergeRetainsIdentityAliasesLineageAndResolvesChains() = runBlocking<Unit> {
        create("a", "Old name")
        create("b", "Middle")
        create("c", "Final")
        val atom = atoms.create(library, "shared")
        service.assign(library, user, listOf(atom.id), "a")
        service.assign(library, user, listOf(atom.id), "b")
        val merge = service.merge(library, user, listOf("a"), "b")
        assertEquals("MERGED", row("a").status)
        assertEquals("b", row("a").redirectToId)
        assertTrue(dao.getMembershipsForGalaxy("a").isEmpty())
        assertEquals("b", anchor(atom.id))
        assertEquals("Old name", universe.aliasesForGalaxy("b").single().alias)
        assertEquals(merge.changeId, universe.lineageByParent("a").single().changeId)
        service.merge(library, user, listOf("b"), "c")
        val resolved = service.resolve(library, "a") as GalaxyResolution.Resolved
        assertEquals(listOf("a", "b", "c"), resolved.path)
        assertEquals("c", (service.resolve(library, "Old name") as GalaxyResolution.Resolved).galaxy.id)
        val other = atoms.create(library, "new atom")
        val assigned = service.assign(library, user, listOf(other.id), "a")
        assertEquals("a", assigned.resolvedFrom)
        assertEquals("c", anchor(other.id))
        service.create("test:foreign", user, "Foreign", id = "foreign")
        assertTrue(
            runCatching { service.assign(library, user, listOf(atom.id), "foreign") }.exceptionOrNull() is CrossLibrary
        )
        dao.upsertGalaxy(row("c").copy(status = "MERGED", redirectToId = "a"))
        assertTrue(runCatching { service.resolve(library, "a") }.exceptionOrNull() is ResolutionCycle)
    }

    @Test
    fun d11_spinOffThenCompleteSplitOnlyResolvesCurrentSplitChildren() = runBlocking<Unit> {
        val first = atoms.create(library, "first")
        val second = atoms.create(library, "second")
        val third = atoms.create(library, "third")
        create("s")
        service.assign(library, user, listOf(first.id, second.id, third.id), "s")
        service.split(
            library, user, "s",
            listOf(GalaxySplitGroup("spin", setOf(first.id), id = "spin")),
            retireSource = false,
        )
        assertEquals("ACTIVE", row("s").status)
        assertEquals("spin", anchor(first.id))
        assertEquals(setOf(second.id, third.id), dao.getMembershipsForGalaxy("s").map { it.atomId }.toSet())
        service.split(
            library, user, "s",
            listOf(
                GalaxySplitGroup("large", setOf(second.id, third.id), id = "large"),
                GalaxySplitGroup("small", setOf(second.id), id = "small"),
            ),
            retireSource = true,
        )
        assertEquals("SPLIT", row("s").status)
        val result = service.resolve(library, "s") as GalaxyResolution.Split
        assertEquals(setOf("large", "small"), result.children.map { it.id }.toSet())
        assertEquals(setOf("large", "small"), dao.getMembershipsForAtom(second.id).map { it.galaxyId }.toSet())
        assertEquals("large", anchor(second.id))
    }

    @Test
    fun transferOfLastMembershipIsAtomicAndOneUndoRestoresAllMemberships() = runBlocking<Unit> {
        create("from")
        create("to")
        create("other")
        val atom = atoms.create(library, "transferable atom")
        service.assign(library, user, listOf(atom.id), "from", anchor = true)
        service.assign(library, user, listOf(atom.id), "other")
        val before = dao.getMembershipsForAtom(atom.id).map { it.galaxyId }.toSet()
        val sourceRevision = row("from").revision
        val targetRevision = row("to").revision
        val receipt = service.transferMemberships(library, aire, listOf(atom.id), "from", "to",
            sourceRevision, targetRevision, "same fact belongs elsewhere")
        assertEquals(setOf("to", "other"), dao.getMembershipsForAtom(atom.id).map { it.galaxyId }.toSet())
        assertEquals("to", anchor(atom.id))
        service.undo(library, user, receipt.changeId)
        assertEquals(before, dao.getMembershipsForAtom(atom.id).map { it.galaxyId }.toSet())
        assertEquals("from", anchor(atom.id))

        val single = atoms.create(library, "sole membership")
        service.assign(library, user, listOf(single.id), "from")
        assertTrue(runCatching {
            service.transferMemberships(library, aire, listOf(single.id), "from", "to",
                row("from").revision, targetRevision, "stale target")
        }.isFailure)
        assertEquals(setOf("from"), dao.getMembershipsForAtom(single.id).map { it.galaxyId }.toSet())
        service.lock(library, user, "to", "FIXED")
        assertTrue(runCatching {
            service.transferMemberships(library, aire, listOf(single.id), "from", "to",
                row("from").revision, row("to").revision, "locked target")
        }.isFailure)
        assertEquals(setOf("from"), dao.getMembershipsForAtom(single.id).map { it.galaxyId }.toSet())
        service.unlock(library, user, "to")
        service.transferMemberships(library, aire, listOf(single.id), "from", "to",
            row("from").revision, row("to").revision, "sole membership")
        assertEquals(setOf("to"), dao.getMembershipsForAtom(single.id).map { it.galaxyId }.toSet())
        assertEquals("to", anchor(single.id))
    }

    @Test
    fun d12_undoRenameArchiveAndAssignAndDetectLaterChanges() = runBlocking<Unit> {
        create("g", "before")
        val renamed = service.rename(library, user, "g", "after")
        val undone = service.undo(library, user, renamed.changeId)
        assertEquals("before", row("g").name)
        assertTrue(universe.aliasesForGalaxy("g").isEmpty())
        assertTrue(row("g").revision > requireNotNull(renamed.revision))
        assertEquals(undone.changeId, service.undo(library, user, renamed.changeId).changeId)
        val archive = service.archive(library, user, "g")
        service.undo(library, user, archive.changeId)
        assertEquals("ACTIVE", row("g").status)
        val atom = atoms.create(library, "memory")
        val assign = service.assign(library, user, listOf(atom.id), "g")
        service.undo(library, user, assign.changeId)
        assertTrue(dao.getMembershipsForAtom(atom.id).isEmpty())
        val one = service.rename(library, user, "g", "one")
        val two = service.rename(library, user, "g", "two")
        val error = runCatching { service.undo(library, user, one.changeId) }.exceptionOrNull()
        assertTrue(error is UndoConflict)
        assertTrue((error as UndoConflict).laterChanges.contains(two.changeId))
        assertEquals("two", row("g").name)
    }

    @Test
    fun d12_mergeAndSplitUndoRestoreMembershipsAndRetainChildRows() = runBlocking<Unit> {
        create("s")
        create("t")
        val a = atoms.create(library, "a")
        val b = atoms.create(library, "b")
        service.assign(library, user, listOf(a.id, b.id), "s")
        val merge = service.merge(library, user, listOf("s"), "t")
        service.undo(library, user, merge.changeId)
        assertEquals("ACTIVE", row("s").status)
        assertNull(row("s").redirectToId)
        assertEquals(setOf(a.id, b.id), dao.getMembershipsForGalaxy("s").map { it.atomId }.toSet())
        assertTrue(dao.getMembershipsForGalaxy("t").isEmpty())
        assertTrue(universe.lineageByParent("s").isEmpty())
        assertTrue(universe.aliasesForGalaxy("t").isEmpty())
        assertEquals("s", anchor(a.id))
        val split = service.split(
            library, user, "s",
            listOf(
                GalaxySplitGroup("left", setOf(a.id), id = "left"),
                GalaxySplitGroup("right", setOf(b.id), id = "right"),
            ),
            retireSource = true,
        )
        service.undo(library, user, split.changeId)
        assertEquals("ACTIVE", row("s").status)
        assertEquals("ARCHIVED", row("left").status)
        assertEquals("ARCHIVED", row("right").status)
        assertTrue(universe.lineageByParent("s").isEmpty())
        assertEquals(setOf(a.id, b.id), dao.getMembershipsForGalaxy("s").map { it.atomId }.toSet())
        assertEquals("s", anchor(a.id))
        assertEquals("s", anchor(b.id))
    }

    @Test
    fun d13_confirmPersistsProposalAndUserLockPreventsAireWrite() = runBlocking<Unit> {
        create("s")
        create("t", actor = aire)
        val before = row("s")
        val failure = runCatching { service.merge(library, aire, listOf("s"), "t", "merge") }.exceptionOrNull()
        assertTrue(failure is NeedsUserConfirmation)
        val proposal = universe.proposal((failure as NeedsUserConfirmation).proposalId)
        assertNotNull(proposal)
        assertEquals("MERGE", proposal?.kind)
        assertEquals("PENDING", proposal?.status)
        assertEquals(before, row("s"))
        service.lock(library, user, "s", "FIXED")
        val locked = row("s")
        assertTrue(
            runCatching { service.merge(library, aire, listOf("s"), "t", "merge") }.exceptionOrNull() is LockedByUser
        )
        assertTrue(runCatching { service.unlock(library, aire, "s") }.exceptionOrNull() is LockedByUser)
        assertEquals(locked, row("s"))
        service.rename(library, user, "s", "User override")
        assertTrue(changes().first { it.kind == "RENAME" }.basisJson.orEmpty().contains("overrodeLocks"))
    }

    @Test
    fun d14_d19_seedIdentitySurvivesRenameArchiveRestoreMergeAndSplit() = runBlocking<Unit> {
        service.ensureUniverseBootstrap(library)
        val original = requireNotNull(dao.findBySeedKey(library, "current_focus"))
        service.rename(library, user, original.id, "Renamed focus")
        assertEquals(original.id, (service.resolve(library, original.name) as GalaxyResolution.Resolved).galaxy.id)
        service.archive(library, user, original.id)
        assertNull(service.seedRole(library, "current_focus"))
        MemoryGalaxyService(db, clock = { now++ }).ensureUniverseBootstrap(library)
        assertEquals("ARCHIVED", row(original.id).status)
        service.restoreDefaultSeeds(library)
        assertEquals("Renamed focus", row(original.id).name)
        assertEquals(original.id, service.seedRole(library, "current_focus")?.id)
        create("target")
        val a = atoms.create(library, "a")
        val b = atoms.create(library, "b")
        service.assign(library, user, listOf(a.id, b.id), original.id)
        service.merge(library, user, listOf(original.id), "target")
        MemoryGalaxyService(db, clock = { now++ }).ensureUniverseBootstrap(library)
        service.restoreDefaultSeeds(library)
        assertEquals("MERGED", row(original.id).status)
        assertEquals("current_focus", row(original.id).seedKey)
        assertEquals(original.id, dao.findBySeedKey(library, "current_focus")?.id)
        assertEquals("target", service.seedRole(library, "current_focus")?.id)
        service.split(
            library, user, "target",
            listOf(
                GalaxySplitGroup("large", setOf(a.id, b.id), id = "large"),
                GalaxySplitGroup("small", setOf(a.id), id = "small"),
            ),
            retireSource = true,
        )
        assertEquals("large", service.seedRole(library, "current_focus")?.id)
        assertEquals("MERGED", row(original.id).status)
    }

    @Test
    fun boundedHistoryKeepsManualRemovalAndFilteredPageOrder() = runBlocking<Unit> {
        create("g")
        val blocked = atoms.create(library, "removed by user")
        val fresh = atoms.create(library, "new member")
        create("home")
        service.assign(library, user, listOf(blocked.id), "g")
        service.assign(library, user, listOf(blocked.id), "home")
        val removal = service.unassign(library, user, listOf(blocked.id), "g")
        val seed = requireNotNull(universe.change(removal.changeId))
        // Newer manual receipts with no effective transition must not hide the older removal.
        repeat(132) { n ->
            universe.insertChange(seed.copy(
                id = "newer-" + n.toString().padStart(3, '0'),
                kind = "ASSIGN", beforeJson = seed.afterJson, affectedAtomCount = 0, createdAt = now++,
            ))
        }
        val freshAssignment = service.assign(library, auto, listOf(blocked.id, fresh.id), "g")
        assertEquals("home", dao.getMembershipsForAtom(blocked.id).single().galaxyId)
        assertEquals("g", dao.getMembershipsForAtom(fresh.id).single().galaxyId)
        assertEquals(listOf(removal.changeId), universe.recentStructureIds(library, 500))
        assertTrue(universe.recentStructureIds(library, 128).isEmpty())
        val inspector = ChangeInspectorReadModel(service)
        val page = inspector.loadPage(library, ChangeActorFilter.USER, page = 13, pageSize = 10)
        assertEquals(listOf("newer-001", "newer-000", removal.changeId), page.items.take(3).map { it.id })
        assertFalse(page.hasMore)
        val first = service.history(library, atomId = blocked.id, pageSize = 1)
        assertEquals(removal.changeId, first.single().id)
        assertEquals(seed.beforeJson, first.single().beforeJson)
        assertEquals(freshAssignment.changeId, service.history(library, atomId = fresh.id, pageSize = 1).single().id)
        assertTrue(service.history(library, atomId = blocked.id, pageSize = 10).none { it.id.startsWith("newer-") })
        assertEquals("newer-131", service.history(library, galaxyId = "g", pageSize = 10)
            .first { it.id.startsWith("newer-") }.id)
        // A role-only update and a real transfer must still be discoverable
        // even though the atom existed in both snapshots.
        service.assign(library, user, listOf(fresh.id), "home", anchor = true)
        val anchor = service.setAnchor(library, user, fresh.id, "g")
        assertEquals(anchor.changeId, service.history(library, atomId = fresh.id, pageSize = 1).single().id)
        val moved = service.transferMemberships(library, user, listOf(fresh.id), "g", "home",
            row("g").revision, row("home").revision, "Manual move")
        assertEquals(moved.changeId, service.history(library, atomId = fresh.id, pageSize = 1).single().id)
        assertEquals(listOf("home"), dao.getMembershipsForAtom(fresh.id).map { it.galaxyId })
        assertEquals(removal.changeId, service.history(library, atomId = blocked.id, pageSize = 1).single().id)
    }

    @Test
    fun d15_autoOnlyAddsAndDoesNotUndoManualRemoval() = runBlocking<Unit> {
        create("g")
        val atom = atoms.create(library, "body")
        val added = service.assign(library, auto, listOf(atom.id), "g", reason = "consolidation evidence")
        val change = requireNotNull(universe.change(added.changeId))
        assertEquals("AUTO", change.actorKind)
        assertEquals(auto.id, change.actorId)
        assertEquals("consolidation evidence", change.reason)
        assertTrue(change.basisJson.orEmpty().contains("consolidation"))
        val audit = db.daddyHomeDao().observeRecentAudit(auto.id).first().single()
        assertEquals("MEMORY_GALAXY_ASSIGN", audit.action)
        assertEquals("BACKGROUND_CONSOLIDATION", audit.executionSource)
        assertEquals("AUTO", dao.getMembershipsForAtom(atom.id).single().origin)
        assertTrue(runCatching { service.unassign(library, auto, listOf(atom.id), "g") }.isFailure)
        create("home")
        service.assign(library, user, listOf(atom.id), "home")
        service.unassign(library, user, listOf(atom.id), "g")
        service.assign(library, auto, listOf(atom.id), "g")
        assertEquals("home", dao.getMembershipsForAtom(atom.id).single().galaxyId)
        service.assign(library, user, listOf(atom.id), "g")
        assertTrue(dao.getMembershipsForAtom(atom.id).single { it.galaxyId == "g" }.locked)
    }

    @Test
    fun d20_reviewAllowsOnlyUserKeepMergeAndArchive() = runBlocking<Unit> {
        val atom = atoms.create(library, "review body")
        dao.insertGalaxy(
            MemoryGalaxyEntity(
                id = "review",
                memoryId = library,
                name = "Historical",
                createdByActorId = aire.id,
                createdAt = 1,
                updatedAt = 1,
                status = "REVIEW",
            )
        )
        dao.insertMembership(MemoryGalaxyMembershipEntity("review", atom.id, aire.id, 1))
        assertNull(anchor(atom.id))
        assertTrue(runCatching { service.rename(library, user, "review", "new") }.exceptionOrNull() is ReviewRequiresUser)
        assertTrue(runCatching { service.archive(library, aire, "review") }.exceptionOrNull() is ReviewRequiresUser)
        assertTrue(runCatching { service.assign(library, auto, listOf(atom.id), "review") }.exceptionOrNull() is ReviewRequiresUser)
        assertTrue(runCatching { service.reviewKeep(library, aire, "review") }.exceptionOrNull() is ReviewRequiresUser)
        service.reviewKeep(library, user, "review")
        assertEquals("ACTIVE", row("review").status)
        assertEquals("CONFIRM", row("review").lockLevel)
        assertEquals("review", anchor(atom.id))
        dao.insertGalaxy(
            row("review").copy(id = "review2", name = "Second historical", status = "REVIEW", revision = 0)
        )
        dao.insertGalaxy(
            row("review").copy(id = "review3", name = "Third historical", status = "REVIEW", revision = 0)
        )
        assertTrue(runCatching { service.merge(library, aire, listOf("review2"), "review", "merge") }.exceptionOrNull() is ReviewRequiresUser)
        service.merge(library, user, listOf("review2"), "review")
        service.archive(library, user, "review3")
        assertEquals("MERGED", row("review2").status)
        assertEquals("ARCHIVED", row("review3").status)
    }

    @Test
    fun d12_chainedUndoRunsNewestFirstInOneTransaction() = runBlocking<Unit> {
        create("cascade", "original")
        val first = service.rename(library, user, "cascade", "one")
        val second = service.rename(library, user, "cascade", "two")
        val receipt = service.undo(library, user, first.changeId, cascade = true)
        assertEquals("original", row("cascade").name)
        assertNotNull(universe.change(first.changeId)?.undoneByChangeId)
        assertNotNull(universe.change(second.changeId)?.undoneByChangeId)
        assertEquals("UNDO", universe.change(receipt.changeId)?.kind)
    }

    @Test
    fun d12_cascadeFailureRollsBackEarlierUndoSteps() = runBlocking<Unit> {
        create("cascade-fail", "original")
        val root = service.rename(library, user, "cascade-fail", "one")
        val atom = atoms.create(library, "cascade bridge atom")
        val rowBeforeBridge = row("cascade-fail")
        val member =
            MemoryGalaxyMembershipEntity(
                galaxyId = "cascade-fail",
                atomId = atom.id,
                addedByActorId = aire.id,
                createdAt = now++,
                role = "ANCHOR",
                origin = "AIRE",
                locked = true,
                updatedAt = now++,
            )
        val codec = GalaxyChangeCodec()
        val beforeBridge = codec.snapshot(listOf(rowBeforeBridge), emptyList())
        val afterBridge = codec.snapshot(listOf(rowBeforeBridge), listOf(member))
        dao.insertMembership(member)
        universe.insertChange(
            MemoryGalaxyChangeEntity(
                id = "follow-cascade-fixture",
                memoryId = library,
                kind = "FOLLOW_ATOM_ID",
                actorKind = "AIRE",
                actorId = aire.id,
                basisJson = """{"atom_operation_audit_id":"fixture"}""",
                beforeJson = codec.encode(beforeBridge),
                afterJson = codec.encode(afterBridge),
                galaxyIdsJson = """["cascade-fail"]""",
                affectedAtomCount = 1,
                createdAt = now++,
            )
        )
        val latest = service.rename(
            library = library,
            actor = user,
            galaxyId = "cascade-fail",
            name = "two",
            expectedRevision = rowBeforeBridge.revision,
        )
        val failure = runCatching {
            service.undo(library, user, root.changeId, cascade = true)
        }.exceptionOrNull()
        assertNotNull(failure)
        assertEquals("two", row("cascade-fail").name)
        assertNull(universe.change(latest.changeId)?.undoneByChangeId)
        assertNotNull(dao.getMembershipsForAtom(atom.id).singleOrNull { it.galaxyId == "cascade-fail" })
    }

    @Test
    fun p2_confirmProposalCanBeAcceptedOrRejectedOnlyThroughService() = runBlocking<Unit> {
        create("confirm-source", "Confirm source")
        create("open-target", "Open target", actor = aire)
        val request =
            runCatching {
                service.merge(
                    library = library,
                    actor = aire,
                    sourceIds = listOf("confirm-source"),
                    targetId = "open-target",
                    reason = "same long-running subject",
                )
            }.exceptionOrNull()
        assertTrue(request is NeedsUserConfirmation)
        val proposalId = (request as NeedsUserConfirmation).proposalId
        val accepted = service.acceptProposal(library, user, proposalId)
        assertEquals("MERGED", row("confirm-source").status)
        assertEquals("ACCEPTED", universe.proposal(proposalId)?.status)
        assertEquals(accepted.changeId, universe.proposal(proposalId)?.appliedChangeId)

        create("reject-source", "Reject source")
        create("reject-target", "Reject target", actor = aire)
        val rejectRequest =
            runCatching {
                service.merge(
                    library = library,
                    actor = aire,
                    sourceIds = listOf("reject-source"),
                    targetId = "reject-target",
                    reason = "candidate merge",
                )
            }.exceptionOrNull() as NeedsUserConfirmation
        val rejected = service.rejectProposal(library, user, rejectRequest.proposalId, "keep separate")
        assertEquals("REJECTED", universe.proposal(rejectRequest.proposalId)?.status)
        assertEquals("ACTIVE", row("reject-source").status)
        assertEquals("REJECT_PROPOSAL", universe.change(rejected.changeId)?.kind)
        assertTrue(
            runCatching {
                service.acceptProposal(library, auto, rejectRequest.proposalId)
            }.exceptionOrNull() is ActorNotAllowed
        )
    }

    @Test
    fun p2_bootstrapIsProcessIdempotentAndWritesOneMigrationReceipt() = runBlocking<Unit> {
        service.ensureUniverseBootstrap(library)
        val first = dao.getGalaxies(library)
        service.ensureUniverseBootstrap(library)
        val second = dao.getGalaxies(library)
        assertEquals(first, second)
        assertEquals(6, first.count { it.seedKey != null })
        assertEquals(1, changes().count { it.kind == "MIGRATION" })
        assertEquals(1, db.daddyHomeDao().observeRecentAudit(UniverseActor.Migration.id).first().size)
    }


    @Test
    fun t1_uiAndAireToolMutateTheSameGalaxy() = runBlocking<Unit> {
        val assistant = Assistant(enableMemory = true)
        val toolLibrary = assistant.memoryId
        val toolService = MemoryGalaxyService(db, clock = { now++ })
        val toolRepository = MemoryGalaxyRepository(dao, db.memoryAtomDao(), toolService) { now++ }
        toolService.create(toolLibrary, user, "Shared", id = "t1-g")
        toolService.rename(toolLibrary, user, "t1-g", "UI renamed", expectedRevision = 1)

        val tools =
            buildMemoryGalaxyTools(
                assistant = assistant,
                repository = toolRepository,
                service = toolService,
            )
        val manage = tools.single { it.name == MemoryGalaxyToolNames.MANAGE }
        val assign = tools.single { it.name == MemoryGalaxyToolNames.ASSIGN }
        val listed =
            Json.parseToJsonElement(
                (manage.execute(buildJsonObject { put("action", "list") }).single() as UIMessagePart.Text).text
            ).jsonObject
        val rowJson =
            listed.getValue("galaxies").jsonArray
                .map { it.jsonObject }
                .single { it.getValue("id").jsonPrimitive.content == "t1-g" }
        assertEquals("UI renamed", rowJson.getValue("name").jsonPrimitive.content)
        assertEquals(2, rowJson.getValue("revision").jsonPrimitive.int)

        val atom = atoms.create(toolLibrary, "tool parity atom")
        val assigned =
            Json.parseToJsonElement(
                (
                    assign.execute(
                        buildJsonObject {
                            put("atom_id", atom.id)
                            put("galaxy_ids", buildJsonArray { add("t1-g") })
                        }
                    ).single() as UIMessagePart.Text
                ).text
            ).jsonObject
        assertEquals("assigned", assigned.getValue("status").jsonPrimitive.content)
        assertTrue(
            toolRepository.observe(toolLibrary).first()
                .single { it.id == "t1-g" }.atomIds.contains(atom.id)
        )
        val provenance = universe.changes(toolLibrary, 20, 0)
        assertTrue(provenance.any { it.actorKind == "USER" && "t1-g" in it.galaxyIdsJson })
        assertTrue(provenance.any { it.actorKind == "AIRE" && "t1-g" in it.galaxyIdsJson })
    }

    @Test
    fun t2_toolWithStaleRevisionDoesNotOverwriteUiWrite() = runBlocking<Unit> {
        val assistant = Assistant(enableMemory = true)
        val toolLibrary = assistant.memoryId
        val toolService = MemoryGalaxyService(db, clock = { now++ })
        val toolRepository = MemoryGalaxyRepository(dao, db.memoryAtomDao(), toolService) { now++ }
        toolService.create(toolLibrary, user, "Original", id = "t2-g")
        toolService.rename(toolLibrary, user, "t2-g", "UI wins", expectedRevision = 1)

        val manage =
            buildMemoryGalaxyTools(assistant, toolRepository, toolService)
                .single { it.name == MemoryGalaxyToolNames.MANAGE }
        val stale =
            Json.parseToJsonElement(
                (
                    manage.execute(
                        buildJsonObject {
                            put("action", "update")
                            put("galaxy_id", "t2-g")
                            put("name", "late tool write")
                            put("expected_revision", 1)
                        }
                    ).single() as UIMessagePart.Text
                ).text
            ).jsonObject
        assertEquals("stale", stale.getValue("status").jsonPrimitive.content)
        assertEquals(2, stale.getValue("current_revision").jsonPrimitive.int)
        assertEquals("UI wins", requireNotNull(dao.getGalaxy("t2-g")).name)
    }

    @Test
    fun t3_t4_t5_legacyToolContractArchivesRetiresRedirectsAndHonorsUserLock() = runBlocking<Unit> {
        val assistant = Assistant(enableMemory = true)
        val toolLibrary = assistant.memoryId
        val toolService = MemoryGalaxyService(db, clock = { now++ })
        val toolRepository = MemoryGalaxyRepository(dao, db.memoryAtomDao(), toolService) { now++ }
        val manageTools = buildMemoryGalaxyTools(assistant, toolRepository, toolService)
        val manage = manageTools.single { it.name == MemoryGalaxyToolNames.MANAGE }
        val assign = manageTools.single { it.name == MemoryGalaxyToolNames.ASSIGN }

        toolService.create(
            toolLibrary,
            aire,
            "Delete me",
            reason = "tool fixture create",
            id = "delete-me",
        )
        val archived =
            Json.parseToJsonElement(
                (
                    manage.execute(
                        buildJsonObject {
                            put("action", "delete")
                            put("galaxy_id", "delete-me")
                            put("reason", "legacy delete compatibility")
                        }
                    ).single() as UIMessagePart.Text
                ).text
            ).jsonObject
        assertEquals("archived", archived.getValue("status").jsonPrimitive.content)
        assertEquals("ARCHIVED", requireNotNull(dao.getGalaxy("delete-me")).status)
        assertTrue(archived.getValue("message").jsonPrimitive.content.contains("不会被物理删除"))

        val directory =
            File(
                InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir,
                "p2-transfer-" + java.util.UUID.randomUUID(),
            )
        try {
            val legacy = GalaxyTransferService(db, toolService, directory)
            val home = DaddyHomeRepository(db.daddyHomeDao())
            home.grant(DaddyCapability.TOOL_EXECUTE)
            home.grant(DaddyCapability.MEMORY_READ)
            home.grant(DaddyCapability.MEMORY_WRITE)
            val transfer = galaxyTransferTool(assistant, toolService, legacy, home)
            for (action in listOf("plan", "recluster")) {
                val retired =
                    Json.parseToJsonElement(
                        (
                            transfer.execute(
                                buildJsonObject {
                                    put("action", action)
                                    put("source", "delete-me")
                                }
                            ).single() as UIMessagePart.Text
                        ).text
                    ).jsonObject
                assertEquals("retired", retired.getValue("status").jsonPrimitive.content)
            }

            toolService.create(toolLibrary, user, "Legacy source", id = "legacy-source")
            toolService.create(toolLibrary, user, "Legacy target", id = "legacy-target")
            val legacyAtom = atoms.create(toolLibrary, "legacy receipt atom")
            toolService.assign(toolLibrary, user, listOf(legacyAtom.id), "legacy-source")
            val beforeSource = requireNotNull(dao.getGalaxy("legacy-source"))
            val beforeTarget = requireNotNull(dao.getGalaxy("legacy-target"))
            val beforeSourceMembers = dao.getMembershipsForGalaxy("legacy-source")
            val beforeTargetMembers = dao.getMembershipsForGalaxy("legacy-target")
            val oldReceipt = java.util.UUID.randomUUID()
            val actorId = assistant.id.toString()
            val moved = beforeSourceMembers.single().copy(
                galaxyId = "legacy-target",
                addedByActorId = actorId,
                createdAt = now++,
                updatedAt = now++,
            )
            dao.insertMembership(moved)
            dao.deleteMembership("legacy-source", legacyAtom.id)
            dao.deleteGalaxy("legacy-source")
            val afterTarget = requireNotNull(dao.getGalaxy("legacy-target"))
            val afterTargetMembers = dao.getMembershipsForGalaxy("legacy-target")
            EncryptedSnapshotStore(
                directory,
                LegacyGalaxyTransferChange.serializer(),
            ).write(
                oldReceipt,
                LegacyGalaxyTransferChange(
                    library = toolLibrary,
                    actor = actorId,
                    source = "legacy-source",
                    target = "legacy-target",
                    before =
                        listOf(
                            LegacyGalaxyTransferState(beforeSource, beforeSourceMembers),
                            LegacyGalaxyTransferState(beforeTarget, beforeTargetMembers),
                        ),
                    after =
                        listOf(
                            LegacyGalaxyTransferState(afterTarget, afterTargetMembers),
                        ),
                ),
            )
            db.daddyHomeDao().upsertAuditEvent(
                ActorAuditEventEntity(
                    id = oldReceipt.toString(),
                    actorId = actorId,
                    action = "galaxy_transfer",
                    executionSource = "CHAT_TOOL",
                    sourceRef = toolLibrary,
                    targetRef = "legacy-target",
                    result = "SUCCEEDED",
                    occurredAt = now++,
                )
            )
            val rolledBack =
                Json.parseToJsonElement(
                    (
                        transfer.execute(
                            buildJsonObject {
                                put("action", "rollback")
                                put("receipt", oldReceipt.toString())
                            }
                        ).single() as UIMessagePart.Text
                    ).text
                ).jsonObject
            assertEquals("rolled_back", rolledBack.getValue("status").jsonPrimitive.content)
            assertEquals("ACTIVE", requireNotNull(dao.getGalaxy("legacy-source")).status)
            assertEquals(
                setOf(legacyAtom.id),
                dao.getMembershipsForGalaxy("legacy-source").map { it.atomId }.toSet(),
            )
            assertTrue(dao.getMembershipsForGalaxy("legacy-target").none { it.atomId == legacyAtom.id })

            toolService.create(toolLibrary, user, "Old id", id = "old-id")
            toolService.create(toolLibrary, user, "Resolved target", id = "resolved-target")
            toolService.merge(toolLibrary, user, listOf("old-id"), "resolved-target")
            val atom = atoms.create(toolLibrary, "redirected assignment")
            val redirected =
                Json.parseToJsonElement(
                    (
                        assign.execute(
                            buildJsonObject {
                                put("atom_id", atom.id)
                                put("galaxy_ids", buildJsonArray { add("old-id") })
                            }
                        ).single() as UIMessagePart.Text
                    ).text
                ).jsonObject
            assertEquals("old-id", redirected.getValue("resolved_from").jsonPrimitive.content)
            assertEquals(
                setOf("resolved-target"),
                dao.getMembershipsForAtom(atom.id).map { it.galaxyId }.toSet(),
            )

            toolService.create(toolLibrary, user, "Locked source", id = "locked-source")
            toolService.create(
                toolLibrary,
                aire,
                "Open target",
                reason = "tool fixture create",
                id = "open-target",
            )
            toolService.lock(toolLibrary, user, "locked-source", "FIXED")
            val locked =
                Json.parseToJsonElement(
                    (
                        transfer.execute(
                            buildJsonObject {
                                put("action", "merge")
                                put("source", "locked-source")
                                put("target", "open-target")
                                put("reason", "try locked merge")
                            }
                        ).single() as UIMessagePart.Text
                    ).text
                ).jsonObject
            assertEquals("locked_by_user", locked.getValue("status").jsonPrimitive.content)
            assertEquals("ACTIVE", requireNotNull(dao.getGalaxy("locked-source")).status)
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test
    fun d20_syncV1CreatesReviewAndNeverPromotesItToActive() = runBlocking<Unit> {
        val atom = atoms.create(library, "sync review atom")
        val first =
            service.applySyncedGalaxyV1(
                library = library,
                id = "sync-review",
                name = "Remote historical",
                description = "first",
                colorKey = "blue",
                createdByActorId = "remote:aire",
                createdAt = 10,
                updatedAt = 20,
                atomIds = setOf(atom.id),
                expectedRevision = null,
                expectAbsent = true,
            )
        val created = row("sync-review")
        assertEquals("REVIEW", created.status)
        assertEquals(1, created.revision)
        assertEquals("MEMBER", dao.getMembershipsForGalaxy("sync-review").single().role)
        assertNull(anchor(atom.id))
        assertEquals("SYNC", universe.change(first.changeId)?.actorKind)

        val second =
            service.applySyncedGalaxyV1(
                library = library,
                id = "sync-review",
                name = "Remote historical renamed",
                description = "second",
                colorKey = "violet",
                createdByActorId = "remote:aire",
                createdAt = 10,
                updatedAt = 30,
                atomIds = setOf(atom.id),
                expectedRevision = created.revision,
                expectAbsent = false,
            )
        val updated = row("sync-review")
        assertEquals("REVIEW", updated.status)
        assertEquals("Remote historical renamed", updated.name)
        assertEquals("second", updated.description)
        assertEquals(2, updated.revision)
        assertNull(anchor(atom.id))
        assertTrue(universe.change(second.changeId)?.basisJson.orEmpty().contains("\"sync_version\":1"))
    }

    @Test
    fun p11_undoPreviewCoversDirectCascadeAndUnavailable() = runBlocking<Unit> {
        create("p11-direct", "Original")
        val directChange = service.rename(library, user, "p11-direct", "Renamed")
        val direct = service.previewUndo(library, user, directChange.changeId)
        assertTrue(direct is UndoPreviewResult.Direct)
        assertEquals(listOf("Original", "Renamed").toSet(), direct.impact.galaxyNames.toSet())
        service.undo(library, user, directChange.changeId)
        assertEquals("Original", row("p11-direct").name)

        create("p11-cascade", "Cascade original")
        val first = service.rename(library, user, "p11-cascade", "Cascade one")
        val second = service.rename(library, user, "p11-cascade", "Cascade two")
        val cascade = service.previewUndo(library, user, first.changeId)
        assertTrue(cascade is UndoPreviewResult.CascadeRequired)
        assertTrue((cascade as UndoPreviewResult.CascadeRequired).laterChangeIds.contains(second.changeId))

        service.ensureUniverseBootstrap(library)
        val migration = requireNotNull(universe.firstChangeOfKind(library, "MIGRATION"))
        val unavailable = service.previewUndo(library, user, migration.id)
        assertTrue(unavailable is UndoPreviewResult.Unavailable)
        assertTrue((unavailable as UndoPreviewResult.Unavailable).reason.contains("不能单独撤销"))
    }

    @Test
    fun p11_aireUndoUserChangeCreatesNeedsUserProposalWithoutMutation() = runBlocking<Unit> {
        create("p11-user-undo", "Before")
        val userChange = service.rename(library, user, "p11-user-undo", "User value")
        val failure =
            runCatching { service.undo(library, aire, userChange.changeId) }
                .exceptionOrNull()
        assertTrue(failure is NeedsUserConfirmation)
        assertEquals("User value", row("p11-user-undo").name)
        val proposal = universe.proposal((failure as NeedsUserConfirmation).proposalId)
        assertNotNull(proposal)
        assertEquals("UNDO", proposal?.kind)
        assertEquals("PENDING", proposal?.status)
        assertNull(universe.change(userChange.changeId)?.undoneByChangeId)
    }

    @Test
    fun p11_governanceReadModelSeparatesSyncConflictsFromProposalInbox() = runBlocking<Unit> {
        create("p11-sync", "Local")
        val local = row("p11-sync")
        val codec = GalaxySyncV2Codec()
        val localFile = codec.galaxyFile(local, emptyList(), emptyList())
        val remoteFile = codec.galaxyFile(local.copy(name = "Remote"), emptyList(), emptyList())
        val conflictId =
            service.recordSyncConflict(
                library,
                localFile,
                remoteFile,
                GalaxySyncSource("binding-p11", "branch-p11", "galaxies/p11-sync.json"),
                "local-p11",
                "remote-p11",
            )
        val readModel = GovernanceReadModel(service)
        assertTrue(readModel.proposals(library).none { it.id == conflictId })
        val conflicts = readModel.syncConflicts(library)
        assertEquals(listOf(conflictId), conflicts.map { it.proposalId })
        assertTrue(conflicts.single().diffLines.any { it.contains("名称") })
        assertFalse(conflicts.single().technicalInfo.isEmpty())
        service.resolveSyncConflict(conflictId, GalaxySyncConflictChoice.KEEP_LOCAL)
        assertTrue(readModel.syncConflicts(library).isEmpty())
    }

    @Test
    fun t6_uiUserAcceptAndAireToolAcceptCompeteForOneProposal() = runBlocking<Unit> {
        val assistant = Assistant(enableMemory = true)
        val toolLibrary = assistant.memoryId
        val toolActor = UniverseActor.Aire(assistant.id.toString())
        service.create(toolLibrary, toolActor, "T6 source", reason = "fixture", id = "t6-source")
        service.create(toolLibrary, toolActor, "T6 target", reason = "fixture", id = "t6-target")
        val source = requireNotNull(dao.getGalaxy("t6-source"))
        val target = requireNotNull(dao.getGalaxy("t6-target"))
        assertEquals("OPEN", source.lockLevel)
        assertEquals("OPEN", target.lockLevel)
        val proposalId = "p11-t6-proposal"
        universe.upsertProposal(
            MemoryGalaxyProposalEntity(
                id = proposalId,
                memoryId = toolLibrary,
                kind = "MERGE",
                status = "PENDING",
                fingerprint = "p11-t6-fingerprint",
                payloadJson =
                    JsonInstant.encodeToString(
                        PendingGalaxyOperation(
                            kind = "MERGE",
                            sourceIds = listOf(source.id),
                            targetId = target.id,
                            reason = "P11 T6 concurrent accept",
                            expectedRevisions = mapOf(source.id to source.revision, target.id to target.revision),
                        )
                    ),
                basisJson = """{"score":0.9,"runsObserved":3}""",
                score = 0.9,
                runsObserved = 3,
                firstSeenAt = now,
                lastSeenAt = now,
                createdAt = now++,
                updatedAt = now++,
            )
        )
        val runner = GlobalContext.get().get<UniverseAnalysisRunner>()
        val proposalTool = memoryUniverseProposalsTool(assistant, db, service, runner)

        val results =
            coroutineScope {
                listOf(
                    async {
                        runCatching {
                            service.acceptProposal(toolLibrary, UniverseActor.User, proposalId)
                        }.fold(
                            onSuccess = { "ui_accepted" },
                            onFailure = { "ui_failed" },
                        )
                    },
                    async {
                        val output =
                            (proposalTool.execute(
                                buildJsonObject {
                                    put("action", "accept")
                                    put("proposal_id", proposalId)
                                }
                            ).single() as UIMessagePart.Text).text
                        Json.parseToJsonElement(output).jsonObject
                            .getValue("status").jsonPrimitive.content
                    },
                ).awaitAll()
            }
        assertEquals(1, results.count { it == "ui_accepted" || it == "accepted" })
        assertEquals("ACCEPTED", universe.proposal(proposalId)?.status)
        assertEquals("MERGED", requireNotNull(dao.getGalaxy(source.id)).status)
        assertEquals(target.id, requireNotNull(dao.getGalaxy(source.id)).redirectToId)
        val mergeChanges =
            universe.changes(toolLibrary, 100, 0).filter {
                it.kind == "MERGE" &&
                    it.galaxyIdsJson.contains(source.id) &&
                    it.galaxyIdsJson.contains(target.id)
            }
        assertEquals(1, mergeChanges.size)
    }
    @Test
    fun p11_seedRenameKeepsIdentityAliasSearchAndToolResolution() = runBlocking<Unit> {
        val assistant = Assistant(enableMemory = true)
        val toolLibrary = assistant.memoryId
        val toolService = MemoryGalaxyService(db, clock = { now++ })
        val toolRepository = MemoryGalaxyRepository(dao, db.memoryAtomDao(), toolService) { now++ }
        toolService.ensureUniverseBootstrap(toolLibrary)
        val seed = requireNotNull(dao.findBySeedKey(toolLibrary, "current_focus"))
        val oldName = seed.name
        val renamed =
            toolService.rename(
                library = toolLibrary,
                actor = UniverseActor.User,
                galaxyId = seed.id,
                name = "现在最关心",
                expectedRevision = seed.revision,
                reason = "p11 seed alias",
            )
        val after = requireNotNull(dao.getGalaxy(seed.id))
        assertEquals(seed.id, after.id)
        assertEquals(seed.seedKey, after.seedKey)
        assertTrue(universe.aliasesForGalaxy(seed.id).any { it.alias == oldName })

        val galaxies = dao.getGalaxies(toolLibrary)
        val snapshot =
            buildUniverseSnapshot(
                memoryId = toolLibrary,
                atoms = emptyList(),
                galaxies = galaxies,
                memberships = galaxies.flatMap { dao.getMembershipsForGalaxy(it.id) },
                events = emptyList(),
                proposals = universe.proposalsForAnalysis(toolLibrary),
                aliases = universe.aliases(toolLibrary),
                lineage = universe.lineage(toolLibrary),
                changes = universe.changes(toolLibrary, 100, 0),
            )
        assertEquals(seed.id, UniverseSearch.search(snapshot, oldName).single().id)

        val aliasAtom = atoms.create(toolLibrary, "alias search atom")
        toolService.assign(
            library = toolLibrary,
            actor = UniverseActor.User,
            atomIds = listOf(aliasAtom.id),
            galaxyId = seed.id,
            expectedRevision = after.revision,
            reason = "p11 archive alias search",
        )
        val archiveGalaxies = dao.getGalaxies(toolLibrary)
        val archiveSnapshot =
            buildUniverseSnapshot(
                memoryId = toolLibrary,
                atoms = atoms.getAtoms(toolLibrary),
                galaxies = archiveGalaxies,
                memberships = archiveGalaxies.flatMap { dao.getMembershipsForGalaxy(it.id) },
                events = emptyList(),
                proposals = universe.proposalsForAnalysis(toolLibrary),
                aliases = universe.aliases(toolLibrary),
                lineage = universe.lineage(toolLibrary),
                changes = universe.changes(toolLibrary, 100, 0),
            )
        val archiveSearch =
            buildArchiveUiState(
                snapshot = archiveSnapshot,
                controls = ArchiveControls(searchQuery = oldName),
            )
        assertTrue(archiveSearch.searchRows.any { it.atom.id == aliasAtom.id && it.groupGalaxyId == seed.id })

        val manage =
            buildMemoryGalaxyTools(assistant, toolRepository, toolService)
                .single { it.name == MemoryGalaxyToolNames.MANAGE }
        val resolved =
            Json.parseToJsonElement(
                (manage.execute(
                    buildJsonObject {
                        put("action", "resolve")
                        put("galaxy_id", oldName)
                    }
                ).single() as UIMessagePart.Text).text
            ).jsonObject
        assertEquals("resolved", resolved.getValue("status").jsonPrimitive.content)
        assertEquals(seed.id, resolved.getValue("galaxy_id").jsonPrimitive.content)
        assertEquals(
            requireNotNull(dao.getGalaxy(seed.id)).revision,
            resolved.getValue("revision").jsonPrimitive.int,
        )
        assertNotNull(universe.change(renamed.changeId))
    }

    @Test
    fun p11_restoreDefaultSeedsRestoresOnlyArchivedSeed() = runBlocking<Unit> {
        service.ensureUniverseBootstrap(library)
        val archived = requireNotNull(dao.findBySeedKey(library, "about_yin"))
        val merged = requireNotNull(dao.findBySeedKey(library, "about_aire"))
        val split = requireNotNull(dao.findBySeedKey(library, "long_arcs"))
        service.archive(library, user, archived.id, archived.revision, "fixture archive")
        create("restore-target", "Restore target")
        service.merge(
            library, user, listOf(merged.id), "restore-target", "fixture merge",
            mapOf(merged.id to row(merged.id).revision, "restore-target" to row("restore-target").revision),
        )
        val a = atoms.create(library, "split seed a")
        val b = atoms.create(library, "split seed b")
        service.assign(library, user, listOf(a.id, b.id), split.id)
        val splitRevision = row(split.id).revision
        service.split(
            library = library,
            actor = user,
            galaxyId = split.id,
            groups =
                listOf(
                    GalaxySplitGroup("Seed child A", setOf(a.id), id = "seed-child-a"),
                    GalaxySplitGroup("Seed child B", setOf(b.id), id = "seed-child-b"),
                ),
            retireSource = true,
            reason = "fixture split",
            expectedRevision = splitRevision,
        )
        val seedIdsBefore = dao.getGalaxies(library).filter { it.seedKey != null }.associate { it.seedKey to it.id }

        service.restoreDefaultSeeds(library, user)

        assertEquals("ACTIVE", row(archived.id).status)
        assertEquals("MERGED", row(merged.id).status)
        assertEquals("SPLIT", row(split.id).status)
        assertEquals(seedIdsBefore, dao.getGalaxies(library).filter { it.seedKey != null }.associate { it.seedKey to it.id })
        val statuses = service.defaultSeedStatuses(library).associateBy { it.seedKey }
        assertEquals("ACTIVE", statuses.getValue("about_yin").status)
        assertTrue(statuses.getValue("about_aire").targetNames.contains("Restore target"))
        assertEquals(setOf("Seed child A", "Seed child B"), statuses.getValue("long_arcs").targetNames.toSet())
    }

    @Test
    fun p11_historyToolReadsFactsAndAireUndoUserChangeNeedsUser() = runBlocking<Unit> {
        val assistant = Assistant(enableMemory = true)
        val toolLibrary = assistant.memoryId
        val toolService = MemoryGalaxyService(db, clock = { now++ })
        toolService.create(toolLibrary, UniverseActor.User, "History galaxy", id = "history-g")
        val change =
            toolService.rename(
                library = toolLibrary,
                actor = UniverseActor.User,
                galaxyId = "history-g",
                name = "History renamed",
                expectedRevision = 1,
                reason = "user renamed it",
            )
        val tool = memoryUniverseHistoryTool(assistant, db, toolService)
        val history =
            Json.parseToJsonElement(
                (tool.execute(
                    buildJsonObject {
                        put("action", "history")
                        put("galaxy_id", "history-g")
                        put("limit", 20)
                    }
                ).single() as UIMessagePart.Text).text
            ).jsonObject
        assertEquals("ok", history.getValue("status").jsonPrimitive.content)
        val entries = history.getValue("changes").jsonArray.map { it.jsonObject }
        assertTrue(entries.any { it["summary"]?.jsonPrimitive?.content?.contains("History renamed") == true })
        assertTrue(entries.any { it["change_id"]?.jsonPrimitive?.content == change.changeId })

        val undo =
            Json.parseToJsonElement(
                (tool.execute(
                    buildJsonObject {
                        put("action", "undo")
                        put("change_id", change.changeId)
                    }
                ).single() as UIMessagePart.Text).text
            ).jsonObject
        assertEquals("needs_user", undo.getValue("status").jsonPrimitive.content)
        val proposalId = undo.getValue("proposal_id").jsonPrimitive.content
        assertEquals("UNDO", universe.proposal(proposalId)?.kind)
        assertEquals("History renamed", requireNotNull(dao.getGalaxy("history-g")).name)
    }

}
