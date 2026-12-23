package me.rerere.rikkahub.ui.pages.chat

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.uuid.Uuid
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.ui.toast.rememberToasterState
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ChatExportSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pngClipboardUsesAReadableImageUri() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("test-export", ".png", context.cacheDir)
        try {
            val bitmap = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                file.outputStream().use { assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            val clip = context.chatExportImageClip(file)
            assertTrue(clip.description.hasMimeType("image/png"))
            val uri = checkNotNull(clip.getItemAt(0).uri)
            assertEquals("content", uri.scheme)
            val bytes = checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() }
            assertArrayEquals(file.readBytes(), bytes)
        } finally {
            file.delete()
        }
    }

    @Test fun copySelectionIncludesToolsOnlyWhenRequested() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = Settings()
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text("第一段\n\n第二段"), UIMessagePart.Reasoning("推理标记"),
                UIMessagePart.Tool("id", "fixture_call", "{}", listOf(UIMessagePart.Text("工具标记"))),
            ),
        )
        val conversation = Conversation(
            assistantId = Uuid.random(), title = "标题标记",
            messageNodes = listOf(MessageNode(messages = listOf(message))),
        )
        var visible by mutableStateOf(true)
        val dismissed = AtomicBoolean(false)
        compose.setContent {
            CompositionLocalProvider(
                LocalSettings provides settings,
                LocalToaster provides rememberToasterState(),
                LocalSoftwareSurface provides false,
            ) {
                MaterialTheme {
                    ChatExportSheet(
                        visible = visible, onDismissRequest = { visible = false; dismissed.set(true) },
                        conversation = conversation, selectedMessages = listOf(message),
                        onHide = { error("unexpected hide") }, onDelete = { error("unexpected deletion") },
                    )
                }
            }
        }
        fun click(id: Int) = compose.onNodeWithText(context.getString(id)).performScrollTo().performClick()
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        fun copy(previous: String? = null): String {
            click(R.string.copy)
            compose.waitUntil(timeoutMillis = 10_000) { dismissed.get() }
            // Dismissing the sheet and returning window focus are separate Android events.
            // Until focus returns the platform can hide the clip even after a successful write.
            var copied: String? = null
            compose.waitUntil(timeoutMillis = 5_000) {
                val clip = manager.primaryClip
                copied = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                copied != null && copied != previous
            }
            return checkNotNull(copied)
        }
        val plain = copy()
        assertEquals("第一段\n\n第二段", plain)
        compose.runOnIdle { dismissed.set(false); visible = true }
        click(R.string.chat_export_include_tools)
        val tools = copy(plain)
        assertTrue("fixture_call" in tools && "工具标记" in tools)
        assertFalse("推理标记" in tools || "标题标记" in tools)
    }
}
