package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.TextField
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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertTextEquals
import me.rerere.rikkahub.ui.software.captureJourneyWindow
import me.rerere.rikkahub.service.CompressionSignal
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
    fun quietCommitDocksOnlyAtVisibleBoundaryWithoutMovingDraftOrStreamingTail() {
        val signal = CompressionSignal()
        val field = GravityField()
        var show by mutableStateOf(false)
        var display by mutableStateOf(true)
        var current by mutableStateOf("persisted-boundary")
        var draft by mutableStateOf("")
        var next by mutableStateOf("压缩后我又发的原话")
        var tailY = Float.NaN
        compose.mainClock.autoAdvance = false
        compose.setContent {
            if (display) MaterialTheme {
                CompressionTimeline(field, false, PaddingValues(0.dp), null, 480, .95f,
                    window = { CompressionWindow(4, -1, intArrayOf()) }, busy = false,
                    backgroundLandings = signal.backgroundLandings,
                    onDismiss = {}, onConfirm = { _, _ -> fail("no request") }) {
                    Column {
                        Text("这是被压缩旧段的最后一条")
                        if (show) CheckpointMarker(current, "打开摘要", onMultiSelect = {}) { Text("存档摘要") }
                        else Spacer(Modifier.height(48.dp))
                        Text(next, Modifier.testTag("new-tail").onGloballyPositioned { tailY = it.positionInRoot().y })
                        TextField(draft, { draft = it }, Modifier.testTag("draft"))
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(80)
        compose.onNodeWithTag("draft").performTextInput("正在写")
        compose.runOnIdle { show = true }
        compose.mainClock.advanceTimeBy(64)
        val y = compose.runOnIdle { tailY.also { assertTrue(it.isFinite()) } }
        compose.runOnIdle { signal.checkpointCommitted(current, background = true) }
        compose.mainClock.advanceTimeBy(144)
        compose.onNodeWithTag("chat.checkpoint.docking.persisted-boundary").assertExists()
        captureJourneyWindow("dot-checkpoint-v1252-flight.png")
        compose.runOnIdle { assertNull(field.well); next += "，继续生成" }
        compose.onNodeWithTag("draft").performTextInput("下一句")
        compose.mainClock.advanceTimeBy(850)
        compose.onNodeWithTag("chat.checkpoint.docking.persisted-boundary").assertDoesNotExist()
        compose.onNodeWithTag("new-tail").assertTextEquals("压缩后我又发的原话，继续生成")
        compose.runOnIdle { assertEquals(y, tailY, .5f); assertEquals("正在写下一句", draft) }
        captureJourneyWindow("dot-checkpoint-v1252-landed.png")
        // An offscreen or never-laid-out checkpoint must not animate later when scrolled into view.
        compose.runOnIdle { signal.checkpointCommitted("offscreen", background = true) }
        compose.mainClock.advanceTimeBy(650)
        compose.runOnIdle { current = "offscreen" }
        compose.mainClock.advanceTimeBy(64)
        compose.onNodeWithTag("chat.checkpoint.marker.offscreen").assertExists()
        compose.onNodeWithTag("chat.checkpoint.docking.offscreen").assertDoesNotExist()
        compose.runOnIdle { display = false }
        compose.mainClock.advanceTimeBy(64)
        compose.runOnIdle { signal.checkpointCommitted("offscreen", background = true); display = true }
        compose.mainClock.advanceTimeBy(64)
        compose.onNodeWithTag("chat.checkpoint.docking.offscreen").assertDoesNotExist()
    }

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
