package me.rerere.rikkahub.ui.pages.memory

import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.model.MemoryAccessMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryRecallInspectorComposeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun simulationShowsNoStatisticsNoticeAndHidesFeedback() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            MaterialExpressiveTheme {
                RecallInspectionResult(
                    selected = RecallInspection(
                        traceId = "simulation:test",
                        query = "fixture cue",
                        createdAt = 1L,
                        tokenBudget = 4_000,
                        injectedContent = "fixture memory",
                        injectedTokens = 4,
                        destination = "RECALL_INSPECTOR",
                        mode = MemoryAccessMode.SIMULATION,
                        feedback = null,
                        candidates = emptyList(),
                    ),
                    onFeedback = {},
                )
            }
        }

        compose.onNodeWithText(
            context.getString(R.string.memory_recall_simulation_notice)
        ).assertIsDisplayed()
        assertTrue(
            compose.onAllNodes(
                hasText(context.getString(R.string.memory_recall_helpful))
            ).fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            compose.onAllNodes(
                hasText(context.getString(R.string.memory_recall_not_helpful))
            ).fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun legacyInspectorTraceIsMarkedAndRemainsInspectable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val trace = MemoryRecallTraceEntity(
            id = "legacy-inspector",
            memoryId = "memory",
            query = "legacy cue",
            createdAt = 1L,
            tokenBudget = 400,
            injectedContent = "old result",
            injectedTokens = 3,
            destination = "RECALL_INSPECTOR",
            mode = MemoryAccessMode.ACTIVE_RECALL.name,
        )
        var inspectedId: String? = null

        compose.setContent {
            MaterialExpressiveTheme {
                RecallRecentTraces(
                    recent = listOf(trace),
                    onInspect = { inspectedId = it.id },
                )
            }
        }

        compose.onNodeWithText(
            context.getString(R.string.memory_recall_legacy_inspector_notice)
        ).assertIsDisplayed()
        compose.onNode(
            hasClickAction() and hasAnyDescendant(hasText("legacy cue")),
            useUnmergedTree = true,
        ).performClick()
        compose.runOnIdle {
            assertEquals(trace.id, inspectedId)
        }
    }
}
