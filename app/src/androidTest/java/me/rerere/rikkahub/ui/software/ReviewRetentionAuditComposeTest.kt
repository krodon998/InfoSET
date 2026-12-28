package me.rerere.rikkahub.ui.software

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.rerere.rikkahub.data.repository.ReviewProgress
import me.rerere.rikkahub.ui.pages.assistant.detail.ReviewRetentionAuditCard
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewRetentionAuditComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compactEntryDisclosesBlockedCountWithoutOriginalTextAndUsesArchiveCallback() {
        val progress = ReviewProgress("fixture", "galaxy", 1, emptyList(), 0, 0,
            fullReview = true, retainedReasons = mapOf("private-fixture-id" to "local_guard"),
            unverifiableOriginals = 2)
        var opened = 0
        compose.setContent {
            InfosetVisualTheme(night = true) {
                ReviewRetentionAuditCard(progress, onOpenAtomArchive = { opened++ })
            }
        }
        compose.onNodeWithTag("review-retention-toggle").assertIsDisplayed().performClick()
        compose.onNodeWithText("保留与未执行").assertIsDisplayed()
        compose.onNodeWithText("本机未执行（校验拦截或无实际变化）").assertIsDisplayed()
        compose.onNodeWithText("2 颗缺少可核对的原话，保持原样").assertIsDisplayed()
        compose.onNodeWithText("private-fixture-id", substring = true).assertDoesNotExist()
        compose.onNodeWithText("原子档案").performClick()
        compose.runOnIdle { assertEquals(1, opened) }
        compose.onNodeWithTag("review-retention-audit").assertDoesNotExist()
    }
}
