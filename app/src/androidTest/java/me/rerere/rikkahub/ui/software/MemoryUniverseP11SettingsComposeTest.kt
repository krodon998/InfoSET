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
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.UniverseAutoMode
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.data.memory.universe.events.EventWatermarkStore
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyOrganizationSettingsCard
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP11SettingsComposeTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var atoms: AtomicMemoryRepository
    private lateinit var service: MemoryGalaxyService
    private lateinit var runner: EventRunner
    private val library = "test:p11-settings"
    private var watermark = 0L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        atoms = AtomicMemoryRepository(db.memoryAtomDao(), db.objectReferenceDao())
        service = MemoryGalaxyService(db)
        runner =
            EventRunner(
                database = db,
                atoms = atoms,
                galaxyService = service,
                watermarks =
                object : EventWatermarkStore {
                    override suspend fun get(memoryId: String, defaultValue: Long): Long =
                        watermark.takeIf { it != 0L } ?: defaultValue

                    override suspend fun set(memoryId: String, value: Long) {
                        watermark = value
                    }
                },
            )
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun settingsOnlyOffersOffAndSuggestAndCalibrationReadPreservesMode() {
        var settings by
            mutableStateOf(
                Settings(
                    memoryUniversePolicies =
                    mapOf(
                        library to
                            MemoryUniversePolicy(
                                autoMode = UniverseAutoMode.OFF,
                                calibrationUntil = 1L,
                            )
                    )
                )
            )
        compose.setContent {
            InfosetVisualTheme(night = true) {
                GalaxyOrganizationSettingsCard(
                    memoryId = library,
                    settings = settings,
                    reviewCount = 2,
                    pendingProposalCount = 3,
                    syncConflictCount = 1,
                    service = service,
                    eventRunner = runner,
                    onUpdateSettings = { edit -> settings = edit(settings) },
                    onOpen = {},
                )
            }
        }

        compose.onNodeWithText("● 关闭").assertIsDisplayed()
        compose.onNodeWithText("○ 只提议").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("自动执行", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("自动整理 Galaxy", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("自动合并", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("自动拆分", substring = true).fetchSemanticsNodes().isEmpty())

        compose.onNodeWithTag("memory.galaxy.settings.mode.suggest").performClick()
        compose.runOnIdle {
            assertEquals(UniverseAutoMode.SUGGEST, settings.memoryUniversePolicies.getValue(library).autoMode)
        }
        compose.onNodeWithTag("memory.galaxy.settings.mode.off").performClick()
        compose.runOnIdle {
            assertEquals(UniverseAutoMode.OFF, settings.memoryUniversePolicies.getValue(library).autoMode)
        }

        compose.onNodeWithTag("memory.galaxy.settings.calibration.summary").performClick()
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithText("校准小结").fetchSemanticsNode() }.isSuccess
        }
        compose.runOnIdle {
            assertTrue(library in settings.memoryUniverseCalibrationSummaryReadAt)
            assertEquals(UniverseAutoMode.OFF, settings.memoryUniversePolicies.getValue(library).autoMode)
        }
        compose.onNodeWithTag("memory.galaxy.settings.rebuild-events").fetchSemanticsNode()
        compose.onNodeWithTag("memory.galaxy.settings.restore-seeds").fetchSemanticsNode()
        compose.onNodeWithTag("memory.galaxy.settings.history").fetchSemanticsNode()
        compose.onNodeWithTag("memory.galaxy.settings.proposals").fetchSemanticsNode()
        compose.onNodeWithTag("memory.galaxy.settings.sync").fetchSemanticsNode()
    }
}
