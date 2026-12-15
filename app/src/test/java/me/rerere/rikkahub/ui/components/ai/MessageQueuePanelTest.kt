package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import me.rerere.rikkahub.ui.pages.software.visual.DayPalette
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageQueuePanelTest {
    @Test
    fun queueFollowsComposerEvenWithDaytimeSoftwareDefaults() {
        assertSame(NightPalette, QueueGlass(true, DayPalette.base).palette)
        assertSame(NightPalette, QueueGlass(false, NightPalette.base).palette)
        assertSame(NightPalette, QueueGlass(false, Color.Black).palette)
        assertSame(DayPalette, QueueGlass(false, DayPalette.base).palette)
    }

    @Test
    fun countPreviewNoticeAndActionsStayLegibleOnBothEndsOfGlass() {
        for (night in listOf(false, true)) {
            val glass = QueueGlass(night, Color.White)
            val top = if (night) Color(0xFF16203A) else Color.White
            val foot = if (night) Color(0xFF0B1124) else Color(0xFFF2F5FC)
            for (tint in listOf(top.copy(alpha = glass.tint + .08f), foot.copy(alpha = glass.tint))) {
                for (wallpaper in listOf(Color.White, Color.Black)) {
                    val surface = tint.compositeOver(wallpaper)
                    for (foreground in listOf(glass.body, glass.label, glass.action, glass.disabled)) {
                        val a = foreground.compositeOver(surface).luminance()
                        val b = surface.luminance()
                        val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
                        assertTrue(
                            "night=$night foreground=$foreground ratio=$ratio",
                            ratio >= if (foreground == glass.disabled) 3f else 4.5f,
                        )
                    }
                }
            }
        }
    }
}
