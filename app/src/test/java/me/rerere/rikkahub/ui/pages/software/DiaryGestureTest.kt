package me.rerere.rikkahub.ui.pages.software

import me.rerere.rikkahub.data.vault.DiaryOwner.AIRE
import me.rerere.rikkahub.data.vault.DiaryOwner.YIN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiaryGestureTest {
    @Test
    fun coverOpensOnlyInTheDirectionOfTravel() {
        assertEquals(AIRE, diaryDestination(null, .28f, 0f))
        assertEquals(YIN, diaryDestination(null, -.28f, 0f))
        assertNull(diaryDestination(null, .035f, 0f))
        assertNull(diaryDestination(null, -.035f, .1f))
    }

    @Test
    fun quickPullReturnsToZipperWithoutCrossingIntoTheOtherDiary() {
        assertNull(diaryDestination(AIRE, .94f, -1.8f))
        assertNull(diaryDestination(YIN, -.94f, 1.8f))
        assertNull(diaryDestination(AIRE, 0f, -40f))
        assertNull(diaryDestination(YIN, 0f, 40f))
    }

    @Test
    fun shortReversedAndCancelledGesturesKeepTheirOrigin() {
        assertEquals(AIRE, diaryDestination(AIRE, .95f, 0f))
        assertEquals(YIN, diaryDestination(YIN, -.95f, 0f))
        assertEquals(AIRE, diaryDestination(AIRE, Float.NaN, -5f))
        assertEquals(YIN, diaryDestination(YIN, -.72f, -2.2f))
        assertNull(diaryDestination(null, Float.NaN, 9f))
    }
}
