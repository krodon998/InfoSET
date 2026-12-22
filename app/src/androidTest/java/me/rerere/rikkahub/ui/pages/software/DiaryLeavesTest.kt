package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import me.rerere.rikkahub.data.vault.DiaryEntry
import me.rerere.rikkahub.data.vault.DiaryOwner
import me.rerere.rikkahub.data.vault.DiaryPageView
import me.rerere.rikkahub.data.vault.DiaryVisibility
import me.rerere.rikkahub.data.vault.newDiary
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        val newest = compose.onNodeWithTag("diary.leaf." + pages.first().id)
        val earlier = compose.onNodeWithTag("diary.leaf." + pages.last().id)
        val date = compose.onNodeWithText("2026 · 12 · 22").fetchSemanticsNode().boundsInRoot
        assertTrue(date.bottom <= earlier.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(earlier.fetchSemanticsNode().boundsInRoot.bottom <= newest.fetchSemanticsNode().boundsInRoot.top)
        newest.performTouchInput { swipeDown() }
        earlier.assertIsSelected().performTouchInput { swipeUp() }
        newest.assertIsSelected()
        compose.runOnIdle { assertEquals(false, opened) }
    }

    private fun page(day: Int, minute: Int, owner: DiaryOwner = DiaryOwner.YIN) = DiaryEntry(
        newDiary(owner, DiaryVisibility.SHARED, "day-$day-$minute", emptyList(), emptyList(),
            created = 1_798_000_000_000L + minute * 60_000L, day = "2026-12-$day")
    ).view(DiaryOwner.YIN, 1_799_000_000_000L)

    @Test
    fun newDaysAppearBelowOldDaysEvenWhenTheJournalArrivesLate() {
        val latest = page(23, 5, DiaryOwner.AIRE)
        val yesterday = page(22, 50, DiaryOwner.AIRE)
        val history = (21 downTo 10).map { page(it, 10, DiaryOwner.AIRE) }
        var rows by mutableStateOf(emptyList<DiaryPageView>())
        lateinit var list: LazyListState
        compose.setContent {
            InfosetVisualTheme(night = true) {
                list = rememberLazyListState()
                Box(Modifier.height(510.dp).testTag("panel")) {
                    HangingDays(rows, DiaryOwner.AIRE, list, null, true, {}) {}
                }
            }
        }
        compose.onNodeWithText("Aire还没写下第一篇").assertIsDisplayed()
        compose.runOnIdle { rows = listOf(latest, yesterday) + history }
        val current = compose.onNodeWithTag("diary.leaf." + latest.id)
        val older = compose.onNodeWithTag("diary.leaf." + yesterday.id)
        current.assertIsDisplayed()
        val date = compose.onNodeWithText("2026 · 12 · 23").fetchSemanticsNode().boundsInRoot
        assertTrue(older.fetchSemanticsNode().boundsInRoot.bottom <= date.top)
        assertTrue(date.bottom <= current.fetchSemanticsNode().boundsInRoot.top)
        compose.runOnIdle {
            assertEquals(0, list.firstVisibleItemIndex)
            assertEquals(0, list.firstVisibleItemScrollOffset)
        }
        compose.onNodeWithTag("panel").performTouchInput { swipeDown() }
        compose.runOnIdle { assertTrue(list.firstVisibleItemIndex > 0) }
    }

    @Test
    fun shortDayKeepsItsLatestCardAtTheFootOfThePanel() {
        val rows = listOf(page(23, 15), page(23, 55))
        compose.setContent {
            InfosetVisualTheme(night = false) {
                Box(Modifier.height(540.dp).testTag("panel")) {
                    HangingDays(rows, DiaryOwner.YIN, rememberLazyListState(), null, true, {}) {}
                }
            }
        }
        val panel = compose.onNodeWithTag("panel").fetchSemanticsNode().boundsInRoot
        val late = compose.onNodeWithTag("diary.leaf." + rows.last().id).fetchSemanticsNode().boundsInRoot
        val early = compose.onNodeWithTag("diary.leaf." + rows.first().id).fetchSemanticsNode().boundsInRoot
        assertTrue(early.bottom <= late.top)
        assertTrue(panel.bottom - late.bottom < late.height / 2)
        assertEquals(rows.last().id, rows.maxWithOrNull(diaryChronology)?.id)
    }

    @Test
    fun explicitDateUsesTheSelectedEntryAndSearchKeepsItsOwnOrder() {
        val rows = (23 downTo 10).flatMap { listOf(page(it, 10), page(it, 40)) }
        val target = rows.first { it.day == "2026-12-16" }
        var jump by mutableStateOf<UUID?>(target.id)
        var search by mutableStateOf(false)
        val opened = mutableListOf<UUID>()
        compose.setContent {
            InfosetVisualTheme(night = false) {
                val diary = rememberLazyListState()
                val results = rememberLazyListState()
                Box(Modifier.height(430.dp)) {
                    HangingDays(rows, DiaryOwner.YIN, if (search) results else diary, jump, true,
                        { jump = null }, latestAtBottom = !search) { opened.add(it) }
                }
            }
        }
        compose.onNodeWithTag("diary.leaf." + target.id).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf(target.id), opened)
            assertEquals(null, jump)
            search = true
        }
        val first = compose.onNodeWithTag("diary.leaf." + rows.first().id)
        val second = compose.onNodeWithTag("diary.leaf." + rows[1].id)
        assertTrue(first.fetchSemanticsNode().boundsInRoot.bottom <= second.fetchSemanticsNode().boundsInRoot.top)
        compose.runOnIdle { search = false }
        compose.onNodeWithTag("diary.leaf." + target.id).assertIsDisplayed()
    }
}
