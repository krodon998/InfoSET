package me.rerere.rikkahub.ui.components.ui

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.*

class SetGlassActionTest {
    @get:Rule val compose = createComposeRule()
    private val glyph = ImageVector.Builder("test", 24.dp, 24.dp, 24f, 24f).build()

    @Test fun holdDoesNotToggleAndTapFlipsOnlyOnce() {
        var checked by mutableStateOf(false)
        var holds = 0
        compose.setContent {
            SetGlassAction(glyph, "记忆", checked = checked, holdLabel = "范围", hold = { holds++ }) {
                checked = !checked
            }
        }
        val button = compose.onNodeWithText("记忆")
        button.assertIsOff().performTouchInput { longClick() }
        button.assertIsOff()
        compose.runOnIdle { Assert.assertEquals(1, holds) }
        button.performClick().assertIsOn()
        button.performClick().assertIsOff()
    }

    @Test fun scrollingAcrossActionsCancelsTheTouch() {
        var taps = 0
        var holds = 0
        compose.setContent {
            Column(Modifier.height(150.dp).verticalScroll(rememberScrollState())) {
                repeat(8) { i ->
                    SetGlassAction(glyph, "条目$i", hold = { holds++ }) { taps++ }
                }
            }
        }
        compose.onNodeWithText("条目1").performTouchInput { swipeUp() }
        compose.runOnIdle {
            Assert.assertEquals(0, taps)
            Assert.assertEquals(0, holds)
        }
    }

    @Test fun disabledActionsNeverDispatch() {
        var fired = false
        compose.setContent { SetGlassAction(glyph, "决策", enabled = false) { fired = true } }
        compose.onNodeWithText("决策").assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { Assert.assertFalse(fired) }
    }
}
