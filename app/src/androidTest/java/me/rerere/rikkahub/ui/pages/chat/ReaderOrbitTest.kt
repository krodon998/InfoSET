package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.ui.components.message.OrbitHost
import me.rerere.rikkahub.ui.components.message.TranslationButton
import me.rerere.rikkahub.ui.components.message.rememberTranslationView
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.favorite.FavoriteNoticeHost
import me.rerere.rikkahub.ui.pages.search.SearchSelection
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReaderOrbitTest {
    @get:Rule val compose = createComposeRule()

    @Test fun readerOnlyOffersThreeActionsAndKeepsTheRequestedVersion() {
        val first = MessageHit("window", "node-1", "version-1")
        val second = MessageHit("window", "node-2", "historical-version")
        val selection = SearchSelection()
        val results = mutableListOf<Pair<List<MessageHit>, HitAction>>()
        val actions = ReaderActions(selection) { hits, action, complete ->
            results += hits to action
            complete()
        }
        compose.setContent {
            CompositionLocalProvider(LocalSettings provides Settings(), LocalSoftwareSurface provides true) {
                OrbitHost(reduced = true) {
                    Column {
                        listOf(first, second).forEachIndexed { i, hit ->
                            ReaderBubble(MessageRole.ASSISTANT, Color.Gray, i == 1, hit, actions, 0) {
                                Text("消息$i", Modifier.size(160.dp, 52.dp))
                            }
                        }
                    }
                }
            }
        }
        for (effect in listOf("Copy", "Save", "Select")) {
            compose.onNodeWithText("消息1").performTouchInput { longClick() }
            compose.onAllNodes(hasTestTag("chat.orbit.Copy") or hasTestTag("chat.orbit.Save") or
                hasTestTag("chat.orbit.Select")).assertCountEquals(3)
            for (other in listOf("Quote", "React", "Fork", "Renew", "Edit", "Translate", "Remove")) {
                compose.onNodeWithTag("chat.orbit.$other").assertDoesNotExist()
            }
            compose.onNodeWithTag("chat.orbit.$effect").performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithText("消息0").performClick()
        compose.runOnIdle {
            assertEquals(setOf(first, second), selection.hits)
            actions.apply(HitAction.Copy, sequenceOf(first.node, second.node))
            assertEquals(listOf(listOf(second) to HitAction.Copy, listOf(second) to HitAction.Favorite,
                listOf(first, second) to HitAction.Copy), results)
            assertTrue(selection.hits.isEmpty())
        }
    }

    @Test fun translationSwitchSurvivesStreamingAndResetsWhenSourceChanges() {
        var id by mutableStateOf("one")
        var body by mutableStateOf("甲")
        var pending by mutableStateOf<String?>(null)
        compose.setContent {
            val state = rememberTranslationView(id, body, pending)
            Column {
                Text(state.displayed ?: "原始内容")
                TranslationButton(state.displayed != null, pending, onClick = state.toggle)
            }
        }
        compose.onNodeWithContentDescription("查看译文").performClick()
        compose.onNodeWithText("原始内容").assertDoesNotExist()
        compose.runOnIdle { body = "甲乙" }
        compose.onNodeWithText("甲乙").assertIsDisplayed()
        compose.onNodeWithContentDescription("查看原文").performClick()
        compose.onNodeWithText("甲乙").assertDoesNotExist()
        compose.onNodeWithContentDescription("查看译文").performClick()
        compose.runOnIdle { id = "two" }
        compose.onNodeWithText("原始内容").assertIsDisplayed()
        compose.runOnIdle { pending = "等待翻译" }
        compose.onNodeWithContentDescription("等待翻译").assertIsNotEnabled()
    }

    @Test fun darkFavoriteNoticeKeepsUndoAction() {
        val state = SnackbarHostState()
        var result: SnackbarResult? = null
        compose.setContent {
            CompositionLocalProvider(LocalDarkMode provides true) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    FavoriteNoticeHost(state)
                    LaunchedEffect(state) {
                        result = state.showSnackbar("收藏已移除", "撤销", withDismissAction = true,
                            duration = SnackbarDuration.Indefinite)
                    }
                }
            }
        }
        compose.onNodeWithText("收藏已移除").assertIsDisplayed()
        compose.onNodeWithText("撤销").performClick()
        compose.runOnIdle { assertEquals(SnackbarResult.ActionPerformed, result) }
    }
}
