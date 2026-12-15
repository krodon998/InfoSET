package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import me.rerere.rikkahub.ui.pages.software.visual.DayPalette
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import org.junit.Assert.*
import org.junit.Test

class TimelineCompassTest {
    @Test
    fun followsTheLiveChatIncludingPureBlackAndDaytimeRestoration() {
        assertSame(DayPalette, jumpPalette(false, Color.White))
        assertSame(NightPalette, jumpPalette(true, Color.White))
        assertSame(NightPalette, jumpPalette(false, Color.Black))
        assertSame(NightPalette, jumpPalette(true, NightPalette.base))
        assertSame(DayPalette, jumpPalette(false, DayPalette.base))
    }

    @Test
    fun fourButtonVariantKeepsReadableCustomSurfacesAndRejectsLowContrastOnes() {
        for (p in listOf(DayPalette, NightPalette)) {
            assertEquals(p.base.copy(alpha = p.jumpTint), p.jumpButton(p.base))
            for (surface in listOf(Color.Black, Color.Gray, Color.White)) {
                val button = p.jumpButton(surface)
                for (background in listOf(Color.Black, Color.White)) {
                    val a = p.ink.luminance()
                    val b = button.compositeOver(background).luminance()
                    assertTrue((maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 4.5f)
                }
            }
        }
    }

    @Test
    fun bothChevronStatesStayLegibleEvenOverOppositeColorMessages() {
        for (p in listOf(DayPalette, NightPalette)) {
            // Bounds of the existing hairlineGlass gradient.
            val top = if (p.night) Color(0xFF16203A) else Color.White
            val foot = if (p.night) Color(0xFF0B1124) else Color(0xFFF2F5FC)
            val rail = listOf(top.copy(alpha = p.jumpTint + .08f), foot.copy(alpha = p.jumpTint))
            for (back in listOf(Color.Black, Color.White)) {
                for (color in rail) {
                    for (enabled in listOf(true, false)) {
                        val arrow = p.jumpArrow(enabled)
                        val circle = arrow.copy(alpha = if (enabled) .075f else .035f)
                        val glass = circle.compositeOver(color.compositeOver(back))
                        val a = arrow.compositeOver(glass).luminance()
                        val b = glass.luminance()
                        val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
                        assertTrue(
                            "night=${p.night} enabled=$enabled contrast=$ratio",
                            ratio >= if (enabled) 4.5f else 3f,
                        )
                    }
                }
            }
        }
    }
}
