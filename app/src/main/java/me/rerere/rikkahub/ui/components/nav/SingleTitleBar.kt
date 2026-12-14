package me.rerere.rikkahub.ui.components.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.lerp
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.smooth
import kotlin.math.roundToInt

/** One measured title travels from the lower baseline to the navigation row.
 * Keep the top inset outside the scroll range, including on a restored page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SingleTitleBar(
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior,
    colors: TopAppBarColors,
) {
    val state = scrollBehavior.state
    val density = LocalDensity.current
    val range = (60f * density.fontScale.coerceIn(1f, 1.5f)).dp
    val limit = with(density) { -range.toPx() }
    SideEffect {
        if (state.heightOffsetLimit != limit) {
            val fraction = state.collapsedFraction
            state.heightOffsetLimit = limit
            state.heightOffset = limit * fraction
        }
    }
    val t = state.collapsedFraction.coerceIn(0f, 1f)
    val travel = smooth(t)
    val morph = smooth((t - .18f) / .82f)
    val row = (64f * density.fontScale.coerceIn(1f, 1.34f)).dp
    Box(
        Modifier.fillMaxWidth().background(colors.containerColor).windowInsetsPadding(TopAppBarDefaults.windowInsets)
            .height(row + range * (1f - t)),
    ) {
        Box(Modifier.padding(start = 4.dp).height(row), contentAlignment = Alignment.Center) { navigationIcon() }
        val inset = (16f + 44f * smooth(t / .66f)).dp
        Box(
            Modifier.fillMaxWidth().padding(start = inset, end = 12.dp).semantics { heading() }
                .layout { measurable, constraints ->
                    val child = measurable.measure(constraints.copy(minHeight = 0))
                    val centre = row.toPx() * .5f + (1f - travel) * range.toPx()
                    val y = (centre - child.height * .5f).roundToInt()
                        .coerceIn(0, (constraints.maxHeight - child.height).coerceAtLeast(0))
                    layout(constraints.maxWidth, constraints.maxHeight) { child.placeRelative(0, y) }
                }
        ) {
            val type = MaterialTheme.typography
            ProvideTextStyle(lerp(type.headlineLarge, type.titleLarge, morph).copy(color = colors.titleContentColor)) {
                title()
            }
        }
    }
}
