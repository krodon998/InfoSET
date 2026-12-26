package me.rerere.rikkahub.ui.software

import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.ui.pages.software.selectedSetMemoryLibrary
import org.junit.Assert.*
import org.junit.Test

class SetMemoryLibraryTest {
    @Test fun onlyExplicitSelectionChoosesGlobalAndUnknownAssistantHasNoLibrary() {
        val a = Assistant(name = "A", useGlobalMemory = false)
        val b = Assistant(name = "B", useGlobalMemory = false)
        val settings = Settings(assistants = listOf(a, b), assistantId = a.id)
        assertEquals(a.id.toString(), settings.selectedSetMemoryLibrary())
        val next = settings.copy(assistantId = b.id)
        assertEquals(b.id.toString(), next.selectedSetMemoryLibrary())
        val shared = next.copy(assistants = listOf(a, b.copy(useGlobalMemory = true)))
        assertEquals(MemoryRepository.GLOBAL_MEMORY_ID, shared.selectedSetMemoryLibrary())
        assertEquals(a.id.toString(), shared.copy(assistantId = a.id).selectedSetMemoryLibrary())
        assertNull(shared.copy(assistantId = Uuid.random()).selectedSetMemoryLibrary())
    }
}
