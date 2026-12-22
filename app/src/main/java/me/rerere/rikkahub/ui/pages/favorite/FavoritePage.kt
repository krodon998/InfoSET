package me.rerere.rikkahub.ui.pages.favorite

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.chat.HitAction
import me.rerere.rikkahub.ui.pages.chat.MessageHit
import me.rerere.rikkahub.ui.pages.chat.rememberMessageHitAction
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.SwipeActionRow
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.pages.software.visual.RoundSearch
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader
import me.rerere.rikkahub.ui.pages.software.visual.SearchTopBar
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import me.rerere.rikkahub.utils.toLocalDateTime
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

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
    val perform = rememberMessageHitAction()
    val chat = koinInject<ChatService>()
    val still = systemReducedMotion()
    var revealed by remember(query, searching, favorites) { mutableStateOf<String?>(null) }
    BackHandler(enabled = revealed != null) { revealed = null }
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
            FavoriteNoticeHost(snackbarHostState)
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
                        still = still,
                        revealed = revealed == item.id,
                        reveal = { open -> revealed = if (open) item.id else null },
                        onCopy = {
                            val hit = MessageHit(item.conversationId.toString(), item.nodeId.toString(), item.messageId?.toString())
                            perform(listOf(hit), HitAction.Copy) {}
                        },
                        onClick = {
                            if (revealed != null) {
                                revealed = null
                                return@SwipeableFavoriteCard
                            }
                            navController.navigate(Screen.HistoryReader(
                                item.conversationId.toString(),
                                item.conversationTitle,
                                item.nodeId.toString(),
                                item.messageId?.toString(),
                            ))
                        },
                        onDelete = {
                            scope.launch {
                                try {
                                    val entity = vm.getEntityByRefKey(item.refKey) ?: return@launch
                                    if (!vm.removeFavorite(item.refKey)) return@launch
                                    chat.setNodeFavorite(item.conversationId, item.nodeId, false)
                                    val result = snackbarHostState.showSnackbar(
                                        message = favoriteRemovedText,
                                        actionLabel = undoText,
                                        withDismissAction = true,
                                    )
                                    if (result == SnackbarResult.ActionPerformed) {
                                        vm.restoreFavorite(entity)
                                        chat.setNodeFavorite(item.conversationId, item.nodeId, true)
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    snackbarHostState.showSnackbar("收藏更新失败，请刷新后重试")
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
internal fun SwipeableFavoriteCard(
    item: NodeFavoriteListItem,
    still: Boolean,
    revealed: Boolean,
    reveal: (Boolean) -> Unit,
    onCopy: () -> Unit,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = if (LocalDarkMode.current) NightPalette else Infoset.palette
    val shape = RoundedCornerShape(22.dp)
    fun copy() {
        reveal(false)
        onCopy()
    }
    fun remove() {
        reveal(false)
        onDelete()
    }
    SwipeActionRow(
        modifier = modifier,
        shape = shape,
        background = palette.accent.copy(if (palette.night) .31f else .50f),
        extent = 96.dp,
        still = still,
        revealed = revealed,
        reveal = reveal,
        actions = {
            IconButton(onClick = ::copy, enabled = revealed) {
                Icon(HugeIcons.Copy01, "复制", Modifier.size(22.dp), tint = palette.ink)
            }
            IconButton(onClick = ::remove, enabled = revealed) {
                Icon(HugeIcons.Delete01, "取消收藏", Modifier.size(22.dp), tint = palette.ink)
            }
        },
    ) { surface ->
        Card(
            onClick = { if (revealed) reveal(false) else onClick() },
            modifier = surface.hairlineGlass(shape, palette, tint = .68f, elevation = 2.dp).semantics {
                customActions = listOf(
                    CustomAccessibilityAction("复制") { copy(); true },
                    CustomAccessibilityAction("取消收藏") { remove(); true },
                )
            },
            shape = shape,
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
}

@Composable
internal fun FavoriteNoticeHost(state: SnackbarHostState) {
    val colors = MaterialTheme.colorScheme
    val dark = LocalDarkMode.current || colors.surface.luminance() < .4f
    SnackbarHost(hostState = state) { data ->
        Snackbar(
            snackbarData = data,
            modifier = Modifier.testTag("favorite.notice"),
            shape = RoundedCornerShape(22.dp),
            containerColor = if (dark) NightPalette.sheet.copy(alpha = 1f) else colors.surfaceContainerHigh,
            contentColor = if (dark) NightPalette.ink else colors.onSurface,
            actionColor = if (dark) NightPalette.accent else colors.primary,
            actionContentColor = if (dark) NightPalette.accent else colors.primary,
            dismissActionContentColor = if (dark) NightPalette.ink2 else colors.onSurfaceVariant,
        )
    }
}
