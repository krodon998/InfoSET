package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class LifeClassificationTest {
    @Test fun leafAndMetadataSurviveFolderChangesAndBodyCannotRoute() {
        assertEquals("note", classifyLife("抽奖/小纸条.md", "# 标题", null).target)
        assertEquals("adult_random", classifyLife("抽奖/欲望碎片/01.md", "# 标题", null).target)
        assertEquals("reward", classifyLife("其他/1.md", "# 小奖励", null).target)
        assertEquals("reading", classifyLife("抽奖/a.md", "kind: novel", null).target)
        assertEquals(DELAYED, classifyLife("x/2027/02/02-15/礼物.md", "# 合成", null).target)
        assertEquals(DELAYED, classifyLife("x/2027/02/00-月份信｜02-01开启.md", "# 合成", null).target)
        assertEquals(UNCLASSIFIED, classifyLife("x/a.md", "合成正文提到了纸条、抽奖和礼物", null).target)
    }

    @Test fun metadataOverridesDirectoryAndNovelDoesNotBecomeAMoment() {
        val chapter = classifyLife("卷名/第十二章.md", "# 第十二章", null)
        assertEquals("reading", chapter.target)
        assertEquals(12, chapter.order)
        assertEquals("卷名", chapter.series)
        assertEquals("reading", classifyLife("此刻动态/a.md", "---\nkind: novel\n---\n# book", null).target)
        assertEquals(UNCLASSIFIED, classifyLife("a/2026-01-02.md", "not a post", null).target)
        assertEquals(UNCLASSIFIED, classifyLife("作品/b.md", "unavailable", "unhandled").target)
    }

    @Test fun plainMetadataSurvivesMovesButDialogueDoesNotDeclareAType() {
        val body = "kind: markdown\ntype: letter\n作者：fixture\nwritten_at: 2026-01-01\nunlock_at: 2027-01-01\n\nbody"
        val letter = classifyLife("relocated/1.txt", body, null)
        assertEquals("mailbox", letter.target)
        assertTrue(requireNotNull(letter.written) < requireNotNull(letter.unlock))
        assertEquals(UNCLASSIFIED, classifyLife("2.txt", "dialogue\n$body", null).target)
        assertEquals(42, classifyLife("3.md", "series_title: fixture\nchapter_order: 42", null).order)
    }

    @Test fun failedFileCannotTurnAnIncompleteBatchIntoAValidScan() {
        val limit = 16L * 1024 * 1024
        assertNull(lifeReadIssue(1, limit - 1, true))
        assertNotNull(lifeReadIssue(0, 1, false))
        assertNotNull(lifeReadIssue(0, limit + 1, true))
        assertNotNull(lifeReadIssue(limit, 1, true))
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

    @Test fun preciseUnlockSurvivesOffsetsAndAmbiguousTimesDoNotOpenEarly() {
        fun letter(open: String) = classifyLife("letter.md",
            "# fixture\n> 当前状态：待拆信\n> 写于：2026-12-15 凌晨\n> 开启时间：$open", "letter")
        val stamp = java.time.Instant.parse("2027-02-03T09:42:00Z").toEpochMilli()
        assertEquals(stamp, letter("2027-02-03 17:42").unlock)
        assertEquals(stamp, letter("2027-02-03T09:42:00Z").unlock)
        assertEquals(stamp, letter("2027-02-03T17:42:00+08:00").unlock)
        assertEquals(stamp, letter((stamp / 1000).toString()).unlock)
        assertTrue(letter("2027-02-03 晚上").invalidUnlock)
        assertNull(letter("2027-02-03 28:15").unlock)
        val pending = classifyLife("letter.md", "> 写于：2026-12-15 凌晨\n> 当前状态：待拆信", "letter")
        assertNotNull(pending.written)
        assertEquals(pending.written, pending.unlock)
    }
}
