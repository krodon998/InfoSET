package me.rerere.rikkahub.ui.pages.reading

import org.junit.Assert.*
import org.junit.Test

class ReaderAnchorTest {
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
