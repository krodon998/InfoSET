package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LabelLayoutTest {
    @Test
    fun placedLabelsDoNotOverlapBlockedRectsOrEachOther() {
        val blocked = listOf(LabelRect(90f, 90f, 130f, 130f))
        val labels =
            LabelLayout.layout(
                candidates =
                    listOf(
                        LabelCandidate("a", 110f, 110f, 60f, 24f, priority = 2),
                        LabelCandidate("b", 125f, 112f, 60f, 24f, priority = 1),
                        LabelCandidate("c", 140f, 114f, 60f, 24f),
                    ),
                bounds = LabelRect(0f, 0f, 320f, 240f),
                blocked = blocked,
                gap = 8f,
            )

        labels.forEach { label ->
            assertTrue(label.rect.inside(LabelRect(0f, 0f, 320f, 240f)))
            blocked.forEach { assertFalse(label.rect.intersects(it)) }
        }
        labels.indices.forEach { i ->
            for (j in i + 1 until labels.size) {
                assertFalse(labels[i].rect.intersects(labels[j].rect))
            }
        }
    }

    @Test
    fun layoutIsDeterministicAndIdleGateWaits150ms() {
        val input =
            listOf(
                LabelCandidate("b", 150f, 120f, 70f, 28f),
                LabelCandidate("a", 80f, 90f, 70f, 28f),
            )
        val bounds = LabelRect(0f, 0f, 300f, 220f)
        val first = LabelLayout.layout(input, bounds, emptyList(), 8f)
        val second = LabelLayout.layout(input, bounds, emptyList(), 8f)

        assertEquals(first, second)
        assertFalse(LabelLayout.labelsVisible(moving = true, idleForMs = 500L))
        assertFalse(LabelLayout.labelsVisible(moving = false, idleForMs = 149L))
        assertTrue(LabelLayout.labelsVisible(moving = false, idleForMs = 150L))
    }
}
