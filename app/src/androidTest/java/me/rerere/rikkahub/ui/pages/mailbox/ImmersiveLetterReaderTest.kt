package me.rerere.rikkahub.ui.pages.mailbox

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.LetterScreen
import me.rerere.rikkahub.ui.pages.software.visual.LetterUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ImmersiveLetterReaderTest {
    @get:Rule val compose = createComposeRule()

    @Test fun readingScrollsUnderControlsAndNeverUnsealsSenderCopy() {
        lateinit var state: LazyListState
        var unsealed = 0
        var back = 0
        compose.setContent {
            SoftwareVisualHost {
                state = rememberLazyListState()
                LetterScreen(
                    letter = LetterUi("sent", "给未来的信", null,
                        List(40) { "这是原文段落 " + it + "，阅读内容应滚到悬浮控件后面。" }.joinToString("\n\n"),
                        null, 1L, 1L, showWrittenAt = false,
                        detailLines = listOf("收件人 · Aire")),
                    loaded = true, unavailable = "",
                    onUnseal = { unsealed++ }, actions = { Text("收藏") },
                    onBack = { back++ }, list = state, statusInset = 24.dp, bottomInset = 16.dp,
                )
            }
        }
        val content = compose.onNodeWithTag("letter.reader.body")
        val controls = compose.onNodeWithTag("letter.reader.controls")
        val controlBounds = controls.fetchSemanticsNode().boundsInRoot
        val bodyBounds = content.fetchSemanticsNode().boundsInRoot
        assertTrue(bodyBounds.top < controlBounds.top)
        compose.onNodeWithText("收件人 · Aire").assertIsDisplayed()
        content.performTouchInput { swipeUp() }
        compose.runOnIdle {
            assertTrue(state.firstVisibleItemScrollOffset > 0 || state.firstVisibleItemIndex > 0)
            assertEquals(0, unsealed)
        }
        assertEquals(controlBounds, controls.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription("返回信箱").performClick()
        compose.runOnIdle { assertEquals(1, back) }
    }
}
