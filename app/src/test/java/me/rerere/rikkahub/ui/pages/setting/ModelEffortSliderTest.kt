package me.rerere.rikkahub.ui.pages.setting

import me.rerere.ai.core.ReasoningLevel
import me.rerere.rikkahub.data.datastore.EffortRange
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelEffortSliderTest {
    @Test fun coincidentHandlesAreFixed() {
        assertEquals(EffortRange(ReasoningLevel.HIGH, ReasoningLevel.HIGH), effortRangeFromPositions(3f, 3f))
    }

    @Test fun separateHandlesRepresentRangeWithoutAutomaticStop() {
        assertEquals(EffortRange(ReasoningLevel.OFF, ReasoningLevel.MAX), effortRangeFromPositions(0f, 5f))
        assertEquals(EffortRange(ReasoningLevel.LOW, ReasoningLevel.XHIGH), effortRangeFromPositions(1f, 4f))
        assertEquals(EffortRange(ReasoningLevel.MEDIUM, ReasoningLevel.HIGH), effortRangeFromPositions(3f, 2f))
    }
}
