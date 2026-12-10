package me.rerere.rikkahub.ui.pages.memory.universe

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class ArchiveActionsTest {
    private lateinit var memoryId: String
    private lateinit var actions: ArchiveActions
    private lateinit var atoms: AtomicMemoryRepository
    private lateinit var galaxies: MemoryGalaxyService
    private lateinit var galaxyRepository: MemoryGalaxyRepository
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        memoryId = "test:p10-actions:" + UUID.randomUUID()
        val koin = GlobalContext.get()
        actions = koin.get()
        atoms = koin.get()
        galaxies = koin.get()
        galaxyRepository = koin.get()
        database = koin.get()
    }

    @After
    fun tearDown() {
        runBlocking {
            atoms.deleteAll(memoryId)
            galaxyRepository.deleteAll(memoryId)
        }
    }

    @Test
    fun assign200CreatesOneGalaxyChangeAndOneUndoRestoresMemberships() =
        runBlocking {
            val selected = createAtoms(200, "assign")
            val target =
                galaxies.create(
                    library = memoryId,
                    actor = UniverseActor.User,
                    name = "P10 target",
                    reason = "test",
                ).galaxyId!!
            val before = changes().map { it.id }.toSet()

            val receipt =
                actions.assign(
                    memoryId = memoryId,
                    atomIds = selected,
                    galaxyId = target,
                )

            val created = changes().filter { it.id !in before }
            assertEquals(1, created.size)
            assertEquals(receipt.changeId, created.single().id)
            assertEquals("ASSIGN", created.single().kind)
            assertEquals(200, created.single().affectedAtomCount)
            assertEquals(
                200,
                database
                    .memoryGalaxyDao()
                    .getMembershipsForGalaxy(target)
                    .map { it.atomId }
                    .distinct()
                    .size,
            )

            actions.undoGalaxyChange(memoryId, receipt.changeId)

            assertTrue(
                database
                    .memoryGalaxyDao()
                    .getMembershipsForGalaxy(target)
                    .isEmpty()
            )
        }

    @Test
    fun pin200AndDeleteBatchEachRestoreWithOneUndo() =
        runBlocking {
            val selected = createAtoms(200, "atom-batch")

            val pinReceipt = actions.pin(memoryId, selected)
            assertEquals(200, pinReceipt.affectedAtomCount)
            assertTrue(selected.all { atoms.getAtom(memoryId, it)?.pinned == true })

            actions.undoAtomBatch(memoryId, pinReceipt.operationId)
            assertTrue(selected.all { atoms.getAtom(memoryId, it)?.pinned == false })

            val deleted = selected.take(40)
            val deleteReceipt = actions.delete(memoryId, deleted)
            assertEquals(40, deleteReceipt.affectedAtomCount)
            assertTrue(
                deleted.all {
                    atoms.getAtom(memoryId, it)?.state == MemoryAtomState.TOMBSTONED
                }
            )

            actions.undoAtomBatch(memoryId, deleteReceipt.operationId)
            assertTrue(
                deleted.all {
                    atoms.getAtom(memoryId, it)?.state == MemoryAtomState.ACTIVE
                }
            )
        }

    @Test
    fun primaryUnassignAndCreateFromSelectionUseBatchGalaxyServices() =
        runBlocking {
            val selected = createAtoms(6, "membership")
            val first =
                galaxies.create(
                    library = memoryId,
                    actor = UniverseActor.User,
                    name = "P10 first",
                    reason = "test",
                ).galaxyId!!
            val second =
                galaxies.create(
                    library = memoryId,
                    actor = UniverseActor.User,
                    name = "P10 second",
                    reason = "test",
                ).galaxyId!!

            actions.assign(memoryId, selected, first)
            actions.assign(memoryId, selected, second)

            val beforePrimary = changes().map { it.id }.toSet()
            actions.setPrimary(memoryId, selected, second)
            val primaryChanges = changes().filter { it.id !in beforePrimary }
            assertEquals(1, primaryChanges.size)
            assertEquals("ASSIGN", primaryChanges.single().kind)
            selected.forEach { atomId ->
                val memberships =
                    database
                        .memoryGalaxyDao()
                        .getMembershipsForAtom(atomId)
                assertEquals(
                    second,
                    memberships.single { it.role == "ANCHOR" }.galaxyId,
                )
            }

            val beforeUnassign = changes().map { it.id }.toSet()
            actions.unassign(memoryId, selected, second)
            val unassignChanges = changes().filter { it.id !in beforeUnassign }
            assertEquals(1, unassignChanges.size)
            assertEquals("UNASSIGN", unassignChanges.single().kind)
            selected.forEach { atomId ->
                val memberships =
                    database
                        .memoryGalaxyDao()
                        .getMembershipsForAtom(atomId)
                assertFalse(memberships.any { it.galaxyId == second })
                assertEquals(
                    first,
                    memberships.single { it.role == "ANCHOR" }.galaxyId,
                )
            }

            val beforeCreate = changes().map { it.id }.toSet()
            val created =
                actions.createGalaxy(
                    memoryId = memoryId,
                    atomIds = selected,
                    name = "P10 from selection",
                    description = "created from current selection",
                    reason = "test create selection",
                )
            val createChanges = changes().filter { it.id !in beforeCreate }
            assertEquals(1, createChanges.size)
            assertEquals("CREATE", createChanges.single().kind)
            assertEquals(created.changeId, createChanges.single().id)
            assertEquals(
                selected.toSet(),
                database
                    .memoryGalaxyDao()
                    .getMembershipsForGalaxy(created.galaxyId!!)
                    .map { it.atomId }
                    .toSet(),
            )
        }

    @Test
    fun u3_reviewGroupDisappearsWhenServiceChangesReviewStatus() =
        runBlocking {
            val atom =
                atoms.create(
                    memoryId = memoryId,
                    statement = "review flow atom",
                )
            val reviewId = "review:" + UUID.randomUUID()
            val now = System.currentTimeMillis()
            database
                .memoryGalaxyDao()
                .upsertGalaxy(
                    MemoryGalaxyEntity(
                        id = reviewId,
                        memoryId = memoryId,
                        name = "Imported review",
                        createdByActorId = "migration:test",
                        createdAt = now,
                        updatedAt = now,
                        origin = "MIGRATION",
                        status = "REVIEW",
                        revision = 1,
                    )
                )
            database
                .memoryGalaxyDao()
                .upsertMembership(
                    MemoryGalaxyMembershipEntity(
                        galaxyId = reviewId,
                        atomId = atom.id,
                        addedByActorId = "migration:test",
                        createdAt = now,
                        origin = "MIGRATION",
                    )
                )

            val vm =
                MemoryUniverseViewModel(
                    memoryId = memoryId,
                    atoms = atoms,
                    database = database,
                )
            val before =
                withTimeout(5_000L) {
                    vm.archiveState.first {
                        it.preparedGroups.review.any { group ->
                            group.galaxy.id == reviewId
                        }
                    }
                }
            assertTrue(before.preparedGroups.review.any { it.galaxy.id == reviewId })

            galaxies.reviewKeep(
                library = memoryId,
                actor = UniverseActor.User,
                galaxyId = reviewId,
                expectedRevision = 1,
                reason = "external P10 fixture resolution",
            )

            val after =
                withTimeout(5_000L) {
                    vm.archiveState.first {
                        it.preparedGroups.review.none { group ->
                            group.galaxy.id == reviewId
                        } &&
                            it.preparedGroups.active.any { group ->
                                group.galaxy.id == reviewId
                            }
                    }
                }
            assertTrue(after.preparedGroups.review.none { it.galaxy.id == reviewId })
            assertTrue(after.preparedGroups.active.any { it.galaxy.id == reviewId })
        }

    @Test
    fun markdownSelectionIsRejectedBeforeAtomBatchMutation() =
        runBlocking {
            val markdown =
                atoms.create(
                    memoryId = memoryId,
                    statement = "markdown projected fact",
                    sourceKind = AtomicMemoryRepository.MARKDOWN_SOURCE,
                    sourceRef = "docs/p10.md",
                )
            val before = atoms.getAtom(memoryId, markdown.id)

            val failure =
                runCatching {
                    actions.delete(memoryId, listOf(markdown.id))
                }.exceptionOrNull()

            assertTrue(failure is IllegalArgumentException)
            assertTrue(failure?.message.orEmpty().contains("Markdown"))
            assertEquals(before, atoms.getAtom(memoryId, markdown.id))
        }

    private suspend fun createAtoms(
        count: Int,
        prefix: String,
    ): List<String> =
        (0 until count).map { index ->
            atoms.create(
                memoryId = memoryId,
                statement = "$prefix atom $index",
            ).id
        }

    private suspend fun changes() =
        database
            .memoryUniverseDao()
            .changes(
                memoryId = memoryId,
                limit = 2_000,
                offset = 0,
            )
}
