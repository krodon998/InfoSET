package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.ui.components.message.ChatMessageNerdLine
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyReviewMode
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyReviewScopePicker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class PreflightUsageLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun singleLineRemainsScrollableAtLargeFontOnNarrowSurface() {
        val settings = runBlocking { GlobalContext.get().get<SettingsStore>().awaitLoaded() }
        val tokens = TokenUsage(promptTokens = 922_432, completionTokens = 696,
            cachedTokens = 456_131, cacheReadReported = true, cacheWriteReported = true)
        val message = UIMessage.assistant("测试").copy(usage = tokens, lastUsage = tokens, stepCount = 12,
            finishedAt = kotlinx.datetime.LocalDateTime(2026, 12, 30, 0, 1),
            createdAt = kotlinx.datetime.LocalDateTime(2026, 12, 30, 0, 0), generationTimeMs = 10000)
        var taps = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, 2f),
                    LocalSettings provides settings.copy(displaySetting = settings.displaySetting.copy(showTokenUsage = true))) {
                    ChatMessageNerdLine(message, onOpenUsage = { taps++ }, modifier = Modifier.width(160.dp))
                }
            }
        }
        val row = compose.onNodeWithTag("chat.message.usage/${message.id}")
        val first = compose.onNode(hasContentDescription("12 步"), useUnmergedTree = true)
        val centerY = first.fetchSemanticsNode().boundsInRoot.center.y
        val cached = compose.onNode(hasContentDescription("末次缓存读取", substring = true), useUnmergedTree = true)
        cached.performScrollTo().assertIsDisplayed()
        assertEquals(centerY, cached.fetchSemanticsNode().boundsInRoot.center.y, 3f)
        row.performClick()
        assertEquals(1, taps)
    }

    @Test fun reviewScopesRemainEqualAndSelectionSafeAtTwoXFont() {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                    Column(Modifier.width(280.dp)) {
                        var mode by remember { mutableStateOf(GalaxyReviewMode.INCREMENTAL) }
                        GalaxyReviewScopePicker(mode, enabled = true, libraryBusy = true) { mode = it }
                    }
                }
            }
        }
        val row = compose.onNodeWithTag("memory.review.scope.row").fetchSemanticsNode().boundsInRoot
        val cells = GalaxyReviewMode.entries.map { item ->
            compose.onNodeWithTag("memory.review.scope/${item.name}").fetchSemanticsNode().boundsInRoot
        }
        cells.forEach { bounds ->
            assertEquals(cells.first().width, bounds.width, 1f)
            assertEquals(cells.first().height, bounds.height, 1f)
        }
        assertEquals(row.left, cells.first().left, 1f)
        assertEquals(row.right, cells.last().right, 1f)
        assertTrue(cells.first().height > 0)
        compose.onNodeWithTag("memory.review.scope/FULL_LIBRARY").assertIsNotEnabled()
        compose.onNodeWithTag("memory.review.scope/FULL_GALAXY").performClick().assertIsSelected()
    }
}
