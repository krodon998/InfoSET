package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.data.model.Conversation
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.uuid.Uuid

class WindowFolderUiTest {
    @Test
    fun filterKeepsAllUnfiledAndNamedFolderDistinct() {
        val owner = Uuid.parse("11111111-1111-1111-1111-111111111111")
        val folder = Uuid.parse("22222222-2222-2222-2222-222222222222")
        val unfiled = Conversation.ofId(
            Uuid.parse("33333333-3333-3333-3333-333333333333"),
            assistantId = owner,
        ).copy(title = "未归类")
        val filed = Conversation.ofId(
            Uuid.parse("44444444-4444-4444-4444-444444444444"),
            assistantId = owner,
        ).copy(title = "项目窗", folderId = folder)
        val windows = listOf(unfiled, filed)

        assertEquals(windows, filterWindowsByFolder(windows, WINDOW_FOLDER_ALL))
        assertEquals(listOf(unfiled), filterWindowsByFolder(windows, WINDOW_FOLDER_UNFILED))
        assertEquals(listOf(filed), filterWindowsByFolder(windows, folder.toString()))
    }
}
