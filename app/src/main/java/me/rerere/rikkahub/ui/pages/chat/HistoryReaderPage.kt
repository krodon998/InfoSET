package me.rerere.rikkahub.ui.pages.chat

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.paging.filter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.derivedMessageSegments
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.partIdAt
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.archive.archiveProvenance
import me.rerere.rikkahub.data.archive.displayTime
import me.rerere.rikkahub.data.archive.normalizeChatGptDisplayArtifacts
import me.rerere.rikkahub.data.archive.normalizeGitHubArchiveMarkdownEnvelope
import me.rerere.rikkahub.data.model.Folder
import me.rerere.rikkahub.data.model.conversationDisplayTitle
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.components.message.ChatBubbleGap
import me.rerere.rikkahub.ui.components.message.ChatBubbleText
import me.rerere.rikkahub.ui.components.message.ChatMessageBubble
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.history.ConversationItem
import me.rerere.rikkahub.ui.pages.history.HistorySelectionBar
import me.rerere.rikkahub.ui.pages.history.HistoryVM
import me.rerere.rikkahub.ui.theme.CustomColors
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
private fun ReaderBar(title: String, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { BackButton() },
        actions = { actions() },
        colors = CustomColors.topBarColors,
    )
}

@Composable
fun WindowPreviewPage(assistantId: String, vm: HistoryVM = koinViewModel()) {
    val owner = remember(assistantId) { Uuid.parse(assistantId) }
    val repository = koinInject<ConversationRepository>()
    val folderRepository = koinInject<FolderRepository>()
    val chatService = koinInject<ChatService>()
    val nav = LocalNavController.current
    val loadedWindows by remember(assistantId) {
        repository.getConversationsOfAssistant(owner)
    }.collectAsStateWithLifecycle(initialValue = null)
    val windows = loadedWindows.orEmpty()
    val folders by remember(folderRepository, owner) {
        folderRepository.getFoldersOfAssistant(owner)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings = LocalSettings.current
    val assistantName = settings.assistants.firstOrNull { it.id == owner }?.name
    val hidden = settings.timelineHiddenWindows[assistantId].orEmpty()
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    var folderFilter by rememberSaveable(assistantId) { mutableStateOf(WINDOW_FOLDER_ALL) }
    var creatingFolder by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf<Folder?>(null) }
    var deletingFolder by remember { mutableStateOf<Folder?>(null) }
    var movingWindowIds by remember { mutableStateOf<List<Uuid>?>(null) }

    var changing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var selected by rememberSaveable(assistantId) { mutableStateOf(arrayListOf<String>()) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameTitle by rememberSaveable { mutableStateOf("") }

    val visibleWindows = remember(windows, folderFilter) {
        filterWindowsByFolder(windows, folderFilter)
    }
    val selecting = selected.isNotEmpty()
    val windowIds = visibleWindows.map { it.id.toString() }
    val allSelected = windowSelectionIsAllSelected(selected, windowIds)

    fun toggle(id: String) {
        selected = ArrayList(if (id in selected) selected - id else selected + id)
    }

    fun applyVisibility(hide: Boolean) {
        if (changing) return
        menu = false
        changing = true
        val ids = selected.map { Uuid.parse(it) }.toSet()
        scope.launch {
            try {
                vm.setTimelineHidden(owner, ids, hide)
                selected = arrayListOf()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                android.widget.Toast.makeText(context, "窗口已变动，请重新选择", android.widget.Toast.LENGTH_SHORT).show()
            } finally {
                changing = false
            }
        }
    }

    BackHandler(enabled = selecting && !confirmDelete) { selected = arrayListOf() }

    Scaffold(
        topBar = {
            ReaderBar(if (selecting) "已选 " + selected.size else "所有窗口") {
                if (selecting) {
                    TextButton(onClick = { selected = toggledWindowSelection(selected, windowIds) }) {
                        Text(if (allSelected) "取消全选" else "全选")
                    }
                } else {
                    IconButton(onClick = { nav.navigate(Screen.MessageSearch) }) {
                        Icon(HugeIcons.Search01, contentDescription = "搜索消息")
                    }
                }
            }
        },
        bottomBar = {
            if (selecting) {
                HistorySelectionBar(
                    selectedCount = selected.size,
                    onExit = { selected = arrayListOf() },
                    onDelete = { if (!changing) confirmDelete = true },
                    deleteLabel = "删除",
                    windowActions = {
                        TextButton(
                            enabled = !changing,
                            onClick = { movingWindowIds = selected.map { Uuid.parse(it) } },
                        ) { Text("归类") }
                        if (selected.size == 1) {
                            TextButton(
                                enabled = !changing,
                                onClick = {
                                    val id = selected.single()
                                    windows.firstOrNull { it.id.toString() == id }?.let { target ->
                                        renameId = id
                                        renameTitle = target.title
                                    }
                                },
                            ) { Text("重命名") }
                        }
                    },
                    timelineActions = {
                        val canHide = selected.any { it !in hidden }
                        val canRestore = selected.any { it in hidden }
                        Box {
                            TextButton(enabled = !changing, onClick = {
                                if (canHide && canRestore) menu = true else applyVisibility(canHide)
                            }) {
                                Text(if (canHide && canRestore) {
                                    "隐藏/恢复"
                                } else if (canHide) {
                                    "隐藏"
                                } else {
                                    "恢复"
                                })
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("隐藏") }, onClick = { applyVisibility(true) })
                                DropdownMenuItem(text = { Text("恢复") }, onClick = { applyVisibility(false) })
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "window-folder-bar") {
                WindowFolderBar(
                    folders = folders,
                    selectedKey = folderFilter,
                    onSelect = {
                        folderFilter = it
                        selected = arrayListOf()
                    },
                    onCreate = { creatingFolder = true },
                    onRename = { renamingFolder = it },
                    onDelete = { deletingFolder = it },
                )
            }
            if (loadedWindows == null) {
                item {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (visibleWindows.isEmpty()) {
                item {
                    Text("这个文件夹里暂无聊天窗口", modifier = Modifier.padding(12.dp))
                }
            }
            items(visibleWindows, key = { it.id.toString() }) { window ->
                val id = window.id.toString()
                val title = conversationDisplayTitle(window.title, assistantName)
                ConversationItem(
                    conversation = window,
                    timelineHidden = id in hidden,
                    selected = if (selecting) id in selected else null,
                    onClick = {
                        if (selecting) toggle(id) else nav.navigate(Screen.HistoryReader(id, title))
                    },
                    onLongClick = { toggle(id) },
                    onTogglePin = { vm.togglePinStatus(window.id) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                )
            }
        }
    }

    if (creatingFolder) {
        WindowFolderNameDialog(
            title = "新建窗口文件夹",
            onDismiss = { creatingFolder = false },
            onConfirm = { name ->
                scope.launch {
                    val folder = folderRepository.createFolder(owner, name)
                    folderFilter = folder.id.toString()
                    creatingFolder = false
                }
            },
        )
    }

    renamingFolder?.let { folder ->
        WindowFolderNameDialog(
            title = "重命名文件夹",
            initialValue = folder.name,
            onDismiss = { renamingFolder = null },
            onConfirm = { name ->
                scope.launch {
                    folderRepository.renameFolder(folder.id, name)
                    renamingFolder = null
                }
            },
        )
    }

    deletingFolder?.let { folder ->
        WindowFolderDeleteDialog(
            folder = folder,
            onDismiss = { deletingFolder = null },
            onConfirm = {
                if (chatService.hasGeneratingConversationInFolder(folder.id)) {
                    android.widget.Toast.makeText(context, "文件夹里有正在生成的窗口", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    scope.launch {
                        chatService.deleteFolder(folder.id)
                        if (folderFilter == folder.id.toString()) folderFilter = WINDOW_FOLDER_ALL
                        deletingFolder = null
                    }
                }
            },
        )
    }

    movingWindowIds?.let { ids ->
        WindowMoveFolderDialog(
            folders = folders,
            title = if (ids.size == 1) "移动窗口到文件夹" else "移动 " + ids.size + " 个窗口",
            onDismiss = { movingWindowIds = null },
            onMove = { folderId ->
                scope.launch {
                    ids.forEach { chatService.moveConversationToFolder(it, folderId) }
                    movingWindowIds = null
                    selected = arrayListOf()
                }
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除选中的 " + selected.size + " 个窗口？") },
            text = { Text("这些窗口及其中的聊天记录会一起删除。") },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("window.delete.confirm"),
                    onClick = {
                        vm.deleteConversations(selected.map { Uuid.parse(it) })
                        confirmDelete = false
                        selected = arrayListOf()
                    },
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }

    renameId?.let { id ->
        AlertDialog(
            onDismissRequest = { renameId = null },
            title = { Text("重命名窗口") },
            text = {
                OutlinedTextField(
                    value = renameTitle,
                    onValueChange = { renameTitle = it },
                    singleLine = true,
                    label = { Text("窗口名称") },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameTitle.isNotBlank(),
                    onClick = {
                        vm.renameConversation(Uuid.parse(id), renameTitle)
                        renameId = null
                        selected = arrayListOf()
                    },
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renameId = null }) { Text("取消") } },
        )
    }
}

@Composable
fun HistoryReaderPage(route: Screen.HistoryReader) {
    val repository = koinInject<ConversationRepository>()
    val offset by produceState<Int?>(null, route) {
        value = route.nodeId?.let { repository.readerOffset(route.conversationId, it) } ?: 0
    }
    Scaffold(topBar = { ReaderBar(route.title.ifBlank { "聊天记录" }) }) { padding ->
        val start = offset
        if (start == null) {
            Box(
                Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }
            return@Scaffold
        }
        val rows = remember(route, start) {
            repository.readerPages(
                route.conversationId,
                start,
                includeSearchTarget = route.nodeId != null
            ).map { page ->
                page.filter { node ->
                    val target = node.messages.firstOrNull { it.id.toString() == route.messageId }
                    val message = target ?: node.messages.getOrNull(node.selectIndex)
                    message != null && !message.isPermanentlyDeleted && message.role != MessageRole.TOOL &&
                        (target != null || !message.isHiddenFromTimeline)
                }
            }
        }.collectAsLazyPagingItems()
        val state = rememberLazyListState()
        var anchored by rememberSaveable(route.conversationId, route.nodeId) { mutableStateOf(false) }
        LaunchedEffect(rows.itemSnapshotList, route.nodeId) {
            if (!anchored && route.nodeId != null) {
                val index = rows.itemSnapshotList.items.indexOfFirst { it.id.toString() == route.nodeId }
                if (index >= 0) {
                    state.scrollToItem(index)
                    anchored = true
                }
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).testTag("history.reader"),
            state = state,
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            if (rows.loadState.refresh is LoadState.Loading && rows.itemCount == 0) {
                item {
                    Box(
                        Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) { CircularProgressIndicator() }
                }
            }
            if (rows.loadState.refresh is LoadState.Error) item { TextButton(onClick = rows::retry) { Text("重新加载") } }
            if (rows.loadState.refresh is LoadState.NotLoading && rows.loadState.append.endOfPaginationReached &&
                rows.itemCount == 0) {
                item { Text("暂无消息") }
            }
            items(rows.itemCount, key = rows.itemKey { it.id.toString() }) { index ->
                val node = rows[index]
                if (node != null) {
                    val target = node.messages.firstOrNull { it.id.toString() == route.messageId }
                    HistoryMessage(target ?: node.currentMessage, focused = target != null, partId = route.partId)
                }
            }
            if (rows.loadState.append is LoadState.Error) {
                item {
                    TextButton(onClick = rows::retry) { Text("重新加载后续消息") }
                }
            }
        }
    }
}

@Composable
internal fun HistoryMessage(raw: UIMessage, focused: Boolean = false, partId: String? = null) {
    if (raw.isPermanentlyDeleted || raw.role == MessageRole.TOOL || (raw.isHiddenFromTimeline && !focused)) return
    val message =
        remember(
            raw
        ) { raw.forOrdinaryChat().normalizeGitHubArchiveMarkdownEnvelope().normalizeChatGptDisplayArtifacts() }
    val settings = LocalSettings.current
    val display = settings.displaySetting
    val groups = remember(message, display.assistantMessageBreakMode, display.messageBreakMaxSegments) {
        message.historyBubbleGroups(display.assistantMessageBreakMode, display.messageBreakMaxSegments)
    }
    val user = raw.role == MessageRole.USER
    val fill = if (user) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = ChatBubbleGap / 2)
            .testTag("history.message.${raw.id}"),
        horizontalAlignment = if (user) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(ChatBubbleGap),
    ) {
        groups.forEachIndexed { groupIndex, group ->
            ChatMessageBubble(
                role = raw.role,
                showBubble = true,
                color = fill.copy(alpha = display.bubbleOpacity),
                highlighted = focused,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(ChatBubbleGap)) {
                    group.forEach { (index, content) ->
                        val color = if (partId != null && message.partIdAt(index).toString() == partId) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                        if (message.parts[index] is UIMessagePart.Text) {
                            ChatBubbleText(
                                content,
                                onClickCitation = {},
                                style = MaterialTheme.typography.bodyMedium.copy(color = color),
                            )
                        } else {
                            Text(content, color = color)
                        }
                    }
                    if (groupIndex == groups.lastIndex) {
                        Text(
                            raw.archiveProvenance("").displayTime(),
                            modifier = Modifier.align(Alignment.End),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .72f),
                        )
                    }
                }
            }
        }
    }
}

/** Keep attachment order, source part links and one timestamp per archived message. */
internal fun UIMessage.historyBubbleGroups(
    mode: AssistantMessageBreakMode,
    maxSegments: Int,
): List<List<Pair<Int, String>>> {
    val byPart = if (role == MessageRole.ASSISTANT && mode != AssistantMessageBreakMode.OFF) {
        derivedMessageSegments(mode, maxSegments = maxSegments).groupBy { it.sourcePartIndex }
    } else {
        emptyMap()
    }
    val groups = mutableListOf(mutableListOf<Pair<Int, String>>())
    parts.forEachIndexed { index, part ->
        val segments = byPart[index]
        if (segments != null) {
            segments.forEach { segment ->
                if (segment.index > 0) groups.add(mutableListOf())
                groups.last().add(index to segment.text)
            }
        } else {
            val text = when (part) {
                is UIMessagePart.Text -> part.text
                is UIMessagePart.Image -> "图片"
                is UIMessagePart.Video -> "视频"
                is UIMessagePart.Audio -> "音频"
                is UIMessagePart.Document -> part.fileName
                is UIMessagePart.Notice -> part.text
                else -> return@forEachIndexed
            }
            groups.last().add(index to text)
        }
    }
    return groups
}

internal fun windowSelectionIsAllSelected(selected: Collection<String>, allIds: List<String>): Boolean =
    allIds.isNotEmpty() && selected.isNotEmpty() && allIds.all { it in selected }

internal fun toggledWindowSelection(selected: Collection<String>, allIds: List<String>): ArrayList<String> =
    if (windowSelectionIsAllSelected(selected, allIds)) arrayListOf() else ArrayList(allIds)
