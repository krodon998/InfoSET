package me.rerere.rikkahub.ui.pages.chat

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.FavouriteCircle
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.rikkahub.ui.components.message.MultiSelectIcon
import me.rerere.rikkahub.ui.components.message.OrbitAction
import me.rerere.rikkahub.ui.components.message.OrbitContact
import me.rerere.rikkahub.ui.components.message.OrbitEffect
import me.rerere.rikkahub.ui.components.message.OrbitHost
import me.rerere.rikkahub.ui.components.message.OrbitMenu
import me.rerere.rikkahub.ui.components.message.observeOrbit
import me.rerere.rikkahub.ui.pages.search.SearchSelection
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import androidx.paging.filter
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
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
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.MoreVertical
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.View
import me.rerere.hugeicons.stroke.ViewOff
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.archive.archiveProvenance
import me.rerere.rikkahub.data.archive.displayTime
import me.rerere.rikkahub.data.archive.normalizeChatGptDisplayArtifacts
import me.rerere.rikkahub.data.archive.normalizeGitHubArchiveMarkdownEnvelope
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.data.model.Folder
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.model.conversationDisplayTitle
import me.rerere.rikkahub.data.model.effectiveContextTokenBudget
import me.rerere.rikkahub.data.model.narrationWindow
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.orderedWindows
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.components.ai.GlassSurface
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.components.message.ChatBubbleGap
import me.rerere.rikkahub.ui.components.message.ChatBubbleText
import me.rerere.rikkahub.ui.components.richtext.FoldableMessageText
import me.rerere.rikkahub.ui.components.message.ChatMessageBubble
import me.rerere.rikkahub.ui.components.message.ChatSpeakerGap
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.setPressFeedback
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.history.HistoryVM
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.dockPowerLimited
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.RoundSearch
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader
import me.rerere.rikkahub.ui.pages.software.visual.SearchTopBar
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.ui.components.Tooltip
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
fun WindowPreviewPage(
    assistantId: String,
    vm: HistoryVM = koinViewModel(),
    route: Screen.WindowPreview = Screen.WindowPreview(assistantId),
) {
    val nav = LocalNavController.current
    var section by rememberSaveable(route) { mutableStateOf(route.section) }
    androidx.compose.animation.Crossfade(targetState = section == null, label = "窗口与档案") { active ->
        if (!active) {
            WindowArchive(route, section ?: "windows", vm, { section = it }, { section = null })
        } else {
            WindowBrowser(assistantId, route.currentId, nav::popBackStack, vm = vm, openArchive = { section = "windows" })
        }
    }
}

@Composable
internal fun WindowBrowser(
    assistantId: String,
    currentConversationId: String? = null,
    onBack: () -> Unit,
    onSelect: ((String, Boolean) -> Unit)? = null,
    vm: HistoryVM = koinViewModel(),
    openArchive: (() -> Unit)? = null,
) {
    val picker = onSelect != null
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var searching by rememberSaveable(assistantId) { mutableStateOf(false) }
    var query by rememberSaveable(assistantId) { mutableStateOf("") }
    var more by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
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
    val primary = remember(owner, windows) {
        val trusted = context.readStringPreference("infoset.primaryConversationIdV2.$owner")
            ?.let { runCatching { Uuid.parse(it) }.getOrNull() }
        windows.narrationWindow(owner, trusted)
    }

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

    val saved = settings.windowOrder[assistantId].orEmpty()
    val folderWindows = remember(windows, folderFilter, saved, primary, hidden, picker) {
        filterWindowsByFolder(orderedWindows(windows.filterNot {
            it.id == primary || it.config?.branchJoin != null || (!picker && it.id.toString() in hidden)
        }, saved), folderFilter)
    }
    val visibleWindows = remember(folderWindows, query, assistantName) {
        folderWindows.filter {
            conversationDisplayTitle(
                it.title,
                assistantName
            ).contains(query.trim(), ignoreCase = true)
        }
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

    val single = selected.singleOrNull()?.let { id -> visibleWindows.firstOrNull { it.id.toString() == id } }
    val primaryTitle = conversationDisplayTitle("", assistantName)
    var editingBudget by remember { mutableStateOf<Uuid?>(null) }
    editingBudget?.let { id ->
        val config = windows.firstOrNull { it.id == id }?.config
        TokenBudgetDialog(
            config?.windowTokenBudget,
            { editingBudget = null },
            settings.assistants.firstOrNull { it.id == owner }?.effectiveContextTokenBudget() ?: 48_000,
            config?.contextMode == ConversationContextMode.UNLIMITED,
        ) { tokens, unlimited ->
            scope.launch {
                val mode = if (unlimited) ConversationContextMode.UNLIMITED else ConversationContextMode.FLOWING
                chatService.setConversationContextMode(id, mode, tokens)
                editingBudget = null
                selected = arrayListOf()
            }
        }
    }
    fun leaveSelection() {
        selected = arrayListOf()
        more = false
        menu = false
        sorting = false
    }
    fun back() {
        when {
            selecting -> leaveSelection()
            searching -> {
                searching = false
                query = ""
            }
            else -> onBack()
        }
    }
    LaunchedEffect(windowIds, selected) {
        if (loadedWindows != null && !confirmDelete) {
            val ids = windowIds.toSet()
            if (selected.any { it !in ids }) selected = ArrayList(selected.filter { it in ids })
        }
        if (selected.size != 1) sorting = false
        if (!selecting) {
            menu = false
            more = false
        }
    }
    BackHandler(enabled = (searching || selecting) && !confirmDelete) { back() }
    fun selectedFolderForNewWindow(): Uuid? =
        folderFilter.takeUnless { it == WINDOW_FOLDER_ALL || it == WINDOW_FOLDER_UNFILED }
            ?.let { runCatching { Uuid.parse(it) }.getOrNull() }

    val windowGlass = if ((selecting || creating) && Build.VERSION.SDK_INT >= 33 &&
        !systemReducedMotion() && !dockPowerLimited()) {
        rememberHazeState()
    } else {
        null
    }
    if (creating) {
        AlertDialog(
            modifier = Modifier.windowMenuGlass(windowGlass, 30),
            shape = RoundedCornerShape(30.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(
                alpha = if (windowGlass != null) .46f else .97f
            ),
            tonalElevation = 0.dp,
            onDismissRequest = { creating = false },
            title = { Text("创建新窗口") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("窗口名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = {
                        val title = newName.trim()
                        val id = Uuid.random()
                        val assistant = settings.assistants.firstOrNull { it.id == owner }
                        val created = Conversation.ofId(
                            id = id,
                            assistantId = owner,
                            newConversation = true,
                        ).copy(
                            title = title,
                            folderId = selectedFolderForNewWindow(),
                        ).updateCurrentMessages(assistant?.presetMessages.orEmpty())
                            .bindConfig(settings)
                        scope.launch {
                            repository.insertConversation(created)
                            creating = false
                            newName = ""
                            if (onSelect != null) {
                                onSelect(id.toString(), false)
                            } else {
                                nav.openChatSurface(Screen.Chat(id.toString()))
                            }
                        }
                    },
                ) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { creating = false }) { Text("取消") }
            },
        )
    }

    fun reorder(window: Conversation, position: Int, band: List<String>) {
        if (changing) return
        changing = true
        scope.launch {
            try {
                vm.moveWindow(owner, window.id, position, band)
                leaveSelection()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Toast.makeText(context, "窗口列表已变动，请重新排序", Toast.LENGTH_SHORT).show()
            } finally {
                changing = false
            }
        }
    }

    if (sorting && single != null) {
        val band = folderWindows.filter { it.isPinned == single.isPinned }.map { it.id.toString() }
        val index = band.indexOf(single.id.toString()) + 1
        var place by remember(single.id, band) { mutableStateOf(index.toString()) }
        val target = place.toIntOrNull() ?: 0
        SoftwareAlertDialog(
            onDismissRequest = { sorting = false },
            title = { Text(if (single.isPinned) "置顶窗口排序" else "窗口排序") },
            text = {
                Column {
                    OutlinedTextField(
                        value = place,
                        onValueChange = { place = it.filter(Char::isDigit).take(8) },
                        label = { Text("移到第几位 · 1 至 " + band.size) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { place = "1" }) { Text("最前") }
                        TextButton(onClick = { place = band.size.toString() }) { Text("最后") }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !changing && target in 1..band.size, onClick = {
                    reorder(single, target, band)
                }) { Text("移动") }
            },
            dismissButton = { TextButton(onClick = { sorting = false }) { Text("取消") } },
        )
    }
    Scaffold(
        topBar = {
            Column {
                SearchHeader(searching && !selecting) { expanded ->
                    if (expanded) {
                        SearchTopBar {
                            SearchCapsule(
                                query,
                                { query = it },
                                "搜索窗口",
                                ::back,
                                active = searching && !selecting,
                                submit = { nav.navigate(Screen.MessageSearch(initialQuery = query)) },
                            )
                        }
                    } else {
                        TopAppBar(
                            navigationIcon = {
                                IconButton(onClick = { back() }) {
                                    Icon(
                                        if (selecting) HugeIcons.Cancel01 else HugeIcons.ArrowLeft01,
                                        stringResource(R.string.back)
                                    )
                                }
                            },
                            title = {
                                when {
                                    selecting -> Text("已选 " + selected.size, maxLines = 1)
                                    else -> Text(if (picker) "选择窗口" else "窗口与档案", maxLines = 1)
                                }
                            },
                            actions = {
                                if (selecting) {
                                    TextButton(onClick = { selected = toggledWindowSelection(selected, windowIds) }) {
                                        Text(if (allSelected) "取消全选" else "全选")
                                    }
                                } else {
                                    SoftwareVisualHost { RoundSearch("搜索窗口") { searching = true } }
                                    WindowAction("创建新窗口", HugeIcons.Add01) { creating = true }
                                }
                            },
                        )
                    }
                }
                if (openArchive != null && !selecting && !searching) {
                    ArchiveTabs(active = true, current = {}, archive = openArchive)
                }
            }
        },
        bottomBar = {
            if (selecting) {
                WindowFloatingActions(windowGlass) {
                    WindowAction("归类", HugeIcons.Folder01, !changing) {
                        movingWindowIds =
                            selected.map { Uuid.parse(it) }
                    }
                    if (single != null) {
                        WindowAction("重命名", HugeIcons.Edit01, !changing) {
                            val target = single
                            renameId = target.id.toString()
                            renameTitle = target.title
                        }
                    }
                    val canHide = selected.any { it !in hidden }
                    val canRestore = selected.any { it in hidden }
                    Box {
                        WindowAction(
                            when {
                                canHide && canRestore -> "隐藏或恢复"
                                canHide -> "隐藏"
                                else -> "恢复"
                            },
                            if (canHide) HugeIcons.ViewOff else HugeIcons.View,
                            !changing
                        ) {
                            if (canHide && canRestore) menu = true else applyVisibility(canHide)
                        }
                        DropdownMenu(
                            expanded = menu,
                            onDismissRequest = { menu = false },
                            modifier = Modifier.windowMenuGlass(windowGlass, 22),
                            shape = RoundedCornerShape(22.dp),
                            border = BorderStroke(.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .6f)),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                                alpha = if (windowGlass != null) .14f else .91f
                            ),
                        ) {
                            DropdownMenuItem(text = { Text("隐藏") }, onClick = { applyVisibility(true) })
                            DropdownMenuItem(text = { Text("恢复") }, onClick = { applyVisibility(false) })
                        }
                    }
                    if (single != null) {
                        Box {
                            WindowAction("更多操作", HugeIcons.MoreVertical, !changing) { more = true }
                            DropdownMenu(
                                expanded = more,
                                onDismissRequest = { more = false },
                                modifier = Modifier.windowMenuGlass(windowGlass, 22),
                                shape = RoundedCornerShape(22.dp),
                                border = BorderStroke(
                                    .8.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = .6f)
                                ),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                                    alpha = if (windowGlass != null) .14f else .91f
                                ),
                            ) {
                                val flowing = single.config?.contextMode != ConversationContextMode.UNLIMITED
                                DropdownMenuItem(
                                    text = { Text(if (flowing) "忆脉流动 · 调整长度" else "无限制 · 调整上下文") },
                                    onClick = {
                                        more = false
                                        editingBudget = single.id
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (single.isPinned) "取消置顶" else "置顶") },
                                    onClick = {
                                        vm.togglePinStatus(single.id)
                                        leaveSelection()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("快速排序") },
                                    enabled = !changing,
                                    onClick = {
                                        more = false
                                        sorting = true
                                    }
                                )
                                DropdownMenuItem(text = { Text("阅读记录") }, onClick = {
                                    leaveSelection()
                                    nav.navigate(Screen.HistoryReader(single.id.toString(), single.title))
                                })
                            }
                        }
                    }
                    WindowAction("删除", HugeIcons.Delete01, !changing, destructive = true) { confirmDelete = true }
                }
            }
        },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        WindowDragList(
            modifier = Modifier.fillMaxSize().padding(
                top = padding.calculateTopPadding(),
                start = padding.calculateStartPadding(direction),
                end = padding.calculateEndPadding(direction)
            ).then(if (windowGlass != null) Modifier.hazeSource(windowGlass) else Modifier),
            bottomSpace = padding.calculateBottomPadding(),
            windows = visibleWindows,
            folder = folderWindows,
            canSort = !selecting && !changing,
            onSelect = { if (!changing) toggle(it) },
            onDrop = ::reorder,
            row = { window, lifted ->
                val id = window.id.toString()
                val title = conversationDisplayTitle(window.title, assistantName)
                WindowChoiceRow(
                    title = title,
                    subtitle = folders.firstOrNull { it.id == window.folderId }?.name ?: "未归类",
                    selected = if (selecting) id in selected else id == currentConversationId,
                    lifted = lifted,
                    selecting = selecting,
                    pinned = window.isPinned,
                    timelineHidden = id in hidden,
                    onClick = {
                        when {
                            selecting -> toggle(id)
                            onSelect != null -> onSelect(id, false)
                            else -> nav.navigate(Screen.HistoryReader(id, title))
                        }
                    },
                    onLongClick = { toggle(id) },
                )
            }
        ) {
            item(key = "window-folder-bar") {
                WindowFolderBar(
                    folders = folders,
                    selectedKey = folderFilter,
                    onSelect = {
                        folderFilter = it
                        leaveSelection()
                    },
                    onCreate = { creatingFolder = true },
                    onRename = { renamingFolder = it },
                    onDelete = { deletingFolder = it },
                )
            }
            if (searching && !selecting) {
                item(key = "search-messages") {
                    TextButton(
                        onClick = { nav.navigate(Screen.MessageSearch(initialQuery = query)) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("搜索消息正文") }
                }
            }
            val main = windows.find { it.id == primary }
            if (loadedWindows != null && !selecting && (primaryTitle + " 主时间线").contains(query.trim(), ignoreCase = true)) {
                item(key = "primary-window") {
                    WindowChoiceRow(
                        title = primaryTitle,
                        subtitle = "主时间线",
                        selected = currentConversationId == primary.toString(),
                        mode = main?.config?.contextMode ?: ConversationContextMode.FLOWING,
                        onMode = { editingBudget = primary },
                        onClick = {
                            if (onSelect != null) {
                                onSelect(primary.toString(), true)
                            } else {
                                nav.openChatSurface(Screen.Chat(primary.toString(), unifiedTimeline = true))
                            }
                        },
                    )
                }
            }
            if (loadedWindows == null) {
                item {
                    Box(
                        Modifier.fillMaxWidth().padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) { CircularProgressIndicator() }
                }
            } else if (visibleWindows.isEmpty()) {
                item { Text(if (query.isBlank()) "这个文件夹里暂无聊天窗口" else "未找到匹配的窗口", modifier = Modifier.padding(12.dp)) }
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
        SoftwareAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除选中的 " + selected.size + " 个窗口？") },
            text = { Text("这些窗口及其中的聊天记录会一起删除。") },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("window.delete.confirm"),
                    onClick = {
                        val removingCurrent = currentConversationId != null && currentConversationId in selected
                        val ids = selected.map { Uuid.parse(it) }
                        confirmDelete = false
                        changing = true
                        scope.launch {
                            try {
                                chatService.deleteSelectedWindows(owner, ids, java.util.UUID.randomUUID(), "UI")
                                leaveSelection()
                                if (removingCurrent) onSelect?.invoke(primary.toString(), true)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (error: Exception) {
                                Toast.makeText(context, "删除未完成，请检查所选窗口", Toast.LENGTH_SHORT).show()
                            } finally {
                                changing = false
                            }
                        }
                    },
                ) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }

    renameId?.let { id ->
        SoftwareAlertDialog(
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

// Menus and the new-window dialog have separate roots. Use the list as their
// explicit source, never the menu's own content or a screen capture.
@Composable
private fun Modifier.windowMenuGlass(backdrop: HazeState?, radius: Int): Modifier {
    if (backdrop == null) return this
    val shape = RoundedCornerShape(radius.dp)
    return clip(shape).chatSurfaceGlass(backdrop, MaterialTheme.colorScheme.surface, shape, GlassSurface.Menu)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun WindowFloatingActions(backdrop: HazeState?, inline: Boolean = false, actions: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val still = systemReducedMotion()
    val entrance = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(still) {
        if (still) entrance.snapTo(1f) else entrance.animateTo(1f, spring(.82f, 430f))
    }
    Box(
        Modifier.fillMaxWidth().then(if (inline) Modifier else Modifier.navigationBarsPadding()).padding(
            start = 10.dp,
            end = 10.dp,
            top = 10.dp,
            bottom = if (inline) 8.dp else 27.dp
        ),
        contentAlignment = Alignment.Center
    ) {
        val shape = RoundedCornerShape(32.dp)
        Surface(
            modifier = Modifier.widthIn(max = 368.dp).graphicsLayer {
                translationY = (1f - entrance.value) * 14.dp.toPx()
                alpha = entrance.value.coerceIn(0f, 1f)
            },
            color = colors.surfaceContainerHigh.copy(alpha = if (backdrop != null) .055f else .78f),
            shape = shape,
            contentColor = colors.onSurface,
            shadowElevation = 9.dp,
            border = BorderStroke(
                1.dp,
                Brush.linearGradient(
                    listOf(Color.White.copy(alpha = .76f), colors.primary.copy(alpha = .23f), colors.surface)
                )
            )
        ) {
            val glass = Modifier.windowMenuGlass(backdrop, 32)
            FlowRow(
                modifier = glass.background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = .085f),
                            colors.surface.copy(alpha = .045f),
                            colors.primary.copy(alpha = .04f)
                        )
                    )
                ).padding(horizontal = 6.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalArrangement = Arrangement.Center
            ) { actions() }
        }
    }
}

@Composable
private fun WindowAction(
    label: String,
    icon: ImageVector,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    Tooltip(tooltip = { Text(label) }) {
        val press = remember { MutableInteractionSource() }
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.setPressFeedback(press),
            interactionSource = press
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
fun HistoryReaderPage(route: Screen.HistoryReader) {
    key(route) {
        if (route.nodeId == null) {
            ReaderContent(route, null)
        } else {
            val selection = remember { SearchSelection() }
            val actions = ReaderActions(selection, rememberMessageHitAction())
            SoftwareVisualHost {
                OrbitHost(systemReducedMotion()) { ReaderContent(route, actions) }
            }
        }
    }
}

/** Only keep stable source keys across paging. Execution rechecks the exact version in storage. */
internal class ReaderActions(
    val selection: SearchSelection,
    val run: (List<MessageHit>, HitAction, () -> Unit) -> Unit,
) {
    fun apply(action: HitAction, order: Sequence<String>) {
        val requested = selection.hits
        val remaining = requested.associateBy { it.node }.toMutableMap()
        val ordered = buildList {
            for (id in order) {
                remaining.remove(id)?.let { add(it) }
                if (remaining.isEmpty()) break
            }
            // A refreshed page can temporarily evict a selected version. Keep its exact key.
            addAll(remaining.values)
        }
        run(ordered, action) {
            if (selection.hits == requested) selection.clear()
        }
    }
}

@Composable
private fun ReaderContent(route: Screen.HistoryReader, actions: ReaderActions?) {
    val repository = koinInject<ConversationRepository>()
    val offset by produceState<Int?>(null, route) {
        value = route.nodeId?.let { repository.readerOffset(route.conversationId, it) } ?: 0
    }
    val selecting = actions != null && actions.selection.hits.isNotEmpty()
    BackHandler(enabled = selecting) { actions?.selection?.clear() }
    val start = offset
    if (start == null) {
        Scaffold(topBar = { ReaderBar(route.title.ifBlank { "聊天记录" }) }) { padding ->
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        return
    }
    val rows = remember(route, start) {
        repository.readerPages(
            route.conversationId,
            start,
            includeSearchTarget = route.nodeId != null
        ).map { page ->
            page.filter { node ->
                val target = node.messages.firstOrNull { it.id.toString() == route.messageId }
                val exact = route.messageId != null && route.nodeId == node.id.toString()
                val message = target ?: if (exact) null else node.messages.getOrNull(node.selectIndex)
                message != null && !message.isPermanentlyDeleted && message.role != MessageRole.TOOL &&
                    (target != null || !message.isHiddenFromTimeline)
            }
        }
    }.collectAsLazyPagingItems()
    Scaffold(topBar = {
        if (actions != null && selecting) {
            fun submit(action: HitAction) {
                actions.apply(action, rows.itemSnapshotList.items.asSequence().map { it.id.toString() })
            }
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = actions.selection::clear) { Icon(HugeIcons.Cancel01, "取消多选") }
                },
                title = { Text("已选 ${actions.selection.hits.size} 条", maxLines = 1) },
                actions = {
                    IconButton(onClick = { submit(HitAction.Copy) }) { Icon(HugeIcons.Copy01, "复制") }
                    IconButton(onClick = { submit(HitAction.Favorite) }) { Icon(HugeIcons.FavouriteCircle, "收藏") }
                },
                colors = CustomColors.topBarColors,
            )
        } else ReaderBar(route.title.ifBlank { "聊天记录" })
    }) { padding ->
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
        FadingColumn(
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
                    val prior = if (index == 0) null else rows.peek(index - 1)?.currentMessage
                    if (prior != null && prior.role != (target ?: node.currentMessage).role) {
                        androidx.compose.foundation.layout.Spacer(
                            Modifier.padding(top = ChatSpeakerGap - ChatBubbleGap)
                        )
                    }
                    val message = target ?: node.currentMessage
                    HistoryMessage(message, focused = target != null, partId = route.partId,
                        actions = actions, hit = actions?.let {
                            MessageHit(route.conversationId, node.id.toString(), message.id.toString())
                        })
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
internal fun HistoryMessage(
    raw: UIMessage, focused: Boolean = false, partId: String? = null,
    actions: ReaderActions? = null, hit: MessageHit? = null,
) {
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
            ReaderBubble(
                role = raw.role, fill = fill.copy(alpha = display.bubbleOpacity),
                focused = focused, hit = hit, actions = actions, groupIndex = groupIndex,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(ChatBubbleGap)) {
                    group.forEach { (index, content) ->
                        val color = if (partId != null && message.partIdAt(index).toString() == partId) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                        if (content.length > 6000 && message.parts[index] is UIMessagePart.Text) {
                            FoldableMessageText(content, raw.id.toString() + "/" + index) {
                                val pages = remember(content) {
                                    buildList<String> {
                                        var start = 0
                                        while (start < content.length) {
                                            var end = minOf(start + 1800, content.length)
                                            if (end < content.length && content[end - 1].isHighSurrogate()) end--
                                            add(content.substring(start, end))
                                            start = end
                                        }
                                    }
                                }
                                var page by remember(raw.id, index, content) { mutableStateOf(0) }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton({ page-- }, enabled = page > 0) { Text("上一段") }
                                    Text("${page + 1} / ${pages.size}")
                                    TextButton({ page++ }, enabled = page < pages.lastIndex) { Text("下一段") }
                                }
                                Text(pages[page], color = color)
                            }
                        } else if (message.parts[index] is UIMessagePart.Text) {
                            ChatBubbleText(
                                content,
                                sourceId = raw.id.toString(),
                                onClickCitation = {},
                                style = MaterialTheme.typography.bodyMedium.copy(color = color),
                            )
                        } else {
                            Text(content, color = color)
                        }
                    }
                    if (groupIndex == groups.lastIndex) {
                        Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (hit != null && actions != null && hit in actions.selection.hits) {
                                Icon(HugeIcons.Tick01, "已选中", modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary)
                            }
                            Text(
                                raw.archiveProvenance("").displayTime(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .72f),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Each visible segment anchors the orbit. Selection and copying address the whole message. */
@Composable
internal fun ReaderBubble(
    role: MessageRole,
    fill: Color,
    focused: Boolean,
    hit: MessageHit?,
    actions: ReaderActions?,
    groupIndex: Int,
    content: @Composable () -> Unit,
) {
    if (hit == null || actions == null) {
        ChatMessageBubble(role = role, color = fill, showBubble = true, highlighted = focused, content = content)
        return
    }
    val selection = actions.selection
    val contact = remember(hit, groupIndex) { OrbitContact() }
    val open = selection.menuOwner === contact
    val choosing = selection.hits.isNotEmpty()
    val checked = hit in selection.hits
    fun close() {
        contact.active = false
        contact.finger = null
        if (selection.menuOwner === contact) selection.menuOwner = null
    }
    DisposableEffect(contact, selection) { onDispose { close() } }
    ChatMessageBubble(
        role = role, color = fill, showBubble = true, highlighted = if (choosing) checked else focused,
        modifier = Modifier.observeOrbit(contact).semantics { if (choosing) selected = checked },
        onClick = if (choosing) ({ selection.toggle(hit) }) else null,
        onLongClick = {
            if (choosing) selection.toggle(hit)
            else if (selection.menuOwner == null) {
                contact.open()
                selection.menuOwner = contact
            }
        },
    ) {
        if (open) {
            OrbitMenu(
                core = OrbitAction(OrbitEffect.Copy, HugeIcons.Copy01, "复制") {
                    actions.run(listOf(hit), HitAction.Copy) {}
                },
                satellites = listOf(
                    OrbitAction(OrbitEffect.Save, HugeIcons.FavouriteCircle, "收藏") {
                        actions.run(listOf(hit), HitAction.Favorite) {}
                    },
                    OrbitAction(OrbitEffect.Select, MultiSelectIcon, "多选") { selection.toggle(hit) },
                ),
                dismiss = ::close, contact = contact,
            )
        }
        content()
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
