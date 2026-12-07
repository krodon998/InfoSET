package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.model.softwarePrimaryConversationId
import me.rerere.rikkahub.data.repository.ConversationRepository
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
    val chatService = koinInject<ChatService>()
    val settings = LocalSettings.current
    val windows by remember(repository, owner) {
        repository.getConversationsOfAssistant(owner)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val modes = remember(owner) { mutableStateMapOf<String, ConversationContextMode>() }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }

    val ordinary = remember(windows, primary) {
        windows.filterNot { it.id == primary }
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
                        ).copy(title = title)
                            .updateCurrentMessages(assistant?.presetMessages.orEmpty())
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
            item(key = "primary-window") {
                WindowChoiceRow(
                    title = "主时间线总窗口",
                    subtitle = "总时间线 · 所有可见窗口按真实消息时间汇入",
                    selected = current == primary,
                    mode = modes[primary.toString()] ?: ConversationContextMode.FLOWING,
                    onMode = { toggleMode(primary) },
                    onClick = { onSelect(primary.toString()) },
                )
                HorizontalDivider()
            }

            items(ordinary, key = { it.id.toString() }) { window ->
                WindowChoiceRow(
                    title = window.title.ifBlank { "未命名窗口" },
                    subtitle = if (window.id == current) "当前窗口" else "已有窗口",
                    selected = window.id == current,
                    mode = modes[window.id.toString()] ?: ConversationContextMode.FLOWING,
                    onMode = { toggleMode(window.id) },
                    onClick = { onSelect(window.id.toString()) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun WindowChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    mode: ConversationContextMode,
    onMode: () -> Unit,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onMode) {
                Text(
                    if (mode == ConversationContextMode.FLOWING) "忆脉流动" else "无限制",
                    maxLines = 1,
                )
            }
        }
    }
}
