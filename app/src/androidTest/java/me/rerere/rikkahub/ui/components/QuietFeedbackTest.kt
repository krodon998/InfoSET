package me.rerere.rikkahub.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import kotlin.time.Duration
import me.rerere.ui.toast.QuietLoading
import me.rerere.ui.toast.ToastType
import me.rerere.ui.toast.Toaster
import me.rerere.ui.toast.ToasterState
import me.rerere.ui.toast.rememberToasterState
import org.junit.Rule
import org.junit.Test

class QuietFeedbackTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun swipeAndTapDismissOnlyTheTarget() {
        lateinit var state: ToasterState
        compose.setContent {
            state = rememberToasterState()
            Toaster(state)
        }
        compose.runOnIdle {
            state.show("Failure", ToastType.Error, Duration.INFINITE)
            repeat(6) { state.show("Success", ToastType.Success, Duration.INFINITE) }
        }
        compose.onNodeWithText("Success").assertIsDisplayed().performTouchInput { swipeRight() }
        compose.waitForIdle()
        compose.onNodeWithText("Success").assertDoesNotExist()
        compose.onNodeWithText("Failure").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Failure").assertDoesNotExist()
    }

    @Test
    fun indicatorAvoidsFlashingOnShortReads() {
        var busy by mutableStateOf(true)
        compose.mainClock.autoAdvance = false
        compose.setContent { if (busy) QuietLoading("Reading") }
        compose.mainClock.advanceTimeBy(96)
        compose.onNodeWithContentDescription("Reading").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(190)
        compose.onNodeWithContentDescription("Reading").assertIsDisplayed()
        compose.runOnIdle { busy = false }
        compose.mainClock.advanceTimeBy(48)
        compose.onNodeWithContentDescription("Reading").assertDoesNotExist()
    }
}
