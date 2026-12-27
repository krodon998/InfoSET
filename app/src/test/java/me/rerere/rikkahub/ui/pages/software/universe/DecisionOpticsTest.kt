package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionOpticsTest {
    @Test fun hitsFollowProjectedPartsAndLeaveTheDiscFree() {
        val lens = DecisionOptics()
        assertFalse(lens.hit(Offset.Zero))
        lens.project(Offset(320f, 200f), Offset(290f, 340f), Offset(210f, 420f), 39f, 0f, .1f, 1f)
        assertTrue(lens.hit(Offset(320f, 200f)))
        assertTrue(lens.hit(Offset(305f, 270f)))
        assertTrue(lens.hit(Offset(250f, 380f)))
        assertFalse(lens.hit(Offset(136f, 320f)))
        lens.project(Offset(210f, 160f), Offset(170f, 310f), Offset(120f, 390f), 46f, 1.3f, -.6f, 1f)
        assertFalse(lens.hit(Offset(305f, 270f)))
        assertTrue(lens.hit(Offset(210f, 160f)))
    }
}
