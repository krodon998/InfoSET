package me.rerere.rikkahub.ui.pages.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.NavigationOriginRecord
import me.rerere.rikkahub.data.repository.NavigationOriginRepository
import me.rerere.rikkahub.data.repository.NavigationSourceState
import me.rerere.rikkahub.data.repository.ObjectAvailability
import me.rerere.rikkahub.data.repository.ObjectRef
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository
import me.rerere.rikkahub.ui.components.nav.BackButton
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
    var record by remember(originId) { mutableStateOf<NavigationOriginRecord?>(null) }
    var restoredSourceState by remember(restoreFromChildOriginId) {
        mutableStateOf<NavigationSourceState?>(null)
    }
    var error by remember(originId) { mutableStateOf<String?>(null) }
    LaunchedEffect(originId, restoreFromChildOriginId) {
        runCatching { repository.get(originId, INFOSET_USER_ACTOR_ID) }
            .onSuccess { record = it }
            .onFailure { error = it.message ?: "路径无法恢复" }
        restoredSourceState = runCatching {
            restoreFromChildOriginId?.let {
                repository.get(it, INFOSET_USER_ACTOR_ID)?.sourceState
            }
        }.onFailure { error = it.message ?: "来源状态无法恢复" }.getOrNull()
    }

    val current = record
    when {
        error != null -> CrossAppUnavailablePage(error.orEmpty())
        current == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        current.destination.route == NavigationRoutes.MAILBOX_LETTER -> {
            val id = current.destination.objectId
            if (id == null) CrossAppUnavailablePage("目标缺少稳定对象 ID")
            else MailboxLetterPage(id = id, restoredNavigationState = restoredSourceState)
        }
        current.destination.route == NavigationRoutes.OBJECT_DETAIL -> {
            val type = current.destination.objectType
            val id = current.destination.objectId
            if (type == null || id == null) CrossAppUnavailablePage("目标缺少稳定对象引用")
            else CrossAppObjectDetailPage(
                ref = ObjectRef(current.destination.appId, type, id),
                restoredNavigationState = restoredSourceState,
            )
        }
        else -> CrossAppUnavailablePage("当前版本无法打开这个目标")
    }
}

@Composable
private fun CrossAppObjectDetailPage(
    ref: ObjectRef,
    restoredNavigationState: NavigationSourceState?,
    repository: ObjectReferenceRepository = koinInject(),
) {
    var title by remember(ref) { mutableStateOf("正在读取…") }
    var summary by remember(ref) { mutableStateOf<String?>(null) }
    var availability by remember(ref) { mutableStateOf<ObjectAvailability?>(null) }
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
                }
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
