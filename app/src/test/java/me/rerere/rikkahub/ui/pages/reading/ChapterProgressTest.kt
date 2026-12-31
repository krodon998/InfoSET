package me.rerere.rikkahub.ui.pages.reading

import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterProgressTest {
    @Test
    fun openingALongSingleChapterIsNotCompletion() {
        assertEquals(0f, chapterProgress(0, 1, 0, 1800), 0f)
        assertEquals(.3f, chapterProgress(0, 1, 540, 1800), .0001f)
        assertEquals(1f, chapterProgress(0, 1, 1800, 1800), 0f)
    }

    @Test
    fun partialAndFullyVisibleChaptersShareTheSameScale() {
        assertEquals(.375f, chapterProgress(1, 4, 75, 150), .0001f)
        assertEquals(.5f, chapterProgress(1, 4, 0, 0), 0f)
        assertEquals(.5f, chapterProgress(2, 4, 0, 100), 0f)
    }

    @Test
    fun clampWhenDocumentChanges() {
        assertEquals(0f, chapterProgress(0, 0, 0, 0), 0f)
        assertEquals(1f, chapterProgress(2, 2, 90, 25), 0f)
    }
}
