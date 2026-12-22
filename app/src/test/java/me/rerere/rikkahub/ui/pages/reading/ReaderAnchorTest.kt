package me.rerere.rikkahub.ui.pages.reading

import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import me.rerere.rikkahub.data.db.entity.ReadingSeriesEntity
import org.junit.Assert.*
import org.junit.Test

class ReaderAnchorTest {
    private fun chapter(id: String, series: String? = "novel:acceptance") = ReadingItemEntity(
        readingItemId = id, sourceObjectId = "object:$id", sourceRef = "source:$id",
        documentVersion = 1, title = "章节 $id", author = "Aire", sourceKind = "markdown",
        sourcePath = "$id.md", seriesId = series, createdAt = 1L, updatedAt = 1L,
    )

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
