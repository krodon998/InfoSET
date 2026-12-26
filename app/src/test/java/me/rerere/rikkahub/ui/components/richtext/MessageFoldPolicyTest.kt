package me.rerere.rikkahub.ui.components.richtext

import org.junit.Assert.*
import org.junit.Test

class MessageFoldPolicyTest {
    @Test fun shortNumberedListingsAndDataBlocksAreCollapsible() {
        val five = (1..5).joinToString("\n") { "line $it" }
        assertFalse(five.needsTextFold())
        for (label in listOf("text", "JSON", "")) assertTrue(foldListing(five, label, false, false))
        assertTrue(foldListing("x=1", "python", true, false))
        assertFalse(foldListing("  ", "json", true, false))
    }
    @Test fun exportAndBriefRenderedDiagramsRemainVisible() {
        assertFalse(foldListing("长".repeat(540), "json", true, true))
        assertFalse(foldListing("graph TD", "mermaid", true, false))
        assertTrue(foldListing("长".repeat(540), "python", false, false))
    }
    @Test fun proseHasItsOwnThresholdAndUnicodeSafePreview() {
        assertFalse("a".repeat(480).needsTextFold())
        assertTrue("a".repeat(481).needsTextFold())
        assertTrue((1..11).joinToString("\n").needsTextFold())
        assertEquals("a".repeat(179) + "…", ("a".repeat(179) + "🌙").foldPreview())
    }
}
