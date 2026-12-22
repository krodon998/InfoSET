package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import me.rerere.rikkahub.data.vault.DiaryEntry
import me.rerere.rikkahub.data.vault.DiaryOwner
import me.rerere.rikkahub.data.vault.DiaryVisibility
import me.rerere.rikkahub.data.vault.newDiary
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiaryLeavesTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun twoPagesOnTheSameDayHaveTheirOwnHitTargetsAndOneDate() {
        val pages = listOf(DiaryVisibility.PRIVATE, DiaryVisibility.SHARED).map { visibility ->
            DiaryEntry(newDiary(DiaryOwner.AIRE, visibility, "body-$visibility", emptyList(), emptyList(),
                created = 1_798_000_000_000L, day = "2026-12-22")).view(DiaryOwner.YIN, 1_798_000_300_000L)
        }
        val opened = mutableListOf<UUID>()
        compose.setContent {
            InfosetVisualTheme(night = false) {
                HangingDays(pages, DiaryOwner.AIRE, rememberLazyListState(), null, true, {}) { opened.add(it) }
            }
        }
        compose.onNodeWithText("2026 · 12 · 22").assertIsDisplayed()
        compose.onNodeWithText("body-PRIVATE").assertDoesNotExist()

        for (page in pages) {
            val card = compose.onNodeWithTag("diary.leaf." + page.id)
            card.performScrollTo().assertIsDisplayed()
            if (page.visibility == DiaryVisibility.SHARED) compose.onNodeWithText("body-SHARED").assertIsDisplayed()
            card.performClick()
        }
        compose.runOnIdle { assertEquals(pages.map { it.id }, opened) }
    }

    @Test
    fun sameDayPullMovesFocusWithoutOpeningEitherPage() {
        val pages = List(2) { index ->
            DiaryEntry(newDiary(DiaryOwner.YIN, DiaryVisibility.SHARED, "entry-$index", emptyList(), emptyList(),
                created = 1_798_000_000_000L - index, day = "2026-12-22")).view(DiaryOwner.YIN, 1_798_000_300_000L)
        }
        var opened = false
        compose.setContent {
            InfosetVisualTheme(night = false) {
                HangingDays(pages, DiaryOwner.YIN, rememberLazyListState(), null, false, {}) { opened = true }
            }
        }
        val first = compose.onNodeWithTag("diary.leaf." + pages.first().id)
        val second = compose.onNodeWithTag("diary.leaf." + pages.last().id)
        first.performTouchInput { swipeUp() }
        second.assertIsSelected().performTouchInput { swipeDown() }
        first.assertIsSelected()
        compose.runOnIdle { assertEquals(false, opened) }
    }
}
