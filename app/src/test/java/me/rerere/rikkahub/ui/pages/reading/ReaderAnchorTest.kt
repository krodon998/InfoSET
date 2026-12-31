package me.rerere.rikkahub.ui.pages.reading

import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import me.rerere.rikkahub.data.db.entity.ReadingSeriesEntity
import me.rerere.rikkahub.data.repository.ReadingSection
import me.rerere.rikkahub.data.repository.matchReadingMetadata
import me.rerere.rikkahub.data.repository.matchReadingText
import me.rerere.rikkahub.data.repository.readingShelfCards
import me.rerere.rikkahub.data.repository.shelfBookKeys
import me.rerere.rikkahub.data.repository.shelfKey
import me.rerere.rikkahub.data.repository.removedBookChapters
import me.rerere.rikkahub.data.repository.selectedReadingItems
import org.junit.Assert.*
import org.junit.Test

class ReaderAnchorTest {
    private fun chapter(id: String, series: String? = "novel:acceptance") = ReadingItemEntity(
        readingItemId = id, sourceObjectId = "object:$id", sourceRef = "source:$id",
        documentVersion = 1, title = "章节 $id", author = "Aire", sourceKind = "markdown",
        sourcePath = "$id.md", seriesId = series, createdAt = 1L, updatedAt = 1L,
    )

    @Test
    fun restoreBookIncludesFilteredChaptersButNeverExpandsMixedOrMissingSelection() {
        val rows = listOf(chapter("a"), chapter("b"), chapter("still-visible"),
            chapter("other", "another"), chapter("single", null), chapter("blank", "  "))
        val trash = setOf("a", "b", "other", "single", "blank")
        assertEquals(listOf("a", "b"), removedBookChapters(listOf("b"), rows, trash))
        for (selection in listOf(emptyList(), listOf("single"), listOf("blank"), listOf("a", "other"),
            listOf("a", "single"), listOf("a", "missing"), listOf("a", "still-visible"))) {
            assertTrue(removedBookChapters(selection, rows, trash).isEmpty())
        }
    }

    @Test
    fun cardsCollapseTheSameSeriesOnShelfAndDuringSearch() {
        val names = mapOf(
            "novel:acceptance" to "书架章节衔接验收",
            "aire-memory:bad-student-good-teacher" to "坏学生和好老师（师生篇）",
            "aire-memory:rebellion" to "反叛篇",
        )
        val rows = names.keys.flatMap { id ->
            listOf(
                chapter("$id-b", id).copy(title = "第二章", seriesOrder = 1),
                chapter("$id-a", id).copy(title = "第一章", seriesOrder = 0, favorite = true),
            )
        }
        assertEquals(names.values.toList(), readingShelfCards(rows, names).map { it.title })
        for ((key, title) in names) {
            val matches = rows.filter { it.matchReadingMetadata(title, names[it.seriesId]) != null }
            assertEquals(2, matches.size)
            val cover = readingShelfCards(matches, names).single()
            assertEquals(title, cover.title)
            assertEquals("$key-a", cover.readingItemId)
            assertTrue(cover.favorite)
            val latest = matches.first().copy(lastOpenedAt = 99, author = null, documentVersion = 2)
            val updated = readingShelfCards(listOf(matches.last(), latest), names).single()
            assertEquals("$key-b", updated.readingItemId)
            assertEquals("Aire", updated.author)
            assertEquals(2, updated.documentVersion)
            assertEquals("第一章", matches.last().title)
        }
    }

    @Test
    fun appendedChapterRetainsBookGroupFavoriteAndOriginalAuthor() {
        val original = chapter("original").copy(seriesOrder = 0, author = null, favorite = true, lastOpenedAt = 10)
        val added = chapter("added").copy(seriesOrder = 1, author = "New author", createdAt = 2)
        val rows = listOf(original, added)
        val keys = shelfBookKeys(rows, setOf(original.readingItemId))
        assertTrue(rows.all { it.shelfKey in keys })
        assertEquals(emptyList<ReadingItemEntity>(), rows.filter { it.shelfKey !in keys })
        val card = readingShelfCards(rows, emptyMap()).single()
        assertEquals(original.readingItemId, card.readingItemId)
        assertTrue(card.favorite)
        val matched = readingShelfCards(listOf(added), emptyMap(), rows).single()
        assertEquals(added.readingItemId, matched.readingItemId)
        assertTrue(matched.favorite)
        assertNull(matched.author)
        assertFalse(added.favorite)
    }

    @Test
    fun blankIdsAndNamespaceCollisionsLeaveSinglesSeparate() {
        val loose = listOf(chapter("one", ""), chapter("two", "  "), chapter("novel:acceptance", null))
        val rows = loose + chapter("a") + chapter("b")
        val cards = readingShelfCards(rows, mapOf("novel:acceptance" to "连载"))
        assertEquals(4, cards.size)
        assertEquals(loose, cards.take(3))
        assertEquals(listOf("one"), selectedReadingItems(listOf("one"), cards, rows, emptySet()))
        assertEquals(listOf("novel:acceptance"), selectedReadingItems(listOf("novel:acceptance"), cards, rows, emptySet()))
        assertEquals(listOf("a", "b"), selectedReadingItems(listOf("a"), cards, rows, emptySet()))
        assertEquals(listOf("a"), selectedReadingItems(listOf("a"), cards, rows, setOf("b")))
    }

    @Test
    fun matchingOneChapterKeepsItsIdAndNeverCopiesTheBookTitleIntoTheChapter() {
        val book = "novel:acceptance"
        val rows = listOf(chapter("a").copy(lastOpenedAt = 99), chapter("b").copy(title = "潮水来信"))
        val names = mapOf(book to "潮汐")
        val matches = rows.mapNotNull { it.matchReadingMetadata("来信", names[book]) }
        val card = readingShelfCards(matches.map { it.item }, names).single()
        assertEquals("b", card.readingItemId)
        assertEquals("潮汐", card.title)
        assertEquals("潮水来信", matches.single().item.title)
        assertEquals("潮汐", matches.single().seriesTitle)
        assertNull(rows.last().matchReadingMetadata("潮汐", "改名后"))
        assertNotNull(rows.last().matchReadingMetadata("改名后", "改名后"))
        assertNull(rows.first().matchReadingMetadata(" ", names[book]))
    }

    @Test
    fun textHitKeepsUtf16OffsetAndWholeEmojiAcrossExcerptBoundaries() {
        val row = chapter("a").copy(documentVersion = 2)
        val prefix = "İ🌙" + "海".repeat(47)
        val text = prefix + "MiXeD" + "风".repeat(79) + "🌙末尾"
        val section = ReadingSection("s7", "第二节", text, 7)
        val hit = requireNotNull(section.matchReadingText(row, "mixed", "潮汐"))
        assertEquals("s7", hit.sectionId)
        assertEquals(prefix.length, hit.anchorOffset)
        assertEquals(2, hit.item.documentVersion)
        assertEquals(text.substring(1, text.length - 2), hit.excerpt)
        assertEquals(0, section.matchReadingText(row, "第二节", "潮汐")?.anchorOffset)
        assertNull(section.matchReadingText(row, "已替换的旧文", "潮汐"))
    }

    @Test
    fun chapterEdgesFollowTheCurrentOrderAndNeverWrap() {
        val a = chapter("a")
        val b = chapter("b")
        assertNull(listOf(a).neighborOf("a", 1))
        assertEquals(b, listOf(a, b).neighborOf("a", 1))
        assertEquals(a, listOf(a, b).neighborOf("b", -1))
        assertEquals(a, listOf(b, a).neighborOf("b", 1))
        assertNull(listOf(a, b).neighborOf("a", -1))
        assertNull(listOf(a, b).neighborOf("b", 1))
        assertNull(listOf(a).neighborOf("removed", 1))
        assertNull(listOf(a, b.copy(seriesId = "different")).neighborOf("a", 1))
    }

    @Test
    fun detailFollowsTheLastReadChapterAndRetainsTheSeriesTitle() {
        val titles = mapOf(
            "novel:acceptance" to "书架章节衔接验收",
            "aire-memory:bad-student-good-teacher" to "坏学生和好老师（师生篇）",
            "aire-memory:rebellion" to "反叛篇",
        )
        for ((series, title) in titles) {
            val books = listOf(ReadingSeriesEntity(series, title, "Aire", createdAt = 1L, updatedAt = 2L))
            val a = chapter("a", series)
            val b = chapter("b", series).copy(documentVersion = 2, favorite = true)
            val rows = listOf(a, b, chapter("other", null))
            val expected = b.copy(title = title)
            assertEquals(expected, resolveShelfDetail("a", series, listOf(b), rows, emptySet(), books))
            assertEquals(expected, resolveShelfDetail("a", series, emptyList(), rows, setOf("a"), books))
            assertNull(resolveShelfDetail("a", series, emptyList(), rows, setOf("a", "b"), books))
            assertEquals("章节 b", b.title)
        }
    }

    @Test
    fun standaloneDocumentsNeverBecomeOneAnotherOnReturn() {
        for (series in listOf(null, "", " ")) {
            val first = chapter("a", series)
            val second = chapter("b", series)
            val rows = listOf(first, second)
            assertNull(rows.neighborOf("a", 1))
            assertEquals(first, resolveShelfDetail("a", series, listOf(second), rows, emptySet(), emptyList()))
            assertNull(resolveShelfDetail("a", series, rows, rows, setOf("a"), emptyList()))
        }
    }

    @Test
    fun identicalSentencesUseTheirExactSourceRange() {
        val source = "窗台上还亮着一盏纸灯。\n窗台上还亮着一盏纸灯。"
        val a = ReaderLeaf(0, 0, source.length).sentence(source, 1)!!
        val b = ReaderLeaf(0, 0, source.length).sentence(source, source.length - 4)!!
        assertEquals(source.substring(a.start, a.end), source.substring(b.start, b.end))
        assertNotEquals(a, b)
        assertFalse(b.covers(1, b.start))
        assertFalse(b.covers(0, a.start))
    }

    @Test
    fun reflowKeepsSectionAndOffsetAcrossPageCountChange() {
        val a = listOf(ReaderLeaf(0, 0, 110), ReaderLeaf(1, 0, 200), ReaderLeaf(1, 200, 350))
        val b =
            listOf(
                ReaderLeaf(0, 0, 110),
                ReaderLeaf(1, 0, 90),
                ReaderLeaf(1, 90, 180),
                ReaderLeaf(1, 180, 270),
                ReaderLeaf(1, 270, 350),
            )
        assertEquals(1, a.locate(1, 179))
        assertEquals(2, b.locate(1, 179))
        assertEquals(3, b.locate(1, 180))
        assertEquals(4, b.locate(1, 350))
        assertEquals(0, b.locate(0, 350))
    }

    @Test
    fun reversedDragKeepsSurrogatePairsAndPageBoundaries() {
        val source = "一二🌍五六"
        val page = ReaderLeaf(0, 1, 5)
        assertEquals(ReaderRange(0, 2, 4), page.boundary(source, 3, 3))
        assertEquals(ReaderRange(0, 1, 5), page.boundary(source, 50, -1))
    }

    @Test
    fun firstPageOfLongChapterNeverStoresCompletion() {
        assertEquals(0f, ReaderLeaf(0, 0, 300).fraction(1, 3000, false), .001f)
        assertEquals(.5f, ReaderLeaf(0, 1500, 1800).fraction(1, 3000, false), .001f)
        assertEquals(1f, ReaderLeaf(0, 2700, 3000).fraction(1, 3000, true), .001f)
    }
}
