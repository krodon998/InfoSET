package me.rerere.rikkahub.ui.pages.chat

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.data.model.Folder
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.model.conversationDisplayTitle
import me.rerere.rikkahub.data.model.softwarePrimaryConversationId
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.context.LocalSettings
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
fun ChatWindowPickerPage(
    assistantId: String,
    currentConversationId: String,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val owner = remember(assistantId) { Uuid.parse(assistantId) }
    val current = remember(currentConversationId) { Uuid.parse(currentConversationId) }
    val primary = remember(owner) { softwarePrimaryConversationId(owner) }
    val repository = koinInject<ConversationRepository>()
    val folderRepository = koinInject<FolderRepository>()
    val chatService = koinInject<ChatService>()
    val settings = LocalSettings.current
    val context = LocalContext.current
    val assistantName = settings.assistants.firstOrNull { it.id == owner }?.name
    val windows by remember(repository, owner) {
        repository.getConversationsOfAssistant(owner)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val folders by remember(folderRepository, owner) {
        folderRepository.getFoldersOfAssistant(owner)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val modes = remember(owner) { mutableStateMapOf<String, ConversationContextMode>() }

    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var folderFilter by rememberSaveable(assistantId) { mutableStateOf(WINDOW_FOLDER_ALL) }
    var creatingFolder by remember { mutableStateOf(false) }
    var renamingFolder by remember { mutableStateOf<Folder?>(null) }
    var deletingFolder by remember { mutableStateOf<Folder?>(null) }
    var movingWindow by remember { mutableStateOf<Conversation?>(null) }

    val ordinary = remember(windows, primary) {
        windows.filterNot { it.id == primary }
    }
    val filteredOrdinary = remember(ordinary, folderFilter) {
        filterWindowsByFolder(ordinary, folderFilter)
    }

    LaunchedEffect(windows.map { it.id }) {
        (listOf(primary) + ordinary.map { it.id }).distinct().forEach { id ->
            modes[id.toString()] = repository.conversationContextMode(id, owner)
        }
    }

    fun toggleMode(id: Uuid) {
        scope.launch {
            val key = id.toString()
            val present = modes[key] ?: repository.conversationContextMode(id, owner)
            val next = if (present == ConversationContextMode.FLOWING) {
                ConversationContextMode.UNLIMITED
            } else {
                ConversationContextMode.FLOWING
            }
            chatService.setConversationContextMode(id, next)
            modes[key] = next
        }
    }

    fun selectedFolderForNewWindow(): Uuid? =
        folderFilter.takeUnless { it == WINDOW_FOLDER_ALL || it == WINDOW_FOLDER_UNFILED }
            ?.let { runCatching { Uuid.parse(it) }.getOrNull() }

    if (creating) {
        AlertDialog(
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
                            onSelect(id.toString())
                        }
                    },
                ) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { creating = false }) { Text("取消") }
            },
        )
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
                    Toast.makeText(context, "文件夹里有正在生成的窗口", Toast.LENGTH_SHORT).show()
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

    movingWindow?.let { window ->
        WindowMoveFolderDialog(
            folders = folders,
            currentFolderId = window.folderId,
            onDismiss = { movingWindow = null },
            onMove = { folderId ->
                scope.launch {
                    chatService.moveConversationToFolder(window.id, folderId)
                    movingWindow = null
                }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("选择窗口") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(HugeIcons.ArrowLeft01, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { creating = true }) {
                        Icon(HugeIcons.Add01, contentDescription = "创建新窗口")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            item(key = "folder-bar") {
                WindowFolderBar(
                    folders = folders,
                    selectedKey = folderFilter,
                    onSelect = { folderFilter = it },
                    onCreate = { creatingFolder = true },
                    onRename = { renamingFolder = it },
                    onDelete = { deletingFolder = it },
                )
                HorizontalDivider()
            }

            item(key = "primary-window") {
                WindowChoiceRow(
                    title = conversationDisplayTitle("", assistantName),
                    subtitle = "总时间线 · 所有可见窗口按真实消息时间汇入",
                    selected = current == primary,
                    mode = modes[primary.toString()] ?: ConversationContextMode.FLOWING,
                    onMode = { toggleMode(primary) },
                    onOrganize = null,
                    onClick = { onSelect(primary.toString()) },
                )
                HorizontalDivider()
            }

            items(filteredOrdinary, key = { it.id.toString() }) { window ->
                val folderName = folders.firstOrNull { it.id == window.folderId }?.name
                WindowChoiceRow(
                    title = conversationDisplayTitle(window.title, assistantName),
                    subtitle = listOfNotNull(
                        if (window.id == current) "当前窗口" else "已有窗口",
                        folderName,
                    ).joinToString(" · "),
                    selected = window.id == current,
                    mode = modes[window.id.toString()] ?: ConversationContextMode.FLOWING,
                    onMode = { toggleMode(window.id) },
                    onOrganize = { movingWindow = window },
                    onClick = { onSelect(window.id.toString()) },
                )
                HorizontalDivider()
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun WindowChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    mode: ConversationContextMode,
    onMode: () -> Unit,
    onOrganize: (() -> Unit)?,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            val compact = maxWidth < (if (onOrganize == null) 304.dp else 372.dp) * LocalDensity.current.fontScale
            val summary: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val actions: @Composable () -> Unit = {
                if (onOrganize != null) {
                    TextButton(onClick = onOrganize) { Text("归类") }
                }
                TextButton(onClick = onMode) {
                    Text(if (mode == ConversationContextMode.FLOWING) "忆脉流动" else "无限制")
                }
            }
            if (compact) {
                Column(Modifier.fillMaxWidth()) {
                    summary(Modifier.fillMaxWidth())
                    androidx.compose.foundation.layout.FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) { actions() }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    summary(Modifier.weight(1f))
                    actions()
                }
            }
        }
    }
}
