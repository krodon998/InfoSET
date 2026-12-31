package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.rikkahub.RouteActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Capture the actual user's habitation route; no model or remote room is needed. */
@RunWith(AndroidJUnit4::class)
class DotPreviewHabitatJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun landOnFloorsAndSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun open(matcher: SemanticsMatcher) {
            compose.waitUntil(25_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(matcher).performClick()
        }
        fun await(matcher: SemanticsMatcher) {
            compose.waitUntil(25_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        }
        fun frame(name: String) {
            compose.mainClock.advanceTimeBy(1400L)
            compose.waitForIdle()
            compose.awaitUniverseFrame()
            SystemClock.sleep(750)
            val expected = when (name) {
                "01-atelier" -> hasTestTag("habitat.desk.open")
                "01-desk", "01-desk-orbit" -> hasTestTag("habitat.desk.scene")
                "02-collection" -> hasTestTag("software.habitat.collection")
                "03-machine" -> hasTestTag("software.habitat.runtime")
                else -> null
            }
            expected?.let { compose.onNode(it).assertIsDisplayed() }
            if (name == "01-atelier") {
                compose.onNodeWithText("Atelier").assertIsDisplayed()
                compose.onNodeWithTag("software.timeline").assertDoesNotExist()
            }
            captureJourneyWindow("dot-habitat-$name.png")
        }
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            open(hasText("打开 Infoset 软件"))
            open(hasTestTag("software.axis.core"))
            val floors = hasTestTag("software.habitat.floors")
            await(floors)
            await(hasText("Atelier"))
            await(hasTestTag("habitat.desk.open"))
            compose.waitUntil(25_000) { compose.onAllNodes(hasTestTag("software.timeline")).fetchSemanticsNodes().isEmpty() }
            frame("01-atelier")
            if (!atlasBefore) {
                open(hasTestTag("habitat.desk.open"))
                val scene = hasTestTag("habitat.desk.scene")
                await(scene)
                frame("01-desk")
                compose.onNode(scene).performTouchInput { swipeLeft() }
                frame("01-desk-orbit")
                open(hasText("回到栖所"))
                await(floors)
            }
            val list = compose.onNode(floors)
            list.performTouchInput { swipeUp() }
            list.performScrollToKey("collection")
            await(hasTestTag("software.habitat.collection"))
            frame("02-collection")
            list.performTouchInput { swipeUp() }
            list.performScrollToKey("machine")
            await(hasTestTag("software.habitat.runtime"))
            frame("03-machine")
            list.performScrollToKey("head")
            open(hasContentDescription("栖所设置"))
            if (atlasBefore) await(hasText("允许栖所内部提醒")) else {
                await(hasText("房间显示偏好"))
                frame("04-folders")
                open(hasText("通知") and hasClickAction())
                await(hasText("允许栖所内部提醒"))
            }
            frame("04-settings")
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            if (!atlasBefore) {
                await(hasText("房间显示偏好"))
                activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            }
            await(floors)
        }
    }
}
