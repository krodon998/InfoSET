package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.uuid.Uuid
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.components.message.ChatMessageLayout
import me.rerere.rikkahub.ui.components.message.TranslationButton
import me.rerere.rikkahub.ui.components.richtext.FoldableMessageText
import me.rerere.rikkahub.ui.components.richtext.LocalFullText
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.pages.favorite.NodeFavoriteListItem
import me.rerere.rikkahub.ui.pages.favorite.SwipeableFavoriteCard
import me.rerere.rikkahub.ui.pages.search.SearchCard
import me.rerere.rikkahub.ui.pages.search.SearchSelection
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.ui.toast.rememberToasterState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MessageInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun longPressActionsAndMultiSelectionDoNotNavigate() {
        val selection = SearchSelection()
        val rows = listOf(MessageHit("a", "n", "1"), MessageHit("b", "n", "2"))
        val actions = mutableListOf<Pair<MessageHit, HitAction>>()
        var visits = 0
        compose.setContent {
            CompositionLocalProvider(LocalSoftwareSurface provides true) {
                Column {
                    rows.forEachIndexed { index, hit ->
                        SearchCard(hit, selection, { hits, action, _ -> actions += hits.single() to action },
                            "窗口", "结果" + index, "12:00", onClick = { visits++ })
                    }
                }
            }
        }
        for (label in listOf("复制", "收藏", "多选")) {
            compose.onNodeWithText("结果0").performTouchInput { longClick() }
            compose.onNodeWithText(label).performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithText("结果1").performClick()
        compose.runOnIdle {
            assertEquals(listOf(rows[0] to HitAction.Copy, rows[0] to HitAction.Favorite), actions)
            assertEquals(rows.toSet(), selection.hits)
            assertEquals(0, visits)
            selection.clear()
        }
        compose.onNodeWithText("结果0").performClick()
        compose.runOnIdle { assertEquals(1, visits) }
    }

    @Test fun onlyLeftDragRevealsFavoriteActionsAndReleaseNeverRemovesAnything() {
        var reveal by mutableStateOf(false)
        var copies = 0
        var removals = 0
        val item = NodeFavoriteListItem("1", "key", Uuid.random(), Uuid.random(), "窗口", "收藏预览", 0L)
        compose.setContent {
            SwipeableFavoriteCard(
                item, still = true, revealed = reveal, reveal = { reveal = it },
                onCopy = { copies++ }, onClick = { error("unexpected navigation") }, onDelete = { removals++ },
                modifier = Modifier.width(300.dp).testTag("saving"),
            )
        }
        val row = compose.onNodeWithTag("saving")
        row.performTouchInput { swipeRight() }
        compose.runOnIdle { assertFalse(reveal) }
        row.performTouchInput { swipeLeft() }
        compose.runOnIdle { assertTrue(reveal); assertEquals(0, removals) }
        compose.onNodeWithContentDescription("复制").performClick()
        compose.runOnIdle { assertEquals(1, copies); assertFalse(reveal) }
        row.performTouchInput { swipeLeft() }
        row.performTouchInput { swipeRight() }
        compose.runOnIdle { assertFalse(reveal); assertEquals(0, removals) }
        row.performTouchInput { swipeLeft() }
        compose.onNodeWithContentDescription("取消收藏").performClick()
        compose.runOnIdle { assertEquals(1, removals); assertFalse(reveal) }
    }

    @Test fun longBodyCanReopenAndImageExportAlwaysGetsFullContent() {
        var export by mutableStateOf(false)
        val settings = Settings()
        compose.setContent {
            CompositionLocalProvider(LocalSettings provides settings, LocalFullText provides export) {
                FoldableMessageText("长".repeat(481), "source") { Text("完整内容") }
            }
        }
        compose.onNodeWithText("完整内容").assertDoesNotExist()
        compose.onNodeWithText("展开全文").performClick()
        compose.onNodeWithText("完整内容").assertIsDisplayed()
        compose.onNodeWithText("收起").performClick()
        compose.onNodeWithText("完整内容").assertDoesNotExist()
        compose.runOnIdle { export = true }
        compose.onNodeWithText("完整内容").assertIsDisplayed()
        compose.onNodeWithText("展开全文").assertDoesNotExist()
    }

    @Test fun translationControlReversesAndKeepsItsPlace() {
        var translated by mutableStateOf(false)
        compose.setContent {
            TranslationButton(translated, null) { translated = !translated }
        }
        val original = compose.onNodeWithContentDescription("查看译文")
        val bounds = original.fetchSemanticsNode().boundsInRoot
        val translate = compose.onNodeWithTag("chat.translation.translate", useUnmergedTree = true)
        val back = compose.onNodeWithTag("chat.translation.original", useUnmergedTree = true)
        original.assertWidthIsEqualTo(36.dp).assertHeightIsEqualTo(36.dp)
        translate.assertIsDisplayed()
        back.assertDoesNotExist()
        compose.onNodeWithText("译文", useUnmergedTree = true).assertDoesNotExist()
        original.performTouchInput { click() }
        val alternate = compose.onNodeWithContentDescription("查看原文")
        assertEquals(bounds, alternate.fetchSemanticsNode().boundsInRoot)
        back.assertIsDisplayed()
        translate.assertDoesNotExist()
        compose.onNodeWithText("原文", useUnmergedTree = true).assertDoesNotExist()
        alternate.performClick()
        original.assertIsDisplayed()
        translate.assertIsDisplayed()
    }

    @Test fun translationStaysOutsideEitherBubbleOnNarrowScreens() {
        var message by mutableStateOf(UIMessage.assistant("first"))
        val settings = Settings()
        compose.setContent {
            CompositionLocalProvider(
                LocalSettings provides settings,
                LocalToaster provides rememberToasterState(),
                LocalSoftwareSurface provides true,
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                ChatMessageLayout(
                    message = message, assistant = null, model = null, loading = false,
                    modifier = Modifier.width(200.dp), onTapAssistant = null,
                    translationButton = { TranslationButton(false, null, message.role) {} },
                ) {
                    Text("body", Modifier.fillMaxWidth().height(216.dp).testTag("bubble"))
                }
            }
        }
        fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        assertTrue(bounds("chat.translation.switch").right <= bounds("bubble").left)
        assertTrue(bounds("chat.translation.switch").bottom < bounds("bubble").center.y)
        compose.runOnIdle { message = UIMessage.user("second") }
        assertTrue(bounds("chat.translation.switch").left >= bounds("bubble").right)
        assertTrue(bounds("chat.translation.switch").bottom < bounds("bubble").center.y)
    }

    @Test fun translationWaitsInTheSameSpaceWithLargeFontsAndDarkColors() {
        var pending by mutableStateOf<String?>("等待翻译")
        var taps = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    TranslationButton(false, pending) { taps++ }
                }
            }
        }
        val waiting = compose.onNodeWithContentDescription("等待翻译")
        val bounds = waiting.fetchSemanticsNode().boundsInRoot
        waiting.assertIsNotEnabled().performTouchInput { click() }
        compose.onNodeWithTag("chat.translation.translate", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(0, taps)
            pending = null
        }
        val ready = compose.onNodeWithContentDescription("查看译文")
        assertEquals(bounds, ready.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag("chat.translation.translate", useUnmergedTree = true)
            .assertWidthIsEqualTo(20.dp).assertHeightIsEqualTo(20.dp)
        ready.performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, taps) }
    }
}
