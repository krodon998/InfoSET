package me.rerere.rikkahub.ui.software

import android.view.ViewConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.ui.pages.chat.WindowChoiceRow
import me.rerere.rikkahub.ui.pages.chat.WindowDragList
import me.rerere.rikkahub.ui.pages.software.visual.AtelierFloor
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.rikkahub.ui.pages.software.visual.TraceUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class SoftwareCompactLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun actualDeskPapersFitBetweenBulbAndGlass() {
        var width by mutableStateOf(320)
        var opened = ""
        val samples = (0..2).map { TraceUi("item-$it", "记录 $it", "活动", 1L, false) }
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1f)) {
                InfosetVisualTheme(night = false) {
                    Box(Modifier.width(width.dp)) {
                        AtelierFloor(samples, emptyList(), { opened = it }, {})
                    }
                }
            }
        }
        for ((span, count) in listOf(280 to 1, 320 to 2, 440 to 3)) {
            compose.runOnIdle { width = span }
            val desk = compose.onNodeWithTag("software.habitat.desk").fetchSemanticsNode().boundsInRoot
            for (index in 0 until count) {
                val paper = compose.onNodeWithTag("software.habitat.paper.$index")
                val bounds = paper.fetchSemanticsNode().boundsInRoot
                assertTrue(bounds.left >= desk.left - 2f && bounds.right <= desk.right + 2f)
                paper.performClick()
                compose.runOnIdle { assertEquals("item-$index", opened) }
            }
            compose.onNodeWithTag("software.habitat.paper.$count").assertDoesNotExist()
        }
    }

    @Test
    fun windowHoldSelectsButVerticalDragOnlyCommitsOnceOnRelease() {
        val owner = Uuid.random()
        val windows = listOf("First", "Last").map {
            Conversation.ofId(Uuid.random(), assistantId = owner).copy(title = it)
        }
        val moves = mutableListOf<Int>()
        var opens = 0
        var selections = 0
        compose.setContent {
            MaterialTheme {
                WindowDragList(
                    modifier = Modifier.fillMaxSize(),
                    bottomSpace = 0.dp,
                    windows = windows,
                    folder = windows,
                    canSort = true,
                    onSelect = { selections++ },
                    onDrop = { _, index, _ -> moves.add(index) },
                    row = { window, lifted ->
                        WindowChoiceRow(
                            title = window.title,
                            subtitle = "未归类",
                            selected = lifted,
                            onClick = { opens++ },
                        )
                    },
                ) {}
            }
        }
        val row = compose.onNodeWithText("First")
        row.performTouchInput { click() }
        row.performTouchInput { longClick() }
        val distance = compose.onNodeWithText("Last").fetchSemanticsNode().boundsInRoot.center.y -
            row.fetchSemanticsNode().boundsInRoot.center.y
        val hold = ViewConfiguration.getLongPressTimeout().toLong() + 200L
        row.performTouchInput {
            down(center)
            advanceEventTime(hold)
            moveBy(Offset(0f, distance))
            cancel()
        }
        compose.runOnIdle { assertTrue(moves.isEmpty()) }
        row.performTouchInput {
            down(center)
            advanceEventTime(hold)
            moveBy(Offset(0f, distance))
            up()
        }
        compose.runOnIdle {
            assertEquals(1, opens)
            assertEquals(1, selections)
            assertEquals(listOf(2), moves)
        }
    }

    @Test
    fun primaryWindowFitsAndModeDoesNotSelectTheWindow() {
        val description = "主时间线"
        var scale by mutableStateOf(1f)
        var toggles = 0
        var opens = 0
        compose.setContent {
            val density = Density(LocalDensity.current.density, scale)
            CompositionLocalProvider(LocalDensity provides density) {
                MaterialTheme {
                    Box(Modifier.width(320.dp)) {
                        WindowChoiceRow(
                            title = "Aire",
                            subtitle = description,
                            selected = false,
                            mode = ConversationContextMode.FLOWING,
                            onMode = { toggles++ },
                            onClick = { opens++ },
                        )
                    }
                }
            }
        }
        for (size in listOf(1f, 2f)) {
            compose.runOnIdle { scale = size }
            for (label in listOf(description, "忆脉流动")) {
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { read -> read(layouts) }
                val text = layouts.single()
                assertFalse(text.hasVisualOverflow)
                assertFalse(text.isLineEllipsized(text.lineCount - 1))
                if (label == "忆脉流动") assertEquals(1, text.lineCount)
            }
            compose.onNodeWithText("忆脉流动").performClick()
        }
        compose.runOnIdle {
            assertEquals(2, toggles)
            assertEquals(0, opens)
        }
    }
}
