package me.rerere.rikkahub.ui.software

import me.rerere.rikkahub.ui.pages.software.visual.MomentUi
import me.rerere.rikkahub.ui.pages.software.visual.homeItemKeys
import org.junit.Assert.assertEquals
import org.junit.Test

import me.rerere.rikkahub.ui.pages.software.inHomePreview

class MomentScrollAnchorTest {
    @Test
    fun previewIncludesOnlyThreeCalendarDaysWithKnownPublicationTimes() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val today = java.time.LocalDate.of(2026, 12, 20)
        fun midnight(offset: Long) = today.plusDays(offset).atStartOfDay(zone).toInstant().toEpochMilli()
        fun visible(time: Long?) = inHomePreview(time, midnight(-2), midnight(1))
        assertEquals(false, visible(null))
        assertEquals(false, visible(midnight(-2) - 1))
        assertEquals(true, visible(midnight(-2)))
        assertEquals(true, visible(midnight(-1)))
        assertEquals(true, visible(midnight(1) - 1))
        assertEquals(false, visible(midnight(1)))
    }

    @Test
    fun standaloneTimelineRestoresTheSamePostWithoutCountingTheHomeHub() {
        val post = MomentUi("source", "fixture", false, 0L, "body", 0)
        val home = homeItemKeys(listOf(post), emptyList())
        val moments = homeItemKeys(listOf(post), emptyList(), momentsOnly = true)
        assertEquals(4, home.indexOf("post:source"))
        assertEquals(3, moments.indexOf("post:source"))
        assertEquals(listOf("home", "composer", "empty"), homeItemKeys(emptyList(), emptyList(), momentsOnly = true))
    }
}
