package me.rerere.rikkahub.ui.pages.favorite

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.SwipeToDelete
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.RoundSearch
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader
import me.rerere.rikkahub.ui.pages.software.visual.SearchTopBar
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.toLocalDateTime
import org.koin.androidx.compose.koinViewModel
import java.time.Instant

@Composable
fun FavoritePage(vm: FavoriteVM = koinViewModel()) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val favorites = vm.nodeFavorites.collectAsStateWithLifecycle().value
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    fun closeSearch() {
        searching = false
        query = ""
    }
    BackHandler(enabled = searching) { closeSearch() }
    val matches = if (searching && query.isNotBlank()) {
        val contents by vm.searchableNodes.collectAsStateWithLifecycle()
        remember(favorites, contents, query) {
            val term = query.trim()
            favorites.mapNotNull { item ->
                val (title, body) = contents[item.refKey] ?: return@mapNotNull null
                val index = body.indexOf(term, ignoreCase = true)
                if (index < 0 && !title.contains(term, ignoreCase = true)) return@mapNotNull null
                val start = (index - 32).coerceAtLeast(0)
                item.copy(
                    conversationTitle = title,
                    preview = body.substring(start, (start + 160).coerceAtMost(body.length))
                )
            }
        }
    } else {
        favorites
    }
    val favoriteRemovedText = stringResource(R.string.favorite_page_removed)
    val undoText = stringResource(R.string.history_page_undo)

    Scaffold(
        topBar = {
            SearchHeader(searching) { expanded ->
                if (expanded) {
                    SearchTopBar {
                        SearchCapsule(
                            query,
                            { query = it },
                            "搜索收藏的消息",
                            ::closeSearch,
                            active = searching,
                            closeLabel = "关闭搜索",
                        )
                    }
                } else {
                    LargeFlexibleTopAppBar(
                        navigationIcon = {
                            BackButton()
                        },
                        title = {
                            Text(stringResource(R.string.favorite_page_title))
                        },
                        actions = {
                            SoftwareVisualHost { RoundSearch("搜索收藏") { searching = true } }
                        },
                        scrollBehavior = scrollBehavior,
                        colors = CustomColors.topBarColors,
                    )
                }
            }
        },
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState)
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            if (matches.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (query.isNotBlank()) R.string.search_page_no_results else R.string.favorite_page_no_favorites
                        ),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                    )
                }
                return@Column
            }

            LazyColumn(
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(matches, key = { it.id }) { item ->
                    SwipeableFavoriteCard(
                        item = item,
                        onClick = {
                            navController.navigate(Screen.HistoryReader(
                                item.conversationId.toString(),
                                item.conversationTitle,
                                item.nodeId.toString()
                            ))
                        },
                        onDelete = {
                            scope.launch {
                                val entity = vm.getEntityByRefKey(item.refKey) ?: return@launch
                                vm.removeFavorite(item.refKey)
                                val result = snackbarHostState.showSnackbar(
                                    message = favoriteRemovedText,
                                    actionLabel = undoText,
                                    withDismissAction = true,
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    vm.restoreFavorite(entity)
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .animateItem(),
                    )
                }
            }
        }
    }
}

@Composable
private fun SwipeableFavoriteCard(
    item: NodeFavoriteListItem,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SwipeToDelete(
        onDelete = onDelete,
        modifier = modifier,
        shape = CardDefaults.shape,
    ) {
        FavoriteCard(
            item = item,
            onClick = onClick,
        )
    }
}

@Composable
private fun FavoriteCard(
    item: NodeFavoriteListItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = CustomColors.cardColorsOnSurfaceContainer,
    ) {
        SelectionContainer {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = item.conversationTitle.ifBlank {
                        stringResource(
                            R.string.favorite_page_untitled_conversation
                        )
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                )
                val dateText = Instant.ofEpochMilli(item.createdAt).toLocalDateTime()
                Text(
                    text = item.preview,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = dateText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}
