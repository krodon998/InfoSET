package me.rerere.rikkahub.ui.pages.chat

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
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
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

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
        // Use the same foreground Activity identity as the sheet's LocalContext.
        // On modern Android, clipboard reads from an unfocused test context can
        // return null even though setPrimaryClip succeeded.
        val context = compose.activity
        val settings = Settings()
        val expectedPlain = "第一段 ${Uuid.random()}\n\n第二段"
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(
                UIMessagePart.Text(expectedPlain), UIMessagePart.Reasoning("推理标记"),
                UIMessagePart.Tool("id", "fixture_call", "{}", listOf(UIMessagePart.Text("工具标记"))),
            ),
        )
        val conversation = Conversation(
            assistantId = Uuid.random(), title = "标题标记",
            messageNodes = listOf(MessageNode(messages = listOf(message))),
        )
        var visible by mutableStateOf(true)
        val dismissed = AtomicBoolean(false)
        // Clipboard reads are foreground-only on modern Android. Do not open
        // the sheet while the host is still waiting for its Activity window.
        fun awaitHostFocus(stage: String) {
            try {
                compose.waitUntil(15_000) {
                    var focused = false
                    compose.runOnUiThread { focused = context.hasWindowFocus() }
                    focused
                }
            } catch (failure: Throwable) {
                throw AssertionError("Clipboard host window did not regain focus: $stage", failure)
            }
        }
        awaitHostFocus("before opening clipboard sheet")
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
        val observed = AtomicReference<String?>()
        val clipboardEvents = AtomicInteger(0)
        fun readClip(): String? = manager.primaryClip
            ?.takeIf { it.itemCount > 0 && it.description.label == "Markdown" }
            ?.getItemAt(0)?.text?.toString()
        // Capture the real platform event while the dialog is still focused.
        // If the system overlay delays it, read from the Activity after focus returns.
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            clipboardEvents.incrementAndGet()
            readClip()?.let(observed::set)
        }
        compose.runOnUiThread { manager.addPrimaryClipChangedListener(listener) }
        try {
            fun copy(previous: String? = null): String {
                observed.set(null)
                val eventsBefore = clipboardEvents.get()
                var focusedRead = false
                var copied: String? = null
                try {
                    click(R.string.copy)
                    compose.waitUntil(timeoutMillis = 10_000) { dismissed.get() }
                    compose.waitUntil(timeoutMillis = 15_000) {
                        copied = observed.get()?.takeIf { it != previous }
                        if (copied == null) compose.runOnUiThread {
                            if (context.hasWindowFocus()) {
                                focusedRead = true
                                copied = readClip()?.takeIf { it != previous }
                            }
                        }
                        copied != null
                    }
                } catch (failure: Throwable) {
                    // Never print the clipboard contents, only focus/event evidence.
                    throw AssertionError(
                        "Clipboard platform read failed: phase=${if (previous == null) "plain" else "tools"}, " +
                            "dismissed=${dismissed.get()}, focusedRead=$focusedRead, " +
                            "clipboardEvents=${clipboardEvents.get() - eventsBefore}, " +
                            "observedMarkdown=${observed.get() != null}",
                        failure,
                    )
                }
                return checkNotNull(copied)
            }
            val plain = copy()
            assertEquals(expectedPlain, plain)
            awaitHostFocus("before reopening clipboard sheet")
            compose.runOnIdle { dismissed.set(false); visible = true }
            // Settings rows deliberately reserve pointer taps for the thumb.
            // Exercise the labeled accessibility switch action, not a tap on
            // the non-interactive text. Prove the option really changed first.
            val includeTools = compose.onNodeWithText(context.getString(R.string.chat_export_include_tools))
                .performScrollTo().assertIsOff()
            includeTools.performSemanticsAction(SemanticsActions.OnClick)
            includeTools.assertIsOn()
            val tools = copy(plain)
            assertTrue(expectedPlain.substringBefore("\n") in tools && "第二段" in tools)
            assertTrue("fixture_call" in tools && "工具标记" in tools)
            assertFalse("推理标记" in tools || "标题标记" in tools)
        } finally {
            compose.runOnUiThread { manager.removePrimaryClipChangedListener(listener) }
        }
    }
}
