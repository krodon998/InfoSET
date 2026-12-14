package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveFilter
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.glassSelection
import kotlin.math.roundToInt

private val everyday = listOf(ArchiveFilter.ALL, ArchiveFilter.BY_GALAXY, ArchiveFilter.DRIFTING, ArchiveFilter.RECENT)
private val withinGalaxy = listOf(ArchiveFilter.ALL, ArchiveFilter.RECENT, ArchiveFilter.DORMANT, ArchiveFilter.HISTORY)
private val additional = ArchiveFilter.entries.filterNot { it in everyday }

@Composable
internal fun ArchiveFilterStrip(selected: ArchiveFilter, scoped: Boolean, select: (ArchiveFilter) -> Unit) {
    val primary = if (scoped) withinGalaxy else everyday
    val extra = if (scoped) listOf(ArchiveFilter.HAS_PROPOSAL) else additional
    var expanded by rememberSaveable(scoped) { mutableStateOf(selected in extra) }
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val stacked = maxWidth < 318.dp || Infoset.env.fontScale > 1.25f
            Column {
                if (stacked) {
                    FilterTrack(primary.take(2), selected, select)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterTrack(if (stacked) primary.drop(2) else primary, selected, select, Modifier.weight(1f))
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.testTag("memory.archive.more"),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        val label = when {
                            expanded -> "收起"
                            selected in extra -> archiveFilterLabel(selected) + " ﹀"
                            else -> "更多"
                        }
                        IText(label, Infoset.type.label, color = Infoset.palette.accent)
                    }
                }
                if (expanded) {
                    extra.chunked(if (stacked) 2 else 3).forEach { FilterTrack(it, selected, select) }
                }
            }
        }
    }
}

@Composable
private fun FilterTrack(
    filters: List<ArchiveFilter>,
    selected: ArchiveFilter,
    select: (ArchiveFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val held = remember(filters) { mutableFloatStateOf(Float.NaN) }
    val candidate = if (held.floatValue.isFinite()) filters.getOrNull(held.floatValue.roundToInt()) else null
    Row(
        modifier.fillMaxWidth().selectableGroup()
            .glassSelection(held, filters.size) { index ->
                if (filters[index] != selected) select(filters[index])
            }
    ) {
        for (filter in filters) {
            CatalogueFilter(
                filter,
                selected == filter,
                { if (selected != filter) select(filter) },
                modifier = Modifier.weight(1f),
                preview = filter == (candidate ?: selected)
            )
        }
    }
}
