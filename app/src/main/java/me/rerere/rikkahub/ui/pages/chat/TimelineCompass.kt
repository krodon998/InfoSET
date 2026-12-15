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
internal fun BoxScope.TimelineCompass(show: Boolean, onLeft: Boolean, state: LazyListState) {
    val p = Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
    val scope = rememberCoroutineScope()
    val specs = if (still) snap<Float>() else tween<Float>(165)
    AnimatedVisibility(
        visible = show,
        modifier = Modifier.align(if (onLeft) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 8.dp),
        enter = fadeIn(specs) + scaleIn(specs, initialScale = .91f),
        exit = fadeOut(specs) + scaleOut(specs, targetScale = .94f),
    ) {
        Column(Modifier.hairlineGlass(CircleShape, p, .84f, 5.dp).padding(vertical = 3.dp)) {
            listOf("最上方", "最下方").forEachIndexed { i, label ->
                val press = remember { MutableInteractionSource() }
                val dir = if (i == 0) -1f else 1f
                val available = if (i == 0) state.canScrollBackward else state.canScrollForward
                Box(
                    Modifier.size(48.dp).semantics { contentDescription = label }
                        .clickable(press, null, enabled = available, role = Role.Button) {
                            scope.launch {
                                val index = if (i == 0) 0 else (state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                if (still) state.scrollToItem(index) else state.animateScrollToItem(index)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(36.dp).pressSink(press)) {
                        val ink = if (!available) p.ink3 else p.accent
                        val d = 6.dp.toPx()
                        drawCircle(ink, alpha = .075f)
                        val apex = center + Offset(0f, dir * d * .45f)
                        for (side in listOf(-1f, 1f)) {
                            drawLine(ink, apex, apex + Offset(side * d, -dir * d), 1.55.dp.toPx(), StrokeCap.Round)
                        }
                        fourStar(center + Offset(0f, dir * d * 1.5f), 3.dp.toPx(), p.gold)
                    }
                }
            }
        }
    }
}
