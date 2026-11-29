package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Refresh
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.ObjectAvailability
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository
import me.rerere.rikkahub.data.repository.ObjectResolution
import me.rerere.rikkahub.data.repository.NavigationOriginRepository
import me.rerere.rikkahub.data.repository.NavigationSourceState
import me.rerere.rikkahub.data.repository.sourceRef
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.NavigationRoutes
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.toast.ToastType
import org.koin.androidx.compose.koinViewModel

data class ObjectReferenceRow(
    val edge: ObjectReferenceEdgeEntity,
    val resolution: ObjectResolution,
)

class ObjectReferenceVM(
    private val repository: ObjectReferenceRepository,
    private val navigationOriginRepository: NavigationOriginRepository,
) : ViewModel() {
    private val _rows = MutableStateFlow<List<ObjectReferenceRow>>(emptyList())
    val rows = _rows.asStateFlow()
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val openRequests = MutableSharedFlow<String>(extraBufferCapacity = 1)

    init {
        viewModelScope.launch {
            repository.observeAllEdges().collect { edges -> load(edges) }
        }
    }

    fun refresh() {
        viewModelScope.launch { load(_rows.value.map { it.edge }) }
    }

    fun unlink(edgeId: String) {
        viewModelScope.launch {
            runCatching { repository.unlink(edgeId, INFOSET_USER_ACTOR_ID) }
                .onFailure { messages.tryEmit(it.message ?: "移除引用失败") }
        }
    }

    suspend fun restoreState(originId: String): NavigationSourceState? = runCatching {
        navigationOriginRepository.get(originId, INFOSET_USER_ACTOR_ID)?.sourceState
    }.getOrNull()

    fun open(
        row: ObjectReferenceRow,
        sourceState: NavigationSourceState,
        sourceBackStack: List<NavKey>,
    ) {
        if (row.resolution.availability != ObjectAvailability.AVAILABLE) return
        viewModelScope.launch {
            runCatching {
                navigationOriginRepository.create(
                    actorId = INFOSET_USER_ACTOR_ID,
                    source = NavigationRoutes.objectReferences(sourceBackStack),
                    sourceState = sourceState,
                    destination = NavigationRoutes.destination(row.edge.sourceRef()),
                    requestingActorId = INFOSET_USER_ACTOR_ID,
                )
            }.onSuccess { openRequests.tryEmit(it.entity.id) }
                .onFailure { messages.tryEmit(it.message ?: "打开来源失败") }
        }
    }

    private suspend fun load(edges: List<ObjectReferenceEdgeEntity>) {
        _rows.value = edges.map { edge ->
            ObjectReferenceRow(edge, repository.resolve(edge, INFOSET_USER_ACTOR_ID))
        }
    }
}

private enum class ReferenceFilter { ALL, AVAILABLE, UNAVAILABLE }

@Composable
fun ObjectReferencePage(
    restoreOriginId: String? = null,
    vm: ObjectReferenceVM = koinViewModel(),
) {
    val rows by vm.rows.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val toaster = LocalToaster.current
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var filter by remember(restoreOriginId) { mutableStateOf(ReferenceFilter.ALL) }
    var restored by remember(restoreOriginId) { mutableStateOf(restoreOriginId == null) }
    val filteredRows = remember(rows, filter) {
        when (filter) {
            ReferenceFilter.ALL -> rows
            ReferenceFilter.AVAILABLE -> rows.filter { it.resolution.availability == ObjectAvailability.AVAILABLE }
            ReferenceFilter.UNAVAILABLE -> rows.filter { it.resolution.availability != ObjectAvailability.AVAILABLE }
        }
    }
    LaunchedEffect(restoreOriginId, rows.size) {
        if (!restored && restoreOriginId != null) {
            vm.restoreState(restoreOriginId)?.let { state ->
                val restoredFilter = runCatching { ReferenceFilter.valueOf(state.filter.orEmpty()) }
                    .getOrDefault(ReferenceFilter.ALL)
                filter = restoredFilter
                val restoredRows = when (restoredFilter) {
                    ReferenceFilter.ALL -> rows
                    ReferenceFilter.AVAILABLE -> rows.filter {
                        it.resolution.availability == ObjectAvailability.AVAILABLE
                    }
                    ReferenceFilter.UNAVAILABLE -> rows.filter {
                        it.resolution.availability != ObjectAvailability.AVAILABLE
                    }
                }
                val anchorIndex = state.anchor?.let { anchor ->
                    restoredRows.indexOfFirst { it.edge.id == anchor }
                        .takeIf { it >= 0 }
                        ?.plus(2)
                }
                val maxIndex = (restoredRows.size + 1).coerceAtLeast(0)
                val targetIndex = anchorIndex ?: state.scrollIndex.coerceAtMost(maxIndex)
                listState.scrollToItem(targetIndex, state.scrollOffset)
            }
            restored = true
        }
    }
    LaunchedEffect(vm) {
        vm.openRequests.collect { navController.navigateCrossApp(it) }
    }
    LaunchedEffect(vm, toaster) {
        vm.messages.collect { toaster.show(it, type = ToastType.Error) }
    }
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.object_reference_page_title)) },
                navigationIcon = { BackButton() },
                actions = {
                    IconButton(onClick = vm::refresh) {
                        Icon(HugeIcons.Refresh, stringResource(R.string.object_reference_refresh))
                    }
                },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("explanation") {
                Text(
                    stringResource(R.string.object_reference_page_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item("filters") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReferenceFilter.entries.forEach { item ->
                        FilterChip(
                            selected = filter == item,
                            onClick = { filter = item },
                            label = {
                                Text(
                                    when (item) {
                                        ReferenceFilter.ALL -> "全部"
                                        ReferenceFilter.AVAILABLE -> "可打开"
                                        ReferenceFilter.UNAVAILABLE -> "暂不可用"
                                    }
                                )
                            },
                        )
                    }
                }
            }
            if (filteredRows.isEmpty()) {
                item("empty") {
                    Text(stringResource(R.string.object_reference_empty))
                }
            } else {
                items(filteredRows, key = { it.edge.id }) { row ->
                    ObjectReferenceCard(
                        row = row,
                        onOpen = {
                            vm.open(
                                row,
                                NavigationSourceState(
                                    selectedTab = "references",
                                    filter = filter.name,
                                    scrollIndex = listState.firstVisibleItemIndex,
                                    scrollOffset = listState.firstVisibleItemScrollOffset,
                                    anchor = row.edge.id,
                                ),
                                navController.backStackSnapshot(),
                            )
                        },
                        onUnlink = { vm.unlink(row.edge.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ObjectReferenceCard(
    row: ObjectReferenceRow,
    onOpen: () -> Unit,
    onUnlink: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(row.resolution.title, style = MaterialTheme.typography.titleMedium)
                    row.resolution.summary?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                        )
                    }
                }
                IconButton(onClick = onUnlink) {
                    Icon(HugeIcons.Cancel01, stringResource(R.string.object_reference_unlink))
                }
            }
            AssistChip(
                onClick = onOpen,
                enabled = row.resolution.availability == ObjectAvailability.AVAILABLE,
                label = { Text(stringResource(row.resolution.availability.labelRes())) },
            )
            Text(
                "${row.edge.ownerAppId}/${row.edge.ownerObjectType}/${row.edge.ownerObjectId} · ${row.edge.slotKey}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                row.edge.sourceRef().stableKey,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun ObjectAvailability.labelRes(): Int = when (this) {
    ObjectAvailability.AVAILABLE -> R.string.object_reference_available
    ObjectAvailability.UNRESTORED -> R.string.object_reference_unrestored
    ObjectAvailability.DELETED -> R.string.object_reference_deleted
    ObjectAvailability.RESTRICTED -> R.string.object_reference_restricted
    ObjectAvailability.UNSUPPORTED -> R.string.object_reference_unsupported
}
