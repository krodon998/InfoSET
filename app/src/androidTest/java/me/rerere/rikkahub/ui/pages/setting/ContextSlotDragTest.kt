package me.rerere.rikkahub.ui.pages.setting

import android.view.ViewConfiguration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.ContextSlot
import me.rerere.rikkahub.data.ai.ContextSlotSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ContextSlotDragTest {
    @get:Rule val compose = createComposeRule()

    private val hold = ViewConfiguration.getLongPressTimeout().toLong() + 200L
    private val moves = mutableListOf<Pair<String, String>>()
    private val edits = mutableListOf<String>()
    private val toggles = mutableListOf<String>()
    private val list get() = compose.onNodeWithTag("slots")
    private fun card(id: String) = compose.onNodeWithTag("context.slot.$id")
    private fun centerOf(id: String) = card(id).fetchSemanticsNode().boundsInRoot.center -
        list.fetchSemanticsNode().boundsInRoot.topLeft

    private fun show(locked: Boolean = false, enabled: Boolean = true) {
        val slots = List(24) { index ->
            val fixed = index == 1 && locked
            ContextSlot(
                id = "$index", name = "Slot $index", order = index * 10, locked = fixed,
                content = if (index == 1) "line one\nline two" else "line",
                sourceType = if (fixed) ContextSlotSourceType.CURRENT_USER_MESSAGE else ContextSlotSourceType.CUSTOM_PROMPT,
            )
        }
        var draft by mutableStateOf(ContextConfiguration(slots = slots))
        compose.setContent {
            MaterialTheme {
                ContextSlotList(
                    modifier = Modifier.heightIn(max = 420.dp).fillMaxSize().testTag("slots"),
                    slots = draft.slots, gestureKey = "preset", canSort = enabled,
                    displayContent = { it.content }, report = { "report" },
                    onToggle = { slot, _ -> toggles.add(slot.id) },
                    onEdit = { edits.add(it.id) },
                    onDrop = { id, target ->
                        moves.add(id to target)
                        draft = draft.moveSlot(id, target)
                    },
                ) { item { Text("Header", Modifier.testTag("heading")) } }
            }
        }
    }

    @Test
    fun releaseMovesOnceCancelRestoresAndTapsKeepTheirActions() {
        show()
        card("0").performTouchInput { click() }
        compose.onNodeWithTag("context.switch.0").performTouchInput { click() }
        card("0").performTouchInput { longClick() }
        val start = centerOf("0")
        val end = centerOf("1")
        list.performTouchInput {
            down(start)
            advanceEventTime(hold)
            moveTo(end)
            cancel()
        }
        compose.runOnIdle {
            assertTrue(moves.isEmpty())
            assertEquals(listOf("0"), edits)
            assertEquals(listOf("0"), toggles)
        }
        list.performTouchInput {
            down(start)
            advanceEventTime(hold)
            moveTo(end)
            up()
        }
        compose.runOnIdle {
            assertEquals(listOf("0" to "1"), moves)
            assertEquals(listOf("0"), edits)
            assertEquals(listOf("0"), toggles)
        }
        assertTrue(centerOf("1").y < centerOf("0").y)
    }

    @Test
    fun reversingBeforeReleaseDoesNotEditAndDraggingUpCommitsOnce() {
        show()
        val top = centerOf("0")
        val second = centerOf("1")
        list.performTouchInput {
            down(second)
            advanceEventTime(hold)
            moveTo(top)
            moveTo(second)
            up()
        }
        compose.runOnIdle { assertTrue(moves.isEmpty()) }
        list.performTouchInput {
            down(second)
            advanceEventTime(hold)
            moveTo(top)
            up()
        }
        compose.runOnIdle { assertEquals(listOf("1" to "0"), moves) }
        assertTrue(centerOf("1").y < centerOf("0").y)
    }

    @Test
    fun disabledReorderingNeverChangesTheDraft() {
        show(enabled = false)
        val top = centerOf("0")
        val second = centerOf("1")
        list.performTouchInput {
            down(top)
            advanceEventTime(hold)
            moveTo(second)
            up()
        }
        compose.runOnIdle { assertTrue(moves.isEmpty()) }
    }

    @Test
    fun headingLockedCardAndSwitchDoNotBeginSorting() {
        show(locked = true)
        val distance = centerOf("1").y - centerOf("0").y
        for (tag in listOf("context.switch.0", "heading", "context.slot.1")) {
            compose.onNodeWithTag(tag).performTouchInput {
                down(center)
                advanceEventTime(hold)
                moveBy(Offset(0f, if (tag == "context.slot.1") -distance else distance))
                up()
            }
        }
        compose.runOnIdle { assertTrue(moves.isEmpty()) }
    }

    @Test
    fun movingToTheEdgeScrollsWithoutWritingUntilRelease() {
        show()
        val start = centerOf("0")
        val bottom = list.fetchSemanticsNode().boundsInRoot.height - 4f
        compose.mainClock.autoAdvance = false
        try {
            list.performTouchInput {
                down(start)
                advanceEventTime(hold)
                moveTo(Offset(start.x, bottom))
            }
            compose.mainClock.advanceTimeBy(1300)
            compose.runOnIdle { assertTrue(moves.isEmpty()) }
            list.performTouchInput { up() }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.runOnIdle {
            assertEquals("0", moves.single().first)
            assertTrue(moves.single().second.toInt() >= 3)
            assertTrue(edits.isEmpty())
        }
    }
}
