package me.rerere.rikkahub.ui.pages.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AssistChip
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.NavigationOriginRecord
import me.rerere.rikkahub.data.repository.NavigationOriginRepository
import me.rerere.rikkahub.data.repository.NavigationSourceState
import me.rerere.rikkahub.data.repository.NavigationTarget
import me.rerere.rikkahub.data.repository.ObjectAvailability
import me.rerere.rikkahub.data.repository.ObjectRef
import me.rerere.rikkahub.data.repository.InfoSetObjectTypes
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository
import me.rerere.rikkahub.ui.context.isSourceOf
import me.rerere.rikkahub.data.repository.sourceRef
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.NavigationRoutes
import me.rerere.rikkahub.ui.pages.mailbox.MailboxLetterPage
import me.rerere.rikkahub.ui.theme.CustomColors
import org.koin.compose.koinInject

@Composable
fun CrossAppRoutePage(
    originId: String,
    restoreFromChildOriginId: String?,
    repository: NavigationOriginRepository = koinInject(),
) {
    var record by remember(originId, restoreFromChildOriginId) { mutableStateOf<NavigationOriginRecord?>(null) }
    var restoredSourceState by remember(originId, restoreFromChildOriginId) {
        mutableStateOf<NavigationSourceState?>(null)
    }
    var unavailable by remember(originId, restoreFromChildOriginId) { mutableStateOf(false) }
    LaunchedEffect(originId, restoreFromChildOriginId) {
        try {
            val current = repository.get(originId, INFOSET_USER_ACTOR_ID)
            val child = restoreFromChildOriginId?.let { repository.get(it, INFOSET_USER_ACTOR_ID) }
            if (current == null || (restoreFromChildOriginId != null && (child == null || !current.isSourceOf(child)))) {
                unavailable = true
            } else {
                restoredSourceState = child?.sourceState
                record = current
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            unavailable = true
        }
    }

    val current = record
    when {
        unavailable -> CrossAppUnavailablePage("来源路径无法恢复")
        current == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        current.destination.route == NavigationRoutes.MAILBOX_LETTER -> {
            val id = current.destination.objectId
            if (id.isNullOrBlank() || current.destination.appId != InfoSetObjectTypes.MAILBOX_APP ||
                current.destination.objectType != InfoSetObjectTypes.MAILBOX_LETTER) {
                CrossAppUnavailablePage("目标缺少有效信件引用")
            } else MailboxLetterPage(id = id, restoredNavigationState = restoredSourceState, referenceOnly = true)
        }
        current.destination.route == NavigationRoutes.OBJECT_DETAIL -> {
            val type = current.destination.objectType
            val id = current.destination.objectId
            if (type == null || id == null) CrossAppUnavailablePage("目标缺少稳定对象引用")
            else CrossAppObjectDetailPage(
                originId = originId,
                ref = ObjectRef(current.destination.appId, type, id),
                currentTarget = current.destination,
                restoredNavigationState = restoredSourceState,
            )
        }
        else -> CrossAppUnavailablePage("当前版本无法打开这个目标")
    }
}

@Composable
private fun CrossAppObjectDetailPage(
    originId: String,
    ref: ObjectRef,
    currentTarget: NavigationTarget,
    restoredNavigationState: NavigationSourceState?,
    repository: ObjectReferenceRepository = koinInject(),
    navigationOriginRepository: NavigationOriginRepository = koinInject(),
) {
    var title by remember(ref) { mutableStateOf("正在读取…") }
    var summary by remember(ref) { mutableStateOf<String?>(null) }
    var availability by remember(ref) { mutableStateOf<ObjectAvailability?>(null) }
    var childResolutions by remember(ref) { mutableStateOf<List<Pair<ObjectRef, String>>>(emptyList()) }
    var childError by remember(ref) { mutableStateOf<String?>(null) }
    val childEdges by repository.observeOwnerEdges(ref, INFOSET_USER_ACTOR_ID).collectAsState(initial = emptyList())
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState(
        initialFirstVisibleItemIndex = restoredNavigationState?.scrollIndex ?: 0,
        initialFirstVisibleItemScrollOffset = restoredNavigationState?.scrollOffset ?: 0,
    )
    LaunchedEffect(ref) {
        runCatching { repository.resolve(ref, INFOSET_USER_ACTOR_ID) }
            .onSuccess {
                title = it.title
                summary = it.summary
                availability = it.availability
            }
            .onFailure {
                title = "对象暂不可用"
                summary = it.message
            }
    }
    LaunchedEffect(childEdges) {
        childResolutions = childEdges.mapNotNull { edge ->
            val child = edge.sourceRef()
            runCatching { repository.resolve(child, INFOSET_USER_ACTOR_ID) }.getOrNull()
                ?.takeIf { it.availability == ObjectAvailability.AVAILABLE }
                ?.let { child to it.title }
        }
    }
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(title) },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(ref.stableKey, style = MaterialTheme.typography.labelMedium)
                    Text(availability?.name?.lowercase() ?: "loading")
                    summary?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    childError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
            items(childResolutions.size) { index ->
                val (child, childTitle) = childResolutions[index]
                AssistChip(
                    onClick = {
                        scope.launch {
                            runCatching {
                                navigationOriginRepository.create(
                                    actorId = INFOSET_USER_ACTOR_ID,
                                    source = currentTarget,
                                    sourceState = NavigationSourceState(
                                        selectedTab = "attachments",
                                        scrollIndex = listState.firstVisibleItemIndex,
                                        scrollOffset = listState.firstVisibleItemScrollOffset,
                                        anchor = child.stableKey,
                                    ),
                                    destination = NavigationRoutes.destination(child),
                                    parentOriginId = originId,
                                    requestingActorId = INFOSET_USER_ACTOR_ID,
                                )
                            }.onSuccess { navController.navigateCrossApp(it.entity.id) }
                                .onFailure { childError = it.message ?: "附件无法打开" }
                        }
                    },
                    label = { Text(childTitle) },
                )
            }
        }
    }
}

@Composable
private fun CrossAppUnavailablePage(message: String) {
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("路径不可用") },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
