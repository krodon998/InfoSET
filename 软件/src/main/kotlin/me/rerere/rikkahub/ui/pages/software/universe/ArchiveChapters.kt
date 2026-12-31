package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveFilter
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveUiState
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.window
import kotlin.math.abs
import kotlin.math.roundToInt

/** Keep the page open across a detail visit or a round trip through the sky, per library. */
@Composable
internal fun rememberOpenChapters(memoryId: String): MutableState<List<String>> =
    rememberSaveable(memoryId) { mutableStateOf(emptyList<String>()) }

internal val ArchiveUiState.foldable: Boolean
    get() = scopeGalaxyId == null && (currentFilter == ArchiveFilter.ALL || currentFilter == ArchiveFilter.BY_GALAXY)

/** Only actual rows participate in "select current". Count multiple memberships once. */
internal fun ArchiveUiState.readableIds(open: List<String>, showDrift: Boolean = true): List<String> {
    if (searchQuery.isNotBlank()) return searchRows.map { it.atom.id }.distinct()
    val ids = linkedSetOf<String>()
    for (group in preparedGroups.active) {
        if (!foldable || group.galaxy.id in open) group.rows.forEach { ids.add(it.atom.id) }
    }
    if (showDrift) preparedGroups.drifting.forEach { ids.add(it.atom.id) }
    return ids.toList()
}

internal fun chapterTime(progress: Float, index: Int, ink: Boolean = false): Float {
    val delay = index.coerceIn(0, 9) * .039f
    return if (ink) window(progress, delay + .24f, delay + .64f) else window(progress, delay, delay + .51f)
}

/** One reversible clock per moving chapter. Only visible lazy items need coordinates. */
internal class ChapterMotion(open: Boolean) {
    private val clock = Animatable(if (open) 1f else 0f)
    val progress get() = clock.value
    var origin by mutableStateOf(Offset.Unspecified)
    var width by mutableStateOf(0f)

    suspend fun move(open: Boolean) {
        val target = if (open) 1f else 0f
        val ms = if (open) InfosetMotion.MID else 335
        clock.animateTo(
            target,
            tween((abs(target - progress) * ms).roundToInt().coerceAtLeast(1), easing = LinearEasing)
        )
    }
}

// Collapse the first screen of rows. A fixed upper bound stops LazyColumn measuring
// thousands of zero-height children at the start of a long chapter.
internal fun Modifier.chapterHeight(motion: ChapterMotion?, index: Int): Modifier =
    if (motion == null || index >= 12) {
        this
    } else {
        layout { measurable, constraints ->
            val row = measurable.measure(constraints)
            val h = (row.height * chapterTime(motion.progress, index)).roundToInt()
            layout(row.width, h) { row.place(0, 0) }
        }
    }

internal fun Modifier.chapterInk(motion: ChapterMotion?, index: Int): Modifier =
    if (motion == null) {
        this
    } else {
        graphicsLayer {
            val reveal = chapterTime(motion.progress, index, ink = true)
            alpha = reveal
            translationX = (1f - reveal) * 13.dp.toPx()
        }
    }

@Composable
internal fun ChapterStar(
    color: Color,
    address: AtlasAddress,
    selected: Boolean,
    index: Int,
    motion: ChapterMotion?,
) {
    if (motion == null) {
        CatalogueMark(color, address = address, selected = selected)
        return
    }
    var anchor by remember(motion) { mutableStateOf(Offset.Unspecified) }
    Box(Modifier.size(20.dp).onGloballyPositioned { anchor = it.positionInRoot() }) {
        CatalogueMark(
            color,
            Modifier.graphicsLayer {
                val t = chapterTime(motion.progress, index)
                val pitch = 6.dp.roundToPx().toFloat()
                val cell = cellCenter(index, motion.width, Float.MAX_VALUE, pitch)
                val valid = cell != null && anchor.isSpecified && motion.origin.isSpecified
                if (valid) {
                    val from = motion.origin + checkNotNull(cell) - anchor - Offset(size.width / 2f, size.height / 2f)
                    translationX = from.x * (1f - t)
                    translationY = from.y * (1f - t) - 10.dp.toPx() * t * (1f - t)
                }
                scaleX = .32f + .68f * t
                scaleY = scaleX
                alpha = if (valid) window(t, 0f, .14f) else t
            },
            address = address,
            selected = selected,
        )
    }
}
