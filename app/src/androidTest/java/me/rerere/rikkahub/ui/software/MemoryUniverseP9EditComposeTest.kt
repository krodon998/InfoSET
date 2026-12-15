package me.rerere.rikkahub.ui.software

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.ui.pages.software.universe.AtomEditScreen
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP9EditComposeTest {
    @get:Rule
    val compose = createComposeRule()

    private val koin get() = GlobalContext.get()
    private val repository get() = koin.get<AtomicMemoryRepository>()
    private val service get() = koin.get<MemoryAtomEditService>()
    private var cleanupMemoryId: String? = null

    @After
    fun cleanup() {
        cleanupMemoryId?.let { memoryId ->
            runBlocking { repository.deleteAll(memoryId) }
        }
    }

    @Test
    fun u5_editScreenShowsCurrentAndDraftWhenOptimisticSaveConflicts() {
        val memoryId = "test:p9-edit-ui:" + UUID.randomUUID()
        cleanupMemoryId = memoryId
        val opened =
            runBlocking {
                repository.create(
                    memoryId = memoryId,
                    statement = "opened body",
                    topic = "conflict fixture",
                )
            }

        compose.setContent {
            InfosetVisualTheme(night = true) {
                AtomEditScreen(
                    atom = opened,
                    onBack = {},
                    onSaved = {},
                    service = service,
                )
            }
        }

        compose
            .onNodeWithTag("memory.atom.edit.statement")
            .performTextReplacement("my unsaved body")

        runBlocking {
            repository.upsert(
                opened.copy(
                    statement = "database body",
                    updatedAt = opened.updatedAt + 10_000L,
                )
            )
        }

        compose.onNodeWithTag("memory.atom.edit.save").performClick()
        compose.waitUntil(5_000) {
            runCatching {
                compose.onNodeWithTag("memory.atom.edit.conflict").fetchSemanticsNode()
            }.isSuccess
        }

        compose.onNodeWithTag("memory.atom.edit.conflict").assertIsDisplayed()
        compose.onNodeWithText("database body").assertIsDisplayed()
        compose.onNodeWithText("my unsaved body").assertIsDisplayed()

        assertEquals(
            "database body",
            runBlocking { requireNotNull(repository.getAtom(memoryId, opened.id)).statement },
        )
    }
}
