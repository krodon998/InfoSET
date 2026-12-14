package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Mask only the scrolling content. Keep headers, wallpaper and all hit coordinates intact. */
internal fun Modifier.scrollEdge(inset: Dp, scrolled: () -> Float): Modifier = this
    .graphicsLayer {
        compositingStrategy = if (scrolled() > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithCache {
        val height = minOf(size.height, inset.toPx() + 30.dp.toPx()).coerceAtLeast(1f)
        val mask = Brush.verticalGradient(
            0f to Color.Black,
            .34f to Color.Black.copy(alpha = .86f),
            .72f to Color.Black.copy(alpha = .27f),
            1f to Color.Transparent,
            endY = height,
        )
        onDrawWithContent {
            drawContent()
            val amount = (scrolled() / 24.dp.toPx()).coerceIn(0f, 1f)
            if (amount > 0f) {
                // DstOut scales the strength of the mask without dimming the whole layer.
                drawRect(mask, size = Size(size.width, height), alpha = amount, blendMode = BlendMode.DstOut)
            }
        }
    }

internal fun Modifier.fadingScroll(state: ScrollState): Modifier =
    scrollEdge(0.dp) { state.value.toFloat() }.verticalScroll(state)

@Composable
internal fun FadingColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    fadeInset: Dp = contentPadding.calculateTopPadding(),
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(
        modifier = modifier.scrollEdge(fadeInset) {
            if (state.firstVisibleItemIndex > 0) Float.MAX_VALUE else state.firstVisibleItemScrollOffset.toFloat()
        },
        state = state,
        contentPadding = contentPadding,
        verticalArrangement = verticalArrangement,
        horizontalAlignment = horizontalAlignment,
        content = content,
    )
}
