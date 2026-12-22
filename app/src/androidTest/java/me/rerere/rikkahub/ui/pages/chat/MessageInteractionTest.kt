package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.components.message.TranslationButton
import me.rerere.rikkahub.ui.components.richtext.FoldableMessageText
import me.rerere.rikkahub.ui.components.richtext.LocalFullText
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.favorite.NodeFavoriteListItem
import me.rerere.rikkahub.ui.pages.favorite.SwipeableFavoriteCard
import me.rerere.rikkahub.ui.pages.search.SearchCard
import me.rerere.rikkahub.ui.pages.search.SearchSelection
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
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
        original.performClick()
        val alternate = compose.onNodeWithContentDescription("查看原文")
        assertEquals(bounds, alternate.fetchSemanticsNode().boundsInRoot)
        alternate.performClick()
        original.assertIsDisplayed()
    }
}
