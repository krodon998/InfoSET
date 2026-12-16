package me.rerere.rikkahub.ui.components.message

import org.junit.Assert.*
import org.junit.Test

class Release32UiTest {
    @Test fun onlyFramedMarkdownLosesTheOuterSurface() {
        assertTrue(hasFramedMarkdown("```text\nexample\n```"))
        assertTrue(hasFramedMarkdown("intro\nA | B\n:---|---:\n1|2"))
        assertFalse(hasFramedMarkdown("A | B"))
        assertFalse(hasFramedMarkdown("inline `code`"))
        assertFalse(hasFramedMarkdown("plain text\n---"))
    }
}
