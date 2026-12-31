package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatProcessingIndicatorTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun fallbackIconStaysNextToTheCenteredModelLabel() {
        val short = "已切换备用模型\n备用：model-2"
        val long = "已切换备用模型\n备用账号：a-long-model-name-that-wraps-in-a-narrow-window"
        var narrow by mutableStateOf(false)
        compose.setContent {
            val density = Density(LocalDensity.current.density, if (narrow) 1.6f else 1f)
            CompositionLocalProvider(LocalDensity provides density, LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(
                    Modifier.width(if (narrow) 220.dp else 320.dp).testTag("timeline"),
                    contentAlignment = Alignment.Center,
                ) {
                    ChatProcessingIndicator(if (narrow) long else short)
                }
            }
        }
        for (compact in listOf(false, true)) {
            compose.runOnIdle { narrow = compact }
            val panel = compose.onNodeWithTag("timeline").fetchSemanticsNode().boundsInRoot
            val icon = compose.onNodeWithTag("chat.processing.indicator").fetchSemanticsNode().boundsInRoot
            val label = compose.onNodeWithText(if (compact) long else short).fetchSemanticsNode().boundsInRoot
            assertEquals(panel.center.x, (icon.left + label.right) / 2, 1f)
            assertEquals(label.center.y, icon.center.y, 1f)
            assertEquals(with(compose.density) { 8.dp.toPx() }, label.left - icon.right, 1f)
            if (compact) {
                assertTrue(label.height > icon.height * 2)
                assertTrue(icon.left >= panel.left && label.right <= panel.right)
            } else {
                assertTrue(icon.left - panel.left > panel.width * .1f)
            }
        }
    }
}
