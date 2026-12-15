package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ui.pages.software.visual.*

@Composable
internal fun BoxScope.TimelineCompass(show: Boolean, onLeft: Boolean, state: LazyListState, padding: PaddingValues) {
    val p = Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val scope = rememberCoroutineScope()
    val specs = if (still) snap<Float>() else tween<Float>(165)
    val distance = with(androidx.compose.ui.platform.LocalDensity.current) {
        (padding.calculateTopPadding() + padding.calculateBottomPadding() + 32.dp).toPx()
    }
    AnimatedVisibility(
        visible = show,
        modifier = Modifier.align(if (onLeft) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 8.dp),
        enter = fadeIn(specs) + scaleIn(specs, initialScale = .91f),
        exit = fadeOut(specs) + scaleOut(specs, targetScale = .94f),
    ) {
        Column(Modifier.hairlineGlass(CircleShape, p, .84f, 5.dp).padding(vertical = 3.dp)) {
            listOf("最上方", "上一条消息", "下一条消息", "最下方").forEachIndexed { i, label ->
                val press = remember { MutableInteractionSource() }
                val dir = if (i < 2) -1f else 1f
                val end = i == 0 || i == 3
                val available = if (i < 2) state.canScrollBackward else state.canScrollForward
                Box(
                    Modifier.size(48.dp).semantics { contentDescription = label }
                        .clickable(press, null, enabled = available, role = Role.Button) {
                            scope.launch {
                                if (end) {
                                    val index = if (i == 0) 0 else (state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                    if (still) state.scrollToItem(index) else state.animateScrollToItem(index)
                                } else {
                                    val page = (state.layoutInfo.viewportSize.height - distance).coerceAtLeast(1f)
                                    // Step to the next message boundary. Page through a long bubble
                                    // before advancing so its middle is never skipped.
                                    val rows = state.layoutInfo.visibleItemsInfo
                                    val boundary = if (dir > 0f) {
                                        rows.firstOrNull { it.offset > 1 && it.size > 0 }
                                    } else {
                                        rows.lastOrNull { it.offset < -1 && it.size > 0 }
                                    }
                                    val delta = boundary?.offset?.toFloat()?.coerceIn(-page, page)
                                    if (dir < 0f && boundary == null && state.firstVisibleItemIndex > 0) {
                                        val prev = state.firstVisibleItemIndex - 1
                                        if (still) state.scrollToItem(prev) else state.animateScrollToItem(prev)
                                    } else {
                                        val amount = delta ?: (dir * page)
                                        if (still) state.scrollBy(amount) else state.animateScrollBy(amount)
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(36.dp).pressSink(press)) {
                        val ink = if (!available) p.ink3 else if (end) p.accent else p.ink
                        val d = 6.dp.toPx()
                        if (end) drawCircle(ink, alpha = .075f)
                        val apex = center + Offset(0f, dir * d * .45f)
                        for (side in listOf(-1f, 1f)) {
                            drawLine(ink, apex, apex + Offset(side * d, -dir * d), 1.55.dp.toPx(), StrokeCap.Round)
                        }
                        if (end) fourStar(center + Offset(0f, dir * d * 1.5f), 3.dp.toPx(), p.gold)
                    }
                }
            }
        }
    }
}
