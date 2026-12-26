package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import me.rerere.rikkahub.data.ai.ContextPreset
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ContextPresetGestureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun longPressKeepsSelectionAndDeletionRequiresConfirmation() {
        var first by mutableStateOf(ContextPreset("first", "同名", emptyList()))
        val second = ContextPreset("second", "同名", emptyList())
        var selected by mutableStateOf(second.id)
        var exported = ""
        var deleted = ""
        compose.setContent {
            CompositionLocalProvider(LocalSoftwareSurface provides false) {
                MaterialTheme {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        for (preset in listOf(first, second)) {
                            ContextPresetChip(
                                preset, preset.id == selected, true, 1,
                                onSelect = { selected = preset.id },
                                onRename = { first = preset.copy(name = it) },
                                onExport = { exported = preset.id },
                                onDelete = { deleted = preset.id },
                            )
                        }
                    }
                }
            }
        }
        val tag = "context.preset.first"
        fun open() { compose.onNodeWithTag(tag).performTouchInput { longClick() } }
        open()
        compose.onNodeWithTag("$tag.export").performClick()
        compose.runOnIdle {
            assertEquals("first", exported)
            assertEquals("second", selected)
        }
        open()
        compose.onNodeWithTag("$tag.rename").performClick()
        compose.onNodeWithTag("$tag.name").performTextReplacement("   ")
        compose.onNodeWithTag("$tag.confirmRename").assertIsNotEnabled()
        compose.onNodeWithTag("$tag.name").performTextReplacement("  夜读  ")
        compose.onNodeWithTag("$tag.confirmRename").performClick()
        compose.runOnIdle {
            assertEquals("夜读", first.name)
            assertEquals("second", selected)
        }
        compose.onNodeWithTag(tag).performTouchInput { click() }
        compose.onNodeWithTag(tag).assertIsSelected()
        open()
        compose.onNodeWithTag("$tag.delete").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals("", deleted) }
        open()
        compose.onNodeWithTag("$tag.delete").performClick()
        compose.onNodeWithTag("$tag.confirmDelete").performClick()
        compose.runOnIdle { assertEquals("first", deleted) }
    }
}
