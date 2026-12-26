package me.rerere.rikkahub.ui.pages.search

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Sorting01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.db.fts.MessageSearchResult
import me.rerere.rikkahub.data.db.fts.MessageSearchSort
import me.rerere.rikkahub.data.search.ArchiveBrowseResult
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.chat.HitAction
import me.rerere.rikkahub.ui.pages.chat.MessageHit
import me.rerere.rikkahub.ui.pages.chat.rememberMessageHitAction
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

internal class SearchSelection {
    // Menu presses must not also open the row underneath the popup.
    var menuOwner by mutableStateOf<Any?>(null)

    var hits by mutableStateOf(emptySet<MessageHit>())
        private set

    fun toggle(hit: MessageHit) {
        hits = if (hit in hits) hits - hit else hits + hit
    }

    fun clear() { hits = emptySet() }
}

@Composable
fun SearchPage(
    initialQuery: String? = null,
    vm: SearchVM = koinViewModel(parameters = { parametersOf(MessageSearchSeed(initialQuery)) }),
) {
    val navController = LocalNavController.current
    val context = LocalContext.current
    val software = LocalSoftwareSurface.current
    val palette = if (software && LocalDarkMode.current) NightPalette else Infoset.palette
    var showRebuildDialog by remember { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val selection = remember(
        vm.searchMode, vm.searchQuery, vm.searchScope, vm.selectedDate, LocalSettings.current.assistantId,
        vm.results, vm.archiveResults,
    ) { SearchSelection() }
    val perform = rememberMessageHitAction()
    val selecting = selection.hits.isNotEmpty()
    BackHandler(enabled = selecting) { selection.clear() }

    fun applySelection(action: HitAction) {
        val order = if (vm.searchMode == ArchiveSearchMode.TEXT) {
            vm.results.map { MessageHit(it.conversationId, it.nodeId, it.messageId) }
        } else {
            vm.archiveResults.map { MessageHit(it.conversationId, it.nodeId, it.messageId) }
        }
        val requested = selection.hits
        perform(order.filter { it in requested }.distinct(), action) {
            if (selection.hits == requested) selection.clear()
        }
    }

    if (showRebuildDialog) {
        SoftwareAlertDialog(
            onDismissRequest = { showRebuildDialog = false },
            title = { Text(stringResource(R.string.search_page_rebuild_index)) },
            text = { Text(stringResource(R.string.search_page_rebuild_index_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRebuildDialog = false
                        vm.rebuildIndex()
                    }
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRebuildDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                navigationIcon = {
                    if (selecting) TextButton(onClick = selection::clear) { Text("取消") } else BackButton()
                },
                title = {
                    Text(if (selecting) "已选 " + selection.hits.size + " 条" else stringResource(R.string.search_page_title))
                },
                actions = {
                    if (selecting) {
                        TextButton(onClick = { applySelection(HitAction.Copy) }) { Text("复制") }
                        TextButton(onClick = { applySelection(HitAction.Favorite) }) { Text("收藏") }
                    } else if (vm.searchMode == ArchiveSearchMode.TEXT) {
                        SortMenuButton(
                            current = vm.sortOrder,
                            onSortChange = { vm.onSortChange(it) },
                        )
                        IconButton(
                            onClick = { showRebuildDialog = true },
                            enabled = !vm.isRebuilding,
                        ) {
                            Icon(
                                HugeIcons.Refresh01,
                                contentDescription = stringResource(R.string.search_page_rebuild_button)
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = if (software) {
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = palette.base,
                        scrolledContainerColor = palette.base,
                        titleContentColor = palette.ink,
                        navigationIconContentColor = palette.ink,
                        actionIconContentColor = palette.ink,
                    )
                } else {
                    CustomColors.topBarColors
                },
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = if (software) palette.base else CustomColors.topBarColors.containerColor,
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
        ) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(if (software) 4.dp else 8.dp),
            ) {
                items(ArchiveSearchMode.entries) { mode ->
                    val selected = vm.searchMode == mode
                    Surface(
                        onClick = { vm.onModeChange(mode) },
                        shape = if (software) MaterialTheme.shapes.small else MaterialTheme.shapes.large,
                        color = if (software) {
                            if (selected) palette.lineFaint else palette.paper
                        } else if (selected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        contentColor = if (software) {
                            if (selected) palette.ink else palette.ink2
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        border = BorderStroke(
                            1.dp,
                            if (software) {
                                if (selected) palette.accent else palette.line2
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                    ) {
                        Text(
                            stringResource(mode.labelRes()),
                            modifier = if (software) {
                                Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            } else {
                                Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                            },
                            style = if (software) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }

            if (vm.searchMode == ArchiveSearchMode.TEXT) {
                SoftwareVisualHost {
                    SearchCapsule(
                        vm.searchQuery,
                        { vm.onQueryChange(it) },
                        stringResource(R.string.search_page_placeholder),
                        { if (selecting) selection.clear() else navController.popBackStack() },
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        active = vm.searchQuery.isBlank(),
                        clearLabel = stringResource(R.string.skills_page_clear_search),
                        showClose = false,
                        submit = { vm.search() },
                    )
                }
            } else if (vm.searchMode == ArchiveSearchMode.DATE) {
                TextButton(
                    onClick = {
                        DatePickerDialog(
                            context,
                            { _, year, month, day ->
                                vm.onDateChange(LocalDate(year, month + 1, day))
                            },
                            vm.selectedDate.year,
                            vm.selectedDate.monthNumber - 1,
                            vm.selectedDate.dayOfMonth,
                        ).show()
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                ) {
                    Text(stringResource(R.string.search_page_date_jump, vm.selectedDate.toString()))
                }
            }

            val scopeShape = if (software) MaterialTheme.shapes.small else MaterialTheme.shapes.large
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp)
                    .clip(scopeShape)
                    .border(
                        1.dp,
                        if (software) palette.line2 else MaterialTheme.colorScheme.outline,
                        scopeShape,
                    ),
            ) {
                MessageSearchScope.entries.forEach { scope ->
                    val selected = vm.searchScope == scope
                    Surface(
                        onClick = { vm.onScopeChange(scope) },
                        modifier = Modifier.weight(1f),
                        color = if (software) {
                            if (selected) palette.lineFaint else palette.paper
                        } else if (selected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(
                                    when (scope) {
                                        MessageSearchScope.CURRENT_ASSISTANT -> R.string.search_page_scope_current_assistant
                                        MessageSearchScope.ALL_ASSISTANTS -> R.string.search_page_scope_all_assistants
                                    }
                                ),
                                color = if (software) {
                                    if (selected) palette.ink else palette.ink2
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }
            }

            Box(modifier = Modifier.weight(1f)) {
                if (vm.isLoading || vm.isRebuilding) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                when {
                    vm.isRebuilding -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            val (current, total) = vm.rebuildProgress
                            Text(
                                text = if (total > 0) {
                                    stringResource(
                                        R.string.search_page_rebuilding,
                                        current,
                                        total
                                    )
                                } else {
                                    stringResource(R.string.search_page_rebuilding_simple)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    vm.searchMode == ArchiveSearchMode.TEXT && vm.searchQuery.isBlank() -> {
                        EmptySearchText(stringResource(R.string.search_page_hint))
                    }

                    vm.searchMode == ArchiveSearchMode.TEXT && vm.results.isEmpty() && !vm.isLoading -> {
                        EmptySearchText(stringResource(R.string.search_page_no_results))
                    }

                    vm.searchMode != ArchiveSearchMode.TEXT && vm.archiveResults.isEmpty() && !vm.isLoading -> {
                        EmptySearchText(stringResource(R.string.search_page_no_results))
                    }

                    vm.searchMode == ArchiveSearchMode.TEXT -> {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(vm.results, key = { "${it.conversationId}:${it.messageId}" }) { result ->
                                SearchResultItem(
                                    result = result,
                                    selection = selection,
                                    perform = perform,
                                    onClick = {
                                        navController.navigate(Screen.HistoryReader(
                                            result.conversationId,
                                            result.title,
                                            result.nodeId,
                                            result.messageId,
                                            result.partId,
                                        ))
                                    }
                                )
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(
                                vm.archiveResults,
                                key = { "${it.conversationId}:${it.messageId}:${it.partId}:${it.preview}" },
                            ) { result ->
                                ArchiveResultItem(
                                    result = result,
                                    selection = selection,
                                    perform = perform,
                                    onClick = {
                                        navController.navigate(Screen.HistoryReader(
                                            result.conversationId,
                                            result.title,
                                            result.nodeId,
                                            result.messageId,
                                            result.partId,
                                        ))
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptySearchText(text: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun ArchiveSearchMode.labelRes(): Int = when (this) {
    ArchiveSearchMode.TEXT -> R.string.search_page_mode_text
    ArchiveSearchMode.DATE -> R.string.search_page_mode_date
    ArchiveSearchMode.IMAGE -> R.string.search_page_mode_image
    ArchiveSearchMode.VIDEO -> R.string.search_page_mode_video
    ArchiveSearchMode.FILE -> R.string.search_page_mode_file
    ArchiveSearchMode.LINK -> R.string.search_page_mode_link
}

@Composable
private fun SortMenuButton(
    current: MessageSearchSort,
    onSortChange: (MessageSearchSort) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                HugeIcons.Sorting01,
                contentDescription = stringResource(R.string.search_page_sort)
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            MessageSearchSort.entries.forEach { sort ->
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                when (sort) {
                                    MessageSearchSort.RELEVANCE -> R.string.search_page_sort_relevance
                                    MessageSearchSort.NEWEST_FIRST -> R.string.search_page_sort_newest
                                    MessageSearchSort.OLDEST_FIRST -> R.string.search_page_sort_oldest
                                }
                            )
                        )
                    },
                    leadingIcon = {
                        RadioButton(
                            selected = sort == current,
                            onClick = null,
                        )
                    },
                    onClick = {
                        expanded = false
                        onSortChange(sort)
                    },
                )
            }
        }
    }
}

@Composable
private fun SearchResultItem(
    result: MessageSearchResult,
    selection: SearchSelection,
    perform: (List<MessageHit>, HitAction, () -> Unit) -> Unit,
    onClick: () -> Unit,
) {
    val highlightColor = MaterialTheme.colorScheme.tertiaryContainer
    val snippetText = buildAnnotatedString {
        val snippet = result.snippet
        var index = 0
        while (index < snippet.length) {
            val start = snippet.indexOf('[', index)
            if (start == -1) {
                append(snippet.substring(index))
                break
            }
            if (start > index) append(snippet.substring(index, start))
            val end = snippet.indexOf(']', start + 1)
            if (end == -1) {
                append(snippet.substring(start))
                break
            }
            withStyle(SpanStyle(background = highlightColor)) {
                append(snippet.substring(start + 1, end))
            }
            index = end + 1
        }
    }

    SearchCard(
        hit = MessageHit(result.conversationId, result.nodeId, result.messageId),
        selection = selection,
        perform = perform,
        title = searchWindowTitle(result.title, result.assistantId),
        preview = snippetText.toString(),
        time = result.displayTime,
        version = archiveVersionLabel(result.branchIndex, result.branchCount, result.selectedBranch),
        onClick = onClick,
    )
}

@Composable
private fun ArchiveResultItem(
    result: ArchiveBrowseResult,
    selection: SearchSelection,
    perform: (List<MessageHit>, HitAction, () -> Unit) -> Unit,
    onClick: () -> Unit,
) {
    SearchCard(
        hit = MessageHit(result.conversationId, result.nodeId, result.messageId),
        selection = selection,
        perform = perform,
        title = searchWindowTitle(result.title, result.assistantId),
        preview = result.preview,
        time = result.displayTime,
        version = archiveVersionLabel(result.branchIndex, result.branchCount, result.selectedBranch),
        onClick = onClick,
    )
}

@Composable
private fun searchWindowTitle(title: String, assistantId: String?): String {
    if (title.isNotBlank()) return title
    val owner = LocalSettings.current.assistants.firstOrNull { it.id.toString() == assistantId }
    return owner?.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.assistant_page_default_assistant)
}

@Composable
internal fun SearchCard(
    hit: MessageHit,
    selection: SearchSelection,
    perform: (List<MessageHit>, HitAction, () -> Unit) -> Unit,
    title: String,
    preview: String,
    time: String,
    version: String? = null,
    onClick: () -> Unit,
) {
    val software = LocalSoftwareSurface.current
    val palette = if (software && LocalDarkMode.current) NightPalette else Infoset.palette
    val cardShape = if (software) RoundedCornerShape(14.dp) else MaterialTheme.shapes.large
    val owner = remember(hit) { Any() }
    val menu = selection.menuOwner === owner
    if (menu) {
        DisposableEffect(selection, owner) {
            onDispose { if (selection.menuOwner === owner) selection.menuOwner = null }
        }
    }
    val selecting = selection.hits.isNotEmpty()
    val checked = hit in selection.hits
    Box {
        Surface(
            modifier = Modifier.clip(cardShape)
                .semantics { if (selecting) selected = checked }
                .combinedClickable(
                    enabled = selection.menuOwner == null,
                    onClick = { if (selecting) selection.toggle(hit) else onClick() },
                    onLongClickLabel = "消息操作",
                    onLongClick = { if (selecting) selection.toggle(hit) else selection.menuOwner = owner },
                ),
            color = if (software) palette.paper else CustomColors.listItemColors.containerColor,
            shape = cardShape,
            border = when {
                checked -> BorderStroke(1.dp, if (software) palette.accent else MaterialTheme.colorScheme.primary)
                software -> BorderStroke(1.dp, palette.line2)
                else -> null
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selecting) Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(start = 12.dp))
                Column(
                    modifier = Modifier
                        .padding(16.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    version?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 3,
                    )
                    Text(
                        text = time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { selection.menuOwner = null }) {
            DropdownMenuItem(text = { Text("复制") }, onClick = {
                selection.menuOwner = null
                perform(listOf(hit), HitAction.Copy) {}
            })
            DropdownMenuItem(text = { Text("收藏") }, onClick = {
                selection.menuOwner = null
                perform(listOf(hit), HitAction.Favorite) {}
            })
            DropdownMenuItem(text = { Text("多选") }, onClick = {
                selection.menuOwner = null
                selection.toggle(hit)
            })
        }
    }
}

private fun archiveVersionLabel(
    branchIndex: Int,
    branchCount: Int,
    selectedBranch: Boolean,
): String? = if (branchCount <= 1) {
    null
} else {
    "版本 ${branchIndex + 1}/$branchCount · " + if (selectedBranch) "当前" else "历史"
}
