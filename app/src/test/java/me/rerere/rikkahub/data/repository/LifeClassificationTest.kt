package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class LifeClassificationTest {
    @Test fun metadataOverridesDirectoryAndNovelDoesNotBecomeAMoment() {
        val chapter = classifyLife("卷名/第十二章.md", "# 第十二章", null)
        assertEquals("reading", chapter.target)
        assertEquals(12, chapter.order)
        assertEquals("卷名", chapter.series)
        assertEquals("reading", classifyLife("此刻动态/a.md", "---\nkind: novel\n---\n# book", null).target)
        assertEquals(UNCLASSIFIED, classifyLife("a/2026-01-02.md", "not a post", null).target)
        assertEquals(UNCLASSIFIED, classifyLife("作品/b.md", "unavailable", "unhandled").target)
    }

    @Test fun lockedLetterIsIdentifiedAfterMoveAndDatesAreNotInterchanged() {
        val text = "# title\n> 写于：2026-01-02\n> 开启日：2027-01-02\n> 作者：fixture\n\nbody"
        val letter = classifyLife("a.md", text, null)
        assertEquals("mailbox", letter.target)
        assertEquals("fixture", letter.author)
        assertTrue(requireNotNull(letter.written) < requireNotNull(letter.unlock))
        assertEquals(letter, classifyLife("moved/b.md", text, null))
        assertEquals(DELAYED, classifyLife("later/a.md", text, "delayed_box").target)
    }
}
