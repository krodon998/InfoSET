package me.rerere.rikkahub.ui.components.ui

import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import kotlin.math.abs
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEachIndexed
import kotlinx.coroutines.launch

internal interface PagerTab {
    val icon: ImageVector
    val label: String
        @Composable get
}

// 分页切换：可横向滚动的切换按钮，选中项带图标；tabs 的顺序要和 pager 的页一一对应
@Composable
internal fun PagerTabs(
    pagerState: PagerState,
    tabs: List<PagerTab>,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val scope = rememberCoroutineScope()
    // 用 targetPage 而不是 currentPage，跨多页跳转时中间的按钮不会依次闪过
    val selectedIndex = pagerState.targetPage
    val requesters = remember(tabs) { tabs.map { BringIntoViewRequester() } }

    // 滑动翻页后，把选中的按钮滚进可视范围
    LaunchedEffect(selectedIndex) {
        requesters[selectedIndex].bringIntoView()
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(contentPadding)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tabs.fastForEachIndexed { index, tab ->
            val selected = index == selectedIndex
            if (LocalSoftwareSurface.current) {
                InkTab(tab.label, pagerState, index, Modifier.bringIntoViewRequester(requesters[index]))
            } else ToggleButton(
                checked = selected,
                onCheckedChange = {
                    if (!selected) scope.launch { pagerState.animateScrollToPage(index) }
                },
                modifier = Modifier
                    .bringIntoViewRequester(requesters[index])
                    .semantics { role = Role.Tab },
                colors = ToggleButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
            ) {
                AnimatedVisibility(
                    visible = selected,
                    enter = expandHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(),
                    exit = shrinkHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeOut(),
                ) {
                    Row {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = null,
                            modifier = Modifier.size(ToggleButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ToggleButtonDefaults.IconSpacing))
                    }
                }
                Text(
                    text = tab.label,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** The underline shares the pager's physical position. Reversing a swipe
 * changes the direction of the same stroke without a second animation. */
@Composable
internal fun InkTab(label: String, pager: PagerState, index: Int, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val env = Infoset.env
    val quiet = env.reducedMotion || env.lowGpu || env.thermalSevere || systemReducedMotion()
    val scope = rememberCoroutineScope()
    val sign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val selected = pager.targetPage == index
    val distance = if (quiet) {
        if (selected) 0f else 1f
    } else (pager.currentPage - index + pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
    val weight = 1f - abs(distance)
    val ink = lerp(colors.onSurfaceVariant, colors.primary, weight)
    Box(modifier.selectable(selected, remember { MutableInteractionSource() },
        GlassPress(quiet, colors.primary, lift = false), role = Role.Tab) {
        scope.launch {
            if (quiet) pager.scrollToPage(index) else pager.animateScrollToPage(index)
        }
    }.drawBehind {
        if (weight > 0f) {
            val half = size.width * .32f * weight
            val x = center.x + sign * distance * size.width * .39f
            val y = size.height - 3.dp.toPx()
            drawLine(ink, Offset(x - half, y), Offset(x + half, y), 2.dp.toPx(),
                StrokeCap.Round, alpha = weight)
        }
    }.heightIn(min = 48.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1)
    }
}
