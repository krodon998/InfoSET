package me.rerere.rikkahub.ui.context

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import org.junit.Assert.assertEquals
import org.junit.Test

class QuietInteractionHapticsTest {
    @Test
    fun ordinaryTouchIsSilentButExplicitGenerationFeedbackStillWorks() {
        val received = mutableListOf<HapticFeedbackType>()
        val policy = QuietInteractionHaptics(object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                received += hapticFeedbackType
            }
        })
        listOf(
            HapticFeedbackType.LongPress,
            HapticFeedbackType.TextHandleMove,
            HapticFeedbackType.SegmentTick,
            HapticFeedbackType.GestureThresholdActivate,
            HapticFeedbackType.GestureEnd,
        ).forEach(policy::performHapticFeedback)
        assertEquals(emptyList<HapticFeedbackType>(), received)
        policy.performHapticFeedback(HapticFeedbackType.KeyboardTap)
        assertEquals(listOf(HapticFeedbackType.KeyboardTap), received)
    }
}
