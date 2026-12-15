package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.service.CompressionEvent
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CompressionTimelineTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun previewFollowsLoadAndCancellationRestoresThePage() {
        val field = GravityField()
        val live = CompressionWindow(12, -1, intArrayOf())
        var measured by mutableStateOf<Float?>(null)
        var event by mutableStateOf<CompressionEvent?>(null)
        var open by mutableStateOf(true)
        var quiet by mutableStateOf(false)
        var sends = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                CompressionTimeline(
                    field = field,
                    visible = open,
                    insets = PaddingValues(0.dp),
                    event = event,
                    composerWidth = with(LocalDensity.current) { 296.dp.roundToPx() },
                    usage = measured,
                    estimatedLoad = .25f,
                    window = { live },
                    busy = false,
                    reduceMotion = quiet,
                    onDismiss = { open = false },
                    onConfirm = { _, _ ->
                        sends++
                        open = false
                        event = CompressionEvent(1, setOf("first"))
                    },
                ) {
                    Text("原消息")
                }
            }
        }

        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithContentDescription("上次上下文用量 25%").assertDoesNotExist()
        val low = compose.runOnIdle { checkNotNull(field.well) }
        compose.runOnIdle { measured = .95f }
        compose.mainClock.advanceTimeBy(1600)
        compose.runOnIdle {
            val heavy = checkNotNull(field.well)
            assertTrue(heavy.weight > low.weight)
            assertTrue(heavy.at.y > low.at.y)
        }
        compose.onNodeWithTag("chat.compression.confirm").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.runOnIdle {
            assertEquals(1, sends)
            assertNotNull(field.well)
            event = CompressionEvent(1, emptySet(), false)
        }
        compose.mainClock.advanceTimeBy(700)
        compose.runOnIdle {
            assertNull(field.well)
            quiet = true
            open = true
        }
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithTag("chat.compression.inline").assertExists()
        compose.runOnIdle {
            assertNull(field.well)
            assertEquals(1, sends)
        }
    }

    @Test
    fun automaticCompressionLandsOnTheSavedMarkerAndReadingDoesNotMoveTheChat() {
        val field = GravityField()
        var event by mutableStateOf<CompressionEvent?>(null)
        var quiet by mutableStateOf(false)
        var followingY = Float.NaN
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialTheme {
                CompressionTimeline(
                    field = field,
                    visible = false,
                    insets = PaddingValues(0.dp),
                    event = event,
                    composerWidth = 500,
                    usage = .95f,
                    window = { CompressionWindow(18, -1, intArrayOf()) },
                    busy = false,
                    reduceMotion = quiet,
                    onDismiss = {},
                    onConfirm = { _, _ -> fail("No manual compression") },
                ) {
                    Column {
                        repeat(5) { Text("历史消息") }
                        if (event?.success == true) {
                            CheckpointMarker("saved", "打开摘要", onMultiSelect = {}) {
                                Text((1..90).joinToString("\n") { "摘要第${it}行" })
                            }
                        }
                        Text(
                            "下一句",
                            Modifier.testTag("following").onGloballyPositioned {
                                followingY = it.positionInRoot().y
                            },
                        )
                    }
                }
            }
        }
        compose.runOnIdle { event = CompressionEvent(1, setOf("a", "b"), automatic = true) }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("chat.compression.inline").assertDoesNotExist()
        compose.runOnIdle {
            assertNotNull(field.well)
            event = CompressionEvent(1, emptySet(), true, automatic = true, checkpointId = "saved")
        }
        compose.mainClock.advanceTimeBy(2500)
        compose.runOnIdle { assertNull(field.well) }
        // While reading, the underlying chat is intentionally absent from TalkBack.
        val y = compose.runOnIdle { followingY.also { assertTrue(it.isFinite()) } }
        repeat(2) {
            compose.onNodeWithTag("chat.checkpoint.marker.saved").performClick()
            compose.mainClock.advanceTimeBy(1000)
            compose.onNodeWithTag("chat.checkpoint.summary").performTouchInput { swipeUp() }
            compose.mainClock.advanceTimeBy(600)
            compose.runOnIdle { assertEquals(y, followingY, .5f) }
            compose.onNodeWithTag("chat.checkpoint.collapse").performClick()
            compose.mainClock.advanceTimeBy(800)
            compose.onNodeWithTag("chat.checkpoint.summary").assertDoesNotExist()
            compose.onNodeWithTag("following").assertExists()
            compose.runOnIdle { assertEquals(y, followingY, .5f) }
            compose.runOnIdle { quiet = true }
        }
    }
}
