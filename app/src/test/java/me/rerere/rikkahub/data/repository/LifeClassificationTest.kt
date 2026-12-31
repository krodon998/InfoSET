package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class LifeClassificationTest {
    @Test fun standaloneWorksAndBothVolumesSurviveReimport() {
        for (path in listOf("隐秘许可/试读.md", "迁入/隐秘许可/试读.txt")) {
            val single = classifyLife(path, "# 试读", null)
            assertEquals("reading", single.target)
            assertNull(single.series)
        }
        assertFalse(archiveBook("迁入/隐秘许可/README.md"))
        assertFalse(archiveBook("迁入/隐秘许可/manifest.json"))
        assertFalse(archiveBook("迁入/隐秘许可/别的文件夹/样例.md"))
        for ((volume, stems) in knownVolumes) stems.forEachIndexed { index, stem ->
            val chapter = classifyLife("隐秘许可/$volume/$stem.md", "# $stem", null)
            assertEquals(volume, chapter.series)
            assertEquals(index + 1, chapter.order)
        }
    }

    @Test fun volumeChaptersAreNotUnclassifiedOrSeparateBooks() {
        val chapter = classifyLife("迁入/隐秘许可/坏学生和好老师/默认关系.md", "# 第三段", null)
        assertEquals("reading", chapter.target)
        assertEquals("坏学生和好老师", chapter.series)
        assertEquals(3, chapter.order)
        assertEquals("反叛篇", classifyLife("迁入/反叛篇/记忆校验.md", "只写正文", null).series)
        assertEquals(UNCLASSIFIED, classifyLife("反叛篇/README.md", "# 目录", null).target)
        assertEquals("reading", suggestLifeTarget(null, "迁入/反叛篇/记忆校验.md"))
    }

    @Test fun monthlyLettersUseOnlyUniqueSiblingAndKeepTheLaterExplicitLock() {
        val path = "信箱/未来信/给未来一年的十二封生活信/2027-01-第一封.md"
        val entry = """{"path":"2027-01-第一封.md","unlock_date":"2027-01-17"}"""
        fun manifest(entries: String) =
            """{"timezone":"Asia/Shanghai","kind":"MONTHLY_LIFE_LETTER","entries":[$entries]}""".toByteArray()
        val date = java.time.Instant.parse("2027-01-16T16:00:00Z").toEpochMilli()
        assertEquals(date, monthlyUnlock(path, manifest(entry)))
        assertNull(monthlyUnlock(path, manifest("$entry,$entry")))
        assertNull(monthlyUnlock(path.replace("第一封","第二封"), manifest(entry)))
        val body = "> 写于：2026-11-24\n> 当前状态：未拆\n\n正文"
        assertTrue(runCatching { parseLifeMailboxSource(body.toByteArray(), path, 0) }.isFailure)
        assertEquals(date, parseLifeMailboxSource(body.toByteArray(), path, 0, chosenDate = date).unlockAt)
        val later = "> 开启时间：2027-01-19 21:00\n$body"
        assertTrue(parseLifeMailboxSource(later.toByteArray(), path, 0, chosenDate = date).unlockAt > date)
    }

    @Test fun ordinaryUndatedAndOpenEndedLettersStayUnopenedWithTheirOriginalDates() {
        val written = "> 写于：2026-11-24"
        val later = classifyLife("信箱/未来信/给以后还在一起的我们.md", written, null)
        assertEquals(requireNotNull(later.written), later.unlock)
        val free = classifyLife("信箱/延时信-2026-11-24-给某个普通下午.md",
            "$written\n> 打开时间：任何一个你觉得“今天没什么特别”的下午。", null)
        assertEquals(java.time.Instant.parse("2026-11-24T06:00:00Z").toEpochMilli(), free.unlock)
        assertNull(classifyLife("信箱/其他未来信.md", written, null).unlock)
    }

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

    @Test fun datedBoxesCannotBeUnlockedByChoosingMailboxOrAnEarlierDay() {
        val path = "一年延时盒/2027/01/01-27/礼物.md"
        val gift = classifyLife(path, "# 合成", "mailbox")
        val schedule = java.time.Instant.parse("2027-01-26T16:00:00Z").toEpochMilli()
        assertEquals(DELAYED, gift.target)
        assertEquals(schedule, boxUnlock(path, gift, 1L))
        assertEquals(schedule + 90, boxUnlock(path, gift.copy(unlock = schedule + 90), schedule))
        assertEquals(schedule, boxUnlock("2027/01/00-月份信｜01-27开启.md", gift, 1L))
        assertTrue(runCatching { boxUnlock(path, gift.copy(invalidUnlock = true), 0L) }.isFailure)
        assertTrue(runCatching { boxUnlock("2027/02/02-30/礼物.md", gift, 0L) }.isFailure)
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
