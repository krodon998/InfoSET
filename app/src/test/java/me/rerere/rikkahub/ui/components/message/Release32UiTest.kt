package me.rerere.rikkahub.ui.components.message

import me.rerere.rikkahub.ui.components.ai.glassOrigin
import me.rerere.rikkahub.ui.components.ai.cursorAnchor
import me.rerere.rikkahub.ui.components.ai.wantsCursorGlass
import org.junit.Assert.*
import org.junit.Test

class Release32UiTest {
    @Test fun lensTracksTheCaretUntilTheWindowEdgeAndYieldsToOtherGestures() {
        assertEquals(104, glassOrigin(160, 112, 320, 6))
        assertEquals(6, glassOrigin(2, 112, 320, 6))
        assertEquals(202, glassOrigin(317, 112, 320, 6))
        assertEquals(0, glassOrigin(30, 112, 90, 6))
        assertTrue(wantsCursorGlass(22f, 6f, 8f, 110, 500))
        assertTrue(wantsCursorGlass(-22f, 6f, 8f, 110, 500))
        assertFalse(wantsCursorGlass(4f, 1f, 8f, 110, 500))
        assertFalse(wantsCursorGlass(13f, 16f, 8f, 110, 500))
        assertFalse(wantsCursorGlass(22f, 6f, 8f, 500, 500))
    }

    @Test fun draggingASelectedRangeKeepsTheFarEndpoint() {
        assertEquals(9, cursorAnchor(2, 9, 3))
        assertEquals(2, cursorAnchor(2, 9, 8))
        assertEquals(9, cursorAnchor(9, 2, 2))
        assertNull(cursorAnchor(2, 9, 10))
        assertNull(cursorAnchor(3, 3, 3))
    }

    @Test fun onlyFramedMarkdownLosesTheOuterSurface() {
        assertTrue(hasFramedMarkdown("```text\nexample\n```"))
        assertTrue(hasFramedMarkdown("intro\nA | B\n:---|---:\n1|2"))
        assertFalse(hasFramedMarkdown("A | B"))
        assertFalse(hasFramedMarkdown("inline `code`"))
        assertFalse(hasFramedMarkdown("plain text\n---"))
    }
}
