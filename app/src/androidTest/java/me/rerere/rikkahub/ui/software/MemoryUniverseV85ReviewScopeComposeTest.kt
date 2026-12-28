package me.rerere.rikkahub.ui.software

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyReviewPage
import me.rerere.rikkahub.data.repository.StarReview
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyReviewMode
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyReviewScopePicker
import me.rerere.rikkahub.ui.pages.assistant.detail.WholeLibraryReviewConfirmation
import me.rerere.rikkahub.ui.pages.assistant.detail.GroupReviewEvidence
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyPageFrame
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MemoryUniverseV85ReviewScopeComposeTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(name: String, dialog: Boolean = false) {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "v85-review-frames")
        check(dir.exists() || dir.mkdirs())
        val node = if (dialog) compose.onNode(isDialog()) else compose.onRoot()
        File(dir, "$name.png").outputStream().use {
            check(node.captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun modesDiscloseWholeLibraryAndRequireConfirmation() {
        val started = mutableListOf<GalaxyReviewMode>()
        compose.setContent {
            var mode by remember { mutableStateOf(GalaxyReviewMode.INCREMENTAL) }
            var confirm by remember { mutableStateOf(false) }
            InfosetVisualTheme(night = true) {
                GalaxyPageFrame("天文笔记", {}) {
                    GalaxyReviewScopePicker(mode, true) { mode = it }
                    TextButton({ if (mode.whole) confirm = true else started += mode }) { Text("更新") }
                }
                if (confirm) WholeLibraryReviewConfirmation({ confirm = false }, {
                    confirm = false
                    started += mode
                })
            }
        }
        compose.onNodeWithTag("memory.review.scope/INCREMENTAL").assertIsSelected()
        compose.onNodeWithTag("memory.review.scope/FULL_GALAXY").performClick().assertIsSelected()
        compose.onNodeWithText("更新").performClick()
        assertEquals(listOf(GalaxyReviewMode.FULL_GALAXY), started)
        compose.onNodeWithTag("memory.review.scope/FULL_LIBRARY").performClick().assertIsSelected()
        capture("InfoSET-V85-review-scope")
        compose.onNodeWithText("更新").performClick()
        compose.onNodeWithText("整库全量复核？").assertIsDisplayed()
        assertEquals(1, started.size)
        capture("InfoSET-V85-whole-library-confirmation", dialog = true)
        compose.onNodeWithText("取消").performClick()
        assertEquals(1, started.size)
        compose.onNodeWithText("更新").performClick()
        compose.onNodeWithTag("memory.review.scope.confirm").performClick()
        assertEquals(listOf(GalaxyReviewMode.FULL_GALAXY, GalaxyReviewMode.FULL_LIBRARY), started)
    }

    @Test fun productionReviewPageDisclosesScopeBeforeAnyWholeLibraryWork() {
        // Use a unique synthetic local coordinator, so reading the real page cannot
        // load or start the person's review. Cancel before any model/tool request.
        val assistant = Assistant(name = "V85 UI fixture", enableMemory = true,
            atomizationModelEnabled = true, useGlobalMemory = false)
        val owner = assistant.id.toString()
        val source = MemoryGalaxy(id = "v85-scope-$owner", memoryId = owner, name = "天文笔记",
            description = null, colorKey = null, createdByActorId = "fixture",
            createdAt = 1L, updatedAt = 1L, atomIds = emptySet(), revision = 1)
        compose.setContent {
            InfosetVisualTheme(night = true) {
                GalaxyReviewPage(source, listOf(source), assistant, "", false, {}, {}, {})
            }
        }
        compose.waitUntil(8_000) {
            compose.onAllNodes(hasTestTag("memory.review.scope/FULL_LIBRARY") and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("memory.review.scope/FULL_LIBRARY").performClick().assertIsSelected()
        compose.onNodeWithTag("memory.review.page").assertIsDisplayed()
        capture("InfoSET-V85-production-review-scope")
        compose.onNodeWithText("更新").performClick()
        compose.onNodeWithTag("memory.review.scope.confirm").assertIsDisplayed()
        capture("InfoSET-V85-production-whole-disclosure", dialog = true)
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("memory.review.scope.confirm").assertDoesNotExist()
    }

    @Test fun evidencePanelIncludesEveryDonorBeforeGroupConfirmation() {
        fun atom(id: String, statement: String) = MemoryAtom(id, "test:v85",
            statement, occurredAt = 1000L, sourceKind = "chat", sourceRef = id,
            createdAt = 1000L, updatedAt = 1000L)
        val anchor = atom("one", "使用圆形天球仪绘制星图。")
        val donors = listOf(atom("two", "在星图上记录观测日期。"), atom("three", "将观测笔记放入书架。"))
        val proposal = StarReview(atom = anchor, merge = donors.first(), donors = donors.drop(1),
            mergeSummary = "以圆形天球仪绘制星图，记录观测日期，并将笔记收入书架。", mergeKind = "theme")
        compose.setContent {
            InfosetVisualTheme(night = true) {
                Column(Modifier.fillMaxSize()) { GroupReviewEvidence(proposal) }
            }
        }
        compose.onNodeWithText("保留 3 条原文与来源").assertIsDisplayed()
        (listOf(anchor) + donors).forEach { atom ->
            compose.onNodeWithTag("memory.review.group.atom/" + atom.id).assertIsDisplayed()
        }
        capture("InfoSET-V85-group-evidence")
    }
}
