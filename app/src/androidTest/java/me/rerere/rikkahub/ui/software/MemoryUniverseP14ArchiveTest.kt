package me.rerere.rikkahub.ui.software

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveControls
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveFilter
import org.junit.Rule
import org.junit.Test

class MemoryUniverseP14ArchiveTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun capture() {
        val shots = P14Capture(compose)
        val model = P14Fixture.archive()
        val day = P14Window(night = false)
        val large = P14Window(width = 390, height = 844, scale = 1.6f)
        val largest = day.copy(scale = 2f, reduced = true, lowGpu = true)
        val list = "memory.archive.list"
        shots.show(day) { P14Archive(model) }
        shots.frame("P14-archive-day", list)
        compose.onNodeWithTag("memory.archive.more").performScrollTo().performClick()
        for (filter in ArchiveFilter.entries.filterNot { it == ArchiveFilter.ALL }) {
            val tag = "memory.archive.filter/${filter.name.lowercase()}"
            val node = compose.onNodeWithTag(tag)
            node.performScrollTo().performClick()
            node.assertIsSelected()
            val target = when (filter) {
                ArchiveFilter.REVIEW_GALAXIES -> "memory.archive.review/review"
                ArchiveFilter.ARCHIVED_GALAXIES -> "memory.archive.archived/seed"
                ArchiveFilter.HISTORY -> "memory.archive.atom/a31"
                ArchiveFilter.HAS_PROPOSAL -> "memory.archive.galaxy/g0"
                ArchiveFilter.DRIFTING -> "memory.archive.atom/a16"
                else -> tag
            }
            shots.frame("P14-filter-${filter.name.lowercase().replace('_', '-')}", target)
        }
        compose.onNodeWithTag("memory.archive.filter/review_galaxies").performScrollTo().performClick()
        compose.onNodeWithTag("memory.archive.review/review").performClick()
        shots.frame("P14-review", "memory.review.screen")
        val choose = "memory.review.merge"
        val merge = "memory.review.merge.target/g0"
        compose.onNodeWithTag(merge).assertDoesNotExist()
        compose.reveal(choose)
        compose.onNodeWithTag(choose).assertIsDisplayed().performClick()
        compose.reveal(merge)
        compose.onNodeWithTag(merge).performClick()
        compose.reveal("memory.review.merge.confirm")
        shots.frame("P14-review-confirm", "memory.review.merge.confirm")

        shots.show(large) { P14Archive(model) }
        shots.frame("P14-archive-night", list)
        compose.onNodeWithTag("memory.archive.search.open").performClick()
        val search = compose.onNodeWithTag("memory.archive.search")
        search.performTextReplacement("雨后")
        shots.frame("P14-archive-hits", "memory.archive.atom/a0")
        search.performTextReplacement("从未记载")
        shots.frame("P14-archive-miss", "memory.archive.search")
        shots.show(largest) { P14Archive(model) }
        shots.frame("P14-archive-200", list)
        shots.show(day.copy(scale = 1.6f)) { P14Archive(model) }
        shots.frame("P14-archive-160", list)
        shots.show(day) {
            P14Archive(model, ArchiveControls(selectedAtomIds = setOf("a0", "a7")))
        }
        shots.frame("P14-archive-selection", "memory.archive.selection.markdown.notice")
        compose.onNodeWithTag("memory.archive.selection.exit").performClick()
        compose.onNodeWithTag("memory.archive.selection.bar").assertDoesNotExist()

        val first = model.atoms.first()
        val actions = "memory.atom.detail.actions"
        shots.show { P14Detail(model, first) }
        shots.frame("P14-detail-night", "memory.atom.details/a0")
        val why = "memory.atom.why-here.inspector"
        compose.onNodeWithTag(why).performScrollTo().assertIsDisplayed()
        shots.frame("P14-why", why)
        val toggle = "memory.atom.provenance.toggle"
        compose.onNodeWithTag(toggle).performScrollTo().performClick()
        compose.onNodeWithTag(why).assertDoesNotExist()
        shots.frame("P14-why-folded", toggle)
        shots.show(day) { P14Detail(model, first) }
        shots.frame("P14-detail-day", actions)
        shots.show(large) { P14Detail(model, model.atoms.single { it.id == "a7" }) }
        shots.frame("P14-detail-markdown", actions)
        val long = first.copy(statement = "雨落在河面，灯还亮着。".repeat(1000).take(10000))
        shots.show(largest) { P14Detail(model, long) }
        shots.frame("P14-detail-long", actions, "chars=${long.statement.length}")
        val end = "memory.atom.detail.end"
        compose.onNodeWithTag(end).performScrollTo()
        shots.frame("P14-detail-end", end)
        compose.onNodeWithTag(actions).assertIsDisplayed()
    }
}
