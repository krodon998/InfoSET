package me.rerere.rikkahub.ui.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveControls
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveUiState
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.memory.universe.buildArchiveUiState
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.ArchiveScreen
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP11ReviewComposeTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var atoms: AtomicMemoryRepository
    private lateinit var service: MemoryGalaxyService
    private var now = 20_000L
    private val library = "test:p11-u15"

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        atoms = AtomicMemoryRepository(db.memoryAtomDao(), db.objectReferenceDao()) { now++ }
        service = MemoryGalaxyService(db, clock = { now++ })
        runBlocking { service.create(library, UniverseActor.User, "Active target", id = "active-target") }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun u15_reviewKeepPromotesToActiveAndRecordsChange() {
        runBlocking { insertReview("review-keep", "Keep review", "keep atom") }
        renderArchive(
            onKeep = { galaxy ->
                runBlocking {
                    service.reviewKeep(library, UniverseActor.User, galaxy.id, galaxy.revision, "u15_keep")
                }
            },
        )
        compose.onNodeWithTag("memory.archive.review/review-keep").performClick()
        compose.onNodeWithTag("memory.review.keep").performClick()
        compose.waitUntil(5_000) { runBlocking { db.memoryGalaxyDao().getGalaxy("review-keep")?.status == "ACTIVE" } }
        val current = runBlocking { snapshot() }
        assertTrue(current.activeGalaxies.any { it.id == "review-keep" })
        assertTrue(runBlocking { db.memoryUniverseDao().changes(library, 50, 0).any { it.kind == "REVIEW_KEEP" } })
    }

    @Test
    fun u15_reviewMergeRetiresSourceMovesMembersAndRecordsChange() {
        val atomId = runBlocking { insertReview("review-merge", "Merge review", "merge atom") }
        renderArchive(
            onMerge = { source, target ->
                runBlocking {
                    service.merge(
                        library = library,
                        actor = UniverseActor.User,
                        sourceIds = listOf(source.id),
                        targetId = target.id,
                        reason = "u15_merge",
                        expectedRevisions = mapOf(source.id to source.revision, target.id to target.revision),
                    )
                }
            },
        )
        compose.onNodeWithTag("memory.archive.review/review-merge").performClick()
        compose.onNodeWithTag("memory.review.merge").performClick()
        compose.onNodeWithTag("memory.review.merge.target/active-target").performClick()
        compose.onNodeWithTag("memory.review.merge.confirm").performClick()
        compose.waitUntil(5_000) { runBlocking { db.memoryGalaxyDao().getGalaxy("review-merge")?.status == "MERGED" } }
        val current = runBlocking { snapshot() }
        assertFalse(current.activeGalaxies.any { it.id == "review-merge" })
        assertTrue(
            runBlocking { db.memoryGalaxyDao().getMembershipsForGalaxy("active-target").any { it.atomId == atomId } }
        )
        assertTrue(runBlocking { db.memoryUniverseDao().changes(library, 50, 0).any { it.kind == "MERGE" } })
    }

    @Test
    fun u15_reviewArchiveMovesToArchiveAndRecordsChange() {
        runBlocking { insertReview("review-archive", "Archive review", "archive atom") }
        renderArchive(
            onArchive = { galaxy ->
                runBlocking {
                    service.archive(library, UniverseActor.User, galaxy.id, galaxy.revision, "u15_archive")
                }
            },
        )
        compose.onNodeWithTag("memory.archive.review/review-archive").performClick()
        compose.onNodeWithTag("memory.review.archive").performClick()
        compose.waitUntil(
            5_000
        ) { runBlocking { db.memoryGalaxyDao().getGalaxy("review-archive")?.status == "ARCHIVED" } }
        val current = runBlocking { snapshot() }
        assertFalse(current.activeGalaxies.any { it.id == "review-archive" })
        assertTrue(current.archivedGalaxies.any { it.id == "review-archive" })
        assertTrue(runBlocking { db.memoryUniverseDao().changes(library, 50, 0).any { it.kind == "ARCHIVE" } })
    }

    private fun renderArchive(
        onKeep: (me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy) -> Unit = {},
        onMerge: (
            me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy,
            me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
        ) -> Unit = { _, _ -> },
        onArchive: (me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy) -> Unit = {},
    ) {
        var state by mutableStateOf(runBlocking { archiveState() })
        compose.setContent {
            InfosetVisualTheme(night = true) {
                ArchiveScreen(
                    state = state,
                    onSearchQueryChange = {},
                    onFilterChange = {},
                    onSelectAtom = {},
                    onToggleSelection = {},
                    onSelectAllVisible = {},
                    onClearSelection = {},
                    onAssignSelection = {},
                    onUnassignSelection = {},
                    onSetPrimarySelection = {},
                    onCreateGalaxyFromSelection = { _, _, _ -> },
                    onPinSelection = {},
                    onDeleteSelection = {},
                    onRestoreArchivedGalaxy = {},
                    onReviewKeep = onKeep,
                    onReviewMerge = onMerge,
                    onReviewArchive = onArchive,
                    actionError = null,
                )
            }
        }
    }

    private suspend fun insertReview(id: String, name: String, statement: String): String {
        val atom = atoms.create(library, statement)
        db.memoryGalaxyDao().insertGalaxy(
            MemoryGalaxyEntity(
                id = id,
                memoryId = library,
                name = name,
                createdByActorId = "remote:aire",
                createdAt = now++,
                updatedAt = now++,
                origin = "ANALYZER",
                status = "REVIEW",
                lockLevel = "CONFIRM",
                revision = 1,
            )
        )
        db.memoryGalaxyDao().insertMembership(
            MemoryGalaxyMembershipEntity(
                galaxyId = id,
                atomId = atom.id,
                addedByActorId = "remote:aire",
                createdAt = now++,
                role = "MEMBER",
                origin = "AIRE",
                updatedAt = now++,
            )
        )
        return atom.id
    }

    private suspend fun archiveState(): ArchiveUiState =
        buildArchiveUiState(snapshot(), ArchiveControls(), nowMillis = now)

    private suspend fun snapshot(): UniverseSnapshot {
        val galaxies = db.memoryGalaxyDao().getGalaxies(library)
        return buildUniverseSnapshot(
            memoryId = library,
            atoms = atoms.getAtoms(library),
            galaxies = galaxies,
            memberships = galaxies.flatMap { db.memoryGalaxyDao().getMembershipsForGalaxy(it.id) },
            events = emptyList(),
            proposals = db.memoryUniverseDao().proposalsForAnalysis(library),
            lineage = db.memoryUniverseDao().lineage(library),
            aliases = db.memoryUniverseDao().aliases(library),
            changes = db.memoryUniverseDao().changes(library, 100, 0),
        )
    }
}
