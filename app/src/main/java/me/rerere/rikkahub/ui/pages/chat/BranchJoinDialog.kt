package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.GitFork
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.model.BranchMetadata
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

@Composable
internal fun BranchActionsDialog(
    title: String,
    canMerge: Boolean,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onMerge: () -> Unit,
) {
    SoftwareAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                SegmentedListItem(
                    onClick = onRename,
                    shapes = ListItemDefaults.segmentedShapes(0, if (canMerge) 2 else 1),
                    leadingContent = { Icon(HugeIcons.Edit01, null) },
                ) { Text("更改分支名") }
                if (canMerge) {
                    SegmentedListItem(
                        onClick = onMerge,
                        shapes = ListItemDefaults.segmentedShapes(1, 2),
                        leadingContent = { Icon(HugeIcons.GitFork, null) },
                    ) { Text("合并分支") }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun BranchJoinDialog(
    current: BranchMetadata,
    relatives: List<BranchMetadata>,
    onDismiss: () -> Unit,
    onMerge: suspend (Uuid, Uuid, String, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable { mutableStateOf(relatives.firstOrNull()?.id?.toString()) }
    var keepCurrent by rememberSaveable { mutableStateOf(true) }
    var name by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val all = relatives + current
    fun label(route: BranchMetadata): String {
        val title = route.title.ifBlank { "主线" }
        return if (all.count { it.title.ifBlank { "主线" } == title } >
            1) {
            "$title · ${route.id.toString().take(6)}"
        } else {
            title
        }
    }
    val other = relatives.find { it.id.toString() == selected }
    SoftwareAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("合并分支") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("选择参与合并的另一条分支")
                relatives.forEach { route ->
                    Row(
                        Modifier.fillMaxWidth().clickable(
                            enabled = !busy
                        ) { selected = route.id.toString() }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = route == other, onClick = null)
                        Text(label(route), Modifier.padding(start = 8.dp))
                    }
                }
                Text("保留为主线", style = MaterialTheme.typography.titleSmall)
                listOfNotNull(current, other).forEach { route ->
                    val isCurrent = route.id == current.id
                    Row(
                        Modifier.fillMaxWidth().clickable(
                            enabled = !busy
                        ) { keepCurrent = isCurrent }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = keepCurrent == isCurrent, onClick = null)
                        Text((if (isCurrent) "当前 · " else "") + label(route), Modifier.padding(start = 8.dp))
                    }
                }
                OutlinedTextField(
                    name, { name = it.take(64) }, enabled = !busy, singleLine = true,
                    label = { Text("合流记录名（选填）") },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
                OutlinedTextField(
                    note,
                    { note = it.take(300) },
                    enabled = !busy,
                    label = { Text("补充摘要（选填）") },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("另一条分支将归档，可从合流记录查看原文。", style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = other != null && !busy, onClick = {
                val target = other ?: return@TextButton
                busy = true
                scope.launch {
                    try {
                        val main = if (keepCurrent) current else target
                        val side = if (keepCurrent) target else current
                        onMerge(main.id, side.id, note, name)
                    } catch (
                        e: CancellationException
                    ) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "合并失败"
                    } finally {
                        busy = false
                    }
                }
            }) { Text("确认合并") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun BranchJoinRecord(
    archive: BranchMetadata,
    owner: String = me.rerere.rikkahub.ui.context.LocalSettings.current.assistantId.toString(),
) {
    val join = archive.join ?: return
    val nav = LocalNavController.current
    var expanded by rememberSaveable(archive.id.toString()) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        TextButton(onClick = { expanded = !expanded }) {
            Text("合流记录 · " + join.label.ifBlank { archive.title.ifBlank { "未命名分支" } } + if (expanded) " ▴" else " ▾")
        }
        TextButton(onClick = {
            nav.navigate(Screen.WindowPreview(owner, join.mainId.toString(), "joins", archive.id.toString()))
        }) { Text("查看记录") }
        if (expanded) {
            val repository: ConversationRepository = koinInject()
            val summary by remember(join) { repository.joinSummary(join) }.collectAsStateWithLifecycle(join.summary)
            Text(summary, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { nav.openChatSurface(Screen.Chat(id = archive.id.toString())) }) { Text("查看归档原文") }
        }
    }
}
