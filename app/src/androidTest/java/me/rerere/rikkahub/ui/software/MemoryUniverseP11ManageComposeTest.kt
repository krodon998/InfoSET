package me.rerere.rikkahub.ui.software

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyCardSheet
import me.rerere.rikkahub.ui.pages.software.universe.manage.GalaxyManageSheet
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP11ManageComposeTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var service: MemoryGalaxyService
    private lateinit var atoms: AtomicMemoryRepository
    private var now = 10_000L
    private val library = "test:p11-u6"

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        atoms = AtomicMemoryRepository(db.memoryAtomDao(), db.objectReferenceDao()) { now++ }
        service = MemoryGalaxyService(db, clock = { now++ })
        runBlocking {
            service.create(library, UniverseActor.User, "Alpha", id = "g-alpha")
            service.create(library, UniverseActor.User, "Beta", id = "g-beta")
            service.create(library, UniverseActor.User, "Split source", id = "g-split")
            service.create(library, UniverseActor.User, "Full split source", id = "g-full")
            val a = atoms.create(library, "first split atom", topic = "First")
            val b = atoms.create(library, "second split atom", topic = "Second")
            val c = atoms.create(library, "first full split atom", topic = "Full first")
            val d = atoms.create(library, "second full split atom", topic = "Full second")
            service.assign(library, UniverseActor.User, listOf(a.id, b.id), "g-split")
            service.assign(library, UniverseActor.User, listOf(c.id, d.id), "g-full")
        }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun u6_manageJourneyUsesServiceForRenameLockArchiveRestoreMergeAndSpinOff() {
        var snapshot by mutableStateOf(runBlocking { snapshot() })
        var managedId by mutableStateOf("g-alpha")
        compose.setContent {
            InfosetVisualTheme(night = true) {
                GalaxyManageSheet(
                    memoryId = library,
                    galaxyId = managedId,
                    snapshot = snapshot,
                    service = service,
                    onDismiss = {},
                    onOpenInspector = {},
                )
            }
        }

        assertTrue(compose.onAllNodesWithText("删除 Galaxy").fetchSemanticsNodes().isEmpty())
        captureManagement("open", "memory.galaxy.manage.edit")
        compose.onNodeWithTag("memory.galaxy.manage.edit").performClick()
        compose.onNodeWithTag("memory.galaxy.manage.name").performTextReplacement("Alpha renamed")
        compose.onNodeWithTag("memory.galaxy.manage.description").performTextReplacement("managed description")
        compose.onNodeWithTag("memory.galaxy.manage.color").performTextReplacement("blue")
        compose.onNodeWithTag("memory.galaxy.manage.form").performTextReplacement("RING")
        captureManagement("edit", "memory.galaxy.manage.save")
        compose.onNodeWithTag("memory.galaxy.manage.save").performClick()
        waitFor {
            runBlocking {
                db.memoryGalaxyDao().getGalaxy("g-alpha")?.let {
                    it.name == "Alpha renamed" &&
                        it.formHint == "RING" &&
                        it.revision >= 3
                } == true
            }
        }
        assertTrue(runBlocking { db.memoryUniverseDao().changes(library, 20, 0).any { it.kind == "RENAME" } })
        refresh { snapshot = it }

        compose.onNodeWithTag("memory.galaxy.manage.lock").performClick()
        captureManagement("lock", "memory.galaxy.lock.fixed")
        compose.onNodeWithTag("memory.galaxy.lock.fixed").performClick()
        waitFor { runBlocking { db.memoryGalaxyDao().getGalaxy("g-alpha")?.lockLevel == "FIXED" } }
        assertTrue(runBlocking { db.memoryUniverseDao().changes(library, 20, 0).any { it.kind == "LOCK" } })
        refresh { snapshot = it }

        compose.onNodeWithTag("memory.galaxy.manage.archive").performClick()
        waitFor { runBlocking { db.memoryGalaxyDao().getGalaxy("g-alpha")?.status == "ARCHIVED" } }
        refresh { snapshot = it }
        captureManagement("archived", "memory.galaxy.manage.restore")
        compose.onNodeWithTag("memory.galaxy.manage.restore").assertIsDisplayed().performClick()
        waitFor { runBlocking { db.memoryGalaxyDao().getGalaxy("g-alpha")?.status == "ACTIVE" } }
        assertTrue(runBlocking { db.memoryUniverseDao().changes(library, 30, 0).any { it.kind == "RESTORE" } })
        refresh { snapshot = it }

        compose.onNodeWithTag("memory.galaxy.manage.merge").performClick()
        compose.onNodeWithTag("memory.galaxy.merge.target/g-beta").performClick()
        captureManagement("merge", "memory.galaxy.merge.confirm")
        compose.onNodeWithTag("memory.galaxy.merge.confirm").performClick()
        waitFor { runBlocking { db.memoryGalaxyDao().getGalaxy("g-alpha")?.status == "MERGED" } }
        assertTrue(runBlocking { db.memoryUniverseDao().changes(library, 40, 0).any { it.kind == "MERGE" } })

        refresh {
            snapshot = it
            managedId = "g-split"
        }
        compose.onNodeWithTag("memory.galaxy.manage.split").performClick()
        val firstId = runBlocking { db.memoryGalaxyDao().getMembershipsForGalaxy("g-split").first().atomId }
        compose.onNodeWithTag("memory.galaxy.split.atom/$firstId").performClick()
        compose.onNodeWithTag("memory.galaxy.split.name1").performTextReplacement("Spin child")
        captureManagement("split", "memory.galaxy.split.confirm")
        compose.onNodeWithTag("memory.galaxy.split.confirm").performClick()
        waitFor {
            runBlocking {
                db.memoryGalaxyDao().getGalaxies(library).any {
                    it.name == "Spin child" &&
                        it.status == "ACTIVE"
                }
            }
        }
        assertEquals("ACTIVE", runBlocking { db.memoryGalaxyDao().getGalaxy("g-split")?.status })
        assertTrue(runBlocking { db.memoryUniverseDao().changes(library, 50, 0).any { it.kind == "SPIN_OFF" } })

        refresh {
            snapshot = it
            managedId = "g-full"
        }
        compose.onNodeWithTag("memory.galaxy.manage.split").performClick()
        compose.onNodeWithTag("memory.galaxy.split.full").performClick()
        val fullFirstId = runBlocking { db.memoryGalaxyDao().getMembershipsForGalaxy("g-full").first().atomId }
        compose.onNodeWithTag("memory.galaxy.split.atom/$fullFirstId").performClick()
        compose.onNodeWithTag("memory.galaxy.split.name1").performTextReplacement("Full left")
        compose.onNodeWithTag("memory.galaxy.split.name2").performTextReplacement("Full right")
        compose.onNodeWithTag("memory.galaxy.split.confirm").performClick()
        waitFor { runBlocking { db.memoryGalaxyDao().getGalaxy("g-full")?.status == "SPLIT" } }
        assertEquals(2, runBlocking { db.memoryUniverseDao().lineageByParent("g-full").count { it.kind == "SPLIT" } })
        assertTrue(runBlocking { db.memoryUniverseDao().changes(library, 80, 0).any { it.kind == "SPLIT" } })
    }

    @Test
    fun galaxyCardHasGovernanceEntriesAndNoDeleteAction() {
        val snapshot = runBlocking { snapshot() }
        val galaxy = snapshot.activeGalaxies.first { it.id == "g-alpha" }
        var managed = false
        var proposals = false
        compose.setContent {
            InfosetVisualTheme(night = true) {
                GalaxyCardSheet(
                    galaxy = galaxy,
                    snapshot = snapshot,
                    onDismiss = {},
                    onViewAllChanges = {},
                    onManage = { managed = true },
                    onOpenPendingProposals = { proposals = true },
                )
            }
        }
        compose.onNodeWithTag("memory.galaxy.card.manage").performClick()
        compose.runOnIdle { assertTrue(managed) }
        compose.onNodeWithText("删除 Galaxy").assertDoesNotExist()
    }

    private fun captureManagement(name: String, control: String) {
        if (InstrumentationRegistry.getArguments().getString("p14Manage") != "true") return
        compose.onNodeWithTag(control).assertExists()
        compose.awaitUniverseFrame()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val directory = "/sdcard/Download/InfoSET-native-preview"
        device.executeShellCommand("mkdir -p $directory")
        device.executeShellCommand("screencap -p $directory/InfoSET-Memory-P11-manage-$name.png")
    }

    private fun waitFor(predicate: () -> Boolean) {
        compose.waitUntil(timeoutMillis = 5_000, condition = predicate)
    }

    private fun refresh(set: (UniverseSnapshot) -> Unit) {
        val refreshed = runBlocking { snapshot() }
        compose.runOnIdle { set(refreshed) }
        compose.waitForIdle()
    }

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
