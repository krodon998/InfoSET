package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.ai.tools.ArchivePreviewBudget
import org.junit.Assert.*
import org.junit.Test

class ArchivePreviewBudgetTest {
    @Test fun allowanceIsSharedAcrossResults() {
        val budget = ArchivePreviewBudget(6_000)
        repeat(12) { budget.take("文".repeat(10_000), 0, 640) }
        assertEquals(0, budget.remaining)
        assertEquals("", budget.take("unread", 0, 100).text)
    }

    @Test fun reassemblesExactOriginalWithoutBreakingUnicode() {
        val raw = "一😀二😀三"
        val reconstructed = StringBuilder()
        var next: Int? = 0
        var count = 0
        while (next != null) {
            val page = ArchivePreviewBudget(3).take(raw, next, 3)
            reconstructed.append(page.text)
            next = page.nextOffset
            assertTrue(++count < 10)
        }
        assertEquals(raw, reconstructed.toString())
        assertEquals("😀", ArchivePreviewBudget(2).take(raw, 2, 2).text)
    }
}
