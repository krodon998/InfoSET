package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.data.ai.MemoryConsolidationRun
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.assistant.detail.AtomTagEditor
import me.rerere.rikkahub.ui.pages.assistant.detail.OrganizationPanel
import me.rerere.rikkahub.ui.pages.assistant.detail.OrganizationSwitches
import me.rerere.rikkahub.ui.pages.memory.resultText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryOrganizationJourneyTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun collapsedGroupsAndInlineTagsPreserveAtomIdentity() {
        val atom = MemoryAtom("a", "library", "微光", createdAt = 1L, updatedAt = 2L)
        var selected by mutableStateOf<OrganizationPanel?>(null)
        var saved by mutableStateOf(atom)
        val run = MemoryConsolidationRun("library", 1L, false, changedAtomIds = listOf("a", "b"))
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(run.resultText())
                    OrganizationSwitches(selected) { selected = it }
                    if (selected == OrganizationPanel.TAGS) {
                        AtomTagEditor(listOf(saved), "window") { saved = it }
                    }
                }
            }
        }
        compose.onNodeWithText("2 条原子", substring = true).assertExists()
        val tags = compose.onNodeWithTag("memory.organize.tags")
        val galaxies = compose.onNodeWithTag("memory.organize.galaxies")
        val input = compose.onNodeWithTag("memory.tags.input")
        compose.onNodeWithTag("memory.tags.search").assertDoesNotExist()
        tags.performClick()
        compose.onNodeWithText("微光").performClick()
        input.performTextReplacement("#星, 月亮，星")
        compose.onNodeWithTag("memory.tags.save").performClick()
        compose.runOnIdle { assertEquals(atom.copy(tags = listOf("星", "月亮")), saved) }
        input.assertDoesNotExist()
        galaxies.performClick()
        compose.onNodeWithTag("memory.tags.search").assertDoesNotExist()
        compose.runOnIdle { assertEquals(OrganizationPanel.GALAXIES, selected) }
        galaxies.performClick()
        compose.runOnIdle { assertEquals(null, selected) }
    }
}
