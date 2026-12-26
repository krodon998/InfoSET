package me.rerere.rikkahub.ui.context

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

/** G39: keep ordinary application interactions silent throughout the hosted UI.
 * KeyboardTap is reserved for the independently opt-in generation feedback
 * (the setting is off by default). Do not change the platform IME or notification policy.
 */
internal class QuietInteractionHaptics(private val platform: HapticFeedback) : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        if (hapticFeedbackType == HapticFeedbackType.KeyboardTap) {
            platform.performHapticFeedback(hapticFeedbackType)
        }
    }
}
