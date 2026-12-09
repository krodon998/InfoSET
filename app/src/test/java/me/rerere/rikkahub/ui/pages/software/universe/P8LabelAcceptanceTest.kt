package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class P8LabelAcceptanceTest {
    @Test
    fun u10_360dpTwelveGalaxiesAndThreeHundredDriftingHitRectsNeverOverlapVisibleLabels() {
        val candidates =
            (0 until 12).map { index ->
                LabelCandidate(
                    id = "g-" + index.toString().padStart(2, '0'),
                    anchorX = 30f + (index % 4) * 82f,
                    anchorY = 44f + (index / 4) * 96f,
                    width = 76f,
                    height = 24f,
                    priority = 12 - index,
                )
            }
        val blocked =
            (0 until 300).map { index ->
                val x = 8f + ((index * 37) % 344)
                val y = 340f + ((index * 19) % 280)
                LabelRect(x, y, x + 4f, y + 4f)
            }
        val bounds = LabelRect(4f, 24f, 356f, 636f)

        val first =
            LabelLayout.layout(
                candidates = candidates,
                bounds = bounds,
                blocked = blocked,
                gap = 8f,
                maxLeaderDistance = 72f,
            )
        val second =
            LabelLayout.layout(
                candidates = candidates,
                bounds = bounds,
                blocked = blocked,
                gap = 8f,
                maxLeaderDistance = 72f,
            )

        assertEquals(first, second)
        first.forEach { label ->
            assertTrue(label.rect.inside(bounds))
            blocked.forEach { rect -> assertFalse(label.rect.intersects(rect)) }
        }
        first.indices.forEach { left ->
            for (right in left + 1 until first.size) {
                assertFalse(first[left].rect.intersects(first[right].rect))
            }
        }
    }

    @Test
    fun twoHundredPercentFontDropsLeaderAndMeta() {
        val normal = overviewLabelPresentation(1f)
        val large = overviewLabelPresentation(2f)

        assertTrue(normal.showLeaderLines)
        assertTrue(normal.showMeta)
        assertFalse(large.showLeaderLines)
        assertFalse(large.showMeta)
    }
}
