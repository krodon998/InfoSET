package me.rerere.rikkahub.ui.software

import me.rerere.rikkahub.ui.pages.software.visual.MomentUi
import me.rerere.rikkahub.ui.pages.software.visual.homeItemKeys
import org.junit.Assert.assertEquals
import org.junit.Test

class MomentScrollAnchorTest {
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
