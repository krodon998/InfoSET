package me.rerere.rikkahub.ui.software

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import me.rerere.rikkahub.data.model.PromptInjection
import me.rerere.rikkahub.ui.components.ai.ModeInjectionsContent
import org.junit.Rule
import org.junit.Test

class ModeInjectionSelectionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun globalSwitchGatesTheSavedSelection() {
        val mode = PromptInjection.ModeInjection(name = "Learning Mode", enabled = false)
        val rule = mutableStateOf(mode)
        val selected = mutableStateOf(setOf(mode.id))
        compose.setContent {
            ModeInjectionsContent(
                modeInjections = listOf(rule.value),
                selectedIds = selected.value,
                onToggle = { id, on ->
                    selected.value = if (on) selected.value + id else selected.value - id
                },
            )
        }

        val row = compose.onNodeWithText(mode.name)
        row.assertIsNotEnabled().assertIsOff()
        compose.runOnIdle { rule.value = mode.copy(enabled = true) }
        row.assertIsEnabled().assertIsOn()
        row.performClick().assertIsOff()
        compose.runOnIdle { rule.value = mode }
        row.assertIsNotEnabled().assertIsOff()
        compose.runOnIdle { rule.value = mode.copy(enabled = true) }
        row.assertIsEnabled().assertIsOff()
    }
}
