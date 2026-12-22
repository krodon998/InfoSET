package me.rerere.rikkahub.ui.pages.software

import me.rerere.rikkahub.data.vault.DiaryOwner.AIRE
import me.rerere.rikkahub.data.vault.DiaryOwner.YIN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiaryGestureTest {
    @Test fun bothDiaryPanelsStayTiedToTheSameZipperThroughoutThePull() {
        assertEquals(diaryDrape(0f), diaryDrape(Float.NaN))
        assertEquals(.5f, diaryDrape(0f).seamX, .0001f)
        for (i in 1..100) {
            val left = diaryDrape(i / 100f)
            val right = diaryDrape(-i / 100f)
            assertEquals(left.seamX, .97f + left.shift, .0001f)
            assertEquals(right.seamX, .03f + right.shift, .0001f)
            assertEquals(1f, left.seamX + right.seamX, .0001f)
            assertEquals(left.dates, right.dates, .0001f)
            assertEquals(left.leaves, right.leaves, .0001f)
            org.junit.Assert.assertTrue(left.closed >= diaryDrape((i - 1) / 100f).closed)
        }
        assertEquals(1f, diaryDrape(1f).closed, 0f)
        assertEquals(1f, diaryDrape(-1f).leaves, 0f)
        assertEquals(0f, diaryDrape(1f).dates, 0f)
    }

    @Test
    fun localLiftFollowsVerticalPullAndStopsAtDateBoundaries() {
        assertEquals(1, diaryLeafStep(1f, -24f, 8f, false, true))
        assertEquals(-1, diaryLeafStep(-1f, 24f, 8f, true, false))
        assertEquals(0, diaryLeafStep(1f, -24f, 8f, true, false))
        assertEquals(0, diaryLeafStep(1f, 24f, 8f, false, true))
        assertEquals(0, diaryLeafStep(26f, 12f, 8f, true, true))
        assertEquals(0, diaryLeafStep(1f, 6f, 8f, true, true))
        assertEquals(0, diaryLeafStep(0f, Float.NaN, 8f, true, true))
    }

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
