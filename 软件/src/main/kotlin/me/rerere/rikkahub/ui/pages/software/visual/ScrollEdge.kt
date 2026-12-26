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
internal fun Modifier.scrollEdge(inset: Dp, scrolled: () -> Float): Modifier = scrollEdge(inset, 0.dp, scrolled)

private fun Modifier.scrollEdge(inset: Dp, bottomFade: Dp, scrolled: () -> Float): Modifier = this
    .graphicsLayer {
        compositingStrategy = if (scrolled() > 0f || bottomFade > 0.dp) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithCache {
        val height = minOf(size.height, inset.toPx() + 30.dp.toPx()).coerceAtLeast(1f)
        val mask = Brush.verticalGradient(
            0f to Color.Black,
            .34f to Color.Black.copy(alpha = .86f),
            .72f to Color.Black.copy(alpha = .27f),
            1f to Color.Transparent,
            endY = height,
        )
        val bottomPx = bottomFade.toPx().coerceIn(0f, size.height * .4f)
        val tail = if (bottomPx > 0f) Brush.verticalGradient(
            listOf(Color.Transparent, Color.Black), startY = size.height - bottomPx, endY = size.height
        ) else null
        onDrawWithContent {
            drawContent()
            val amount = (scrolled() / 24.dp.toPx()).coerceIn(0f, 1f)
            if (amount > 0f) {
                // DstOut scales the strength of the mask without dimming the whole layer.
                drawRect(mask, size = Size(size.width, height), alpha = amount, blendMode = BlendMode.DstOut)
            }
            if (tail != null) drawRect(tail,
                topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - bottomPx),
                size = Size(size.width, bottomPx), blendMode = BlendMode.DstOut)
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
    fadeBottom: Dp = 0.dp,
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(
        modifier = modifier.scrollEdge(fadeInset, fadeBottom) {
            if (state.firstVisibleItemIndex > 0) Float.MAX_VALUE else state.firstVisibleItemScrollOffset.toFloat()
        },
        state = state,
        contentPadding = contentPadding,
        verticalArrangement = verticalArrangement,
        horizontalAlignment = horizontalAlignment,
        content = content,
    )
}

/** Reader controls float independently. Fade only their underlying scrolling sheet
 * at both viewport edges; never cover or move the controls or their hit coordinates. */
internal fun Modifier.readerEdges(top: Dp, bottom: Dp): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}.drawWithCache {
    val topPx = top.toPx().coerceIn(0f, size.height * .4f)
    val bottomPx = bottom.toPx().coerceIn(0f, size.height * .4f)
    val head = if (topPx > 0f) Brush.verticalGradient(
        listOf(Color.Black, Color.Transparent), startY = 0f, endY = topPx
    ) else null
    val tail = if (bottomPx > 0f) Brush.verticalGradient(
        listOf(Color.Transparent, Color.Black), startY = size.height - bottomPx, endY = size.height
    ) else null
    onDrawWithContent {
        drawContent()
        if (head != null) drawRect(head, size = Size(size.width, topPx), blendMode = BlendMode.DstOut)
        if (tail != null) drawRect(tail,
            topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - bottomPx),
            size = Size(size.width, bottomPx), blendMode = BlendMode.DstOut)
    }
}
