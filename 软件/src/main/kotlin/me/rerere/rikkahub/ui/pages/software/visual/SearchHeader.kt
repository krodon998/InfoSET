package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion

/** Unfold from the trailing search button without measuring the editor at a tiny width. */
@Composable
internal fun SearchHeader(
    active: Boolean,
    still: Boolean = systemReducedMotion(),
    content: @Composable (Boolean) -> Unit,
) {
    if (still) {
        content(active)
        return
    }
    AnimatedContent(
        targetState = active,
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.CenterEnd,
        transitionSpec = {
            if (targetState) {
                (expandHorizontally(tween(InfosetMotion.SHORT, easing = InfosetMotion.Std), Alignment.End) +
                    fadeIn(tween(145))) togetherWith fadeOut(tween(90))
            } else {
                fadeIn(tween(165, delayMillis = 75)) togetherWith
                    (shrinkHorizontally(tween(220, easing = InfosetMotion.Std), Alignment.End) +
                        fadeOut(tween(150, delayMillis = 40)))
            }
        },
        label = "Header search",
    ) { open -> content(open) }
}
