package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.Folder
import me.rerere.rikkahub.ui.components.ui.setPressFeedback
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import kotlin.uuid.Uuid

internal const val WINDOW_FOLDER_ALL = "__all__"
internal const val WINDOW_FOLDER_UNFILED = "__unfiled__"

internal fun filterWindowsByFolder(
    windows: List<Conversation>,
    filterKey: String,
): List<Conversation> = when (filterKey) {
    WINDOW_FOLDER_ALL -> windows
    WINDOW_FOLDER_UNFILED -> windows.filter { it.folderId == null }
    else -> windows.filter { it.folderId?.toString() == filterKey }
}

/** The destination comes from the folder's entire pin band, even with a title search active. */
internal fun windowDropPosition(band: List<String>, source: String, target: String): Int? {
    if (source == target || source !in band) return null
    return (band.indexOf(target) + 1).takeIf { it > 0 }
}

@Composable
internal fun WindowFolderBar(
    folders: List<Folder>,
    selectedKey: String,
    onSelect: (String) -> Unit,
    onCreate: () -> Unit,
    onRename: (Folder) -> Unit,
    onDelete: (Folder) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item("all") {
            WindowFolderChip(
                label = "全部",
                selected = selectedKey == WINDOW_FOLDER_ALL,
                onClick = { onSelect(WINDOW_FOLDER_ALL) },
            )
        }
        item("unfiled") {
            WindowFolderChip(
                label = "未归类",
                selected = selectedKey == WINDOW_FOLDER_UNFILED,
                onClick = { onSelect(WINDOW_FOLDER_UNFILED) },
            )
        }
        items(folders, key = { it.id.toString() }) { folder ->
            var menu by remember(folder.id) { mutableStateOf(false) }
            Box {
                WindowFolderChip(
                    label = folder.name,
                    selected = selectedKey == folder.id.toString(),
                    onClick = { onSelect(folder.id.toString()) },
                    onLongClick = { menu = true },
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("重命名") },
                        onClick = {
                            menu = false
                            onRename(folder)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("删除文件夹") },
                        onClick = {
                            menu = false
                            onDelete(folder)
                        },
                    )
                }
            }
        }
        item("create") {
            WindowFolderChip(
                label = "＋ 文件夹",
                selected = false,
                onClick = onCreate,
            )
        }
    }
}

@Composable
internal fun WindowFolderChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val touch = remember { MutableInteractionSource() }
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
            .setPressFeedback(touch)
            .combinedClickable(
                interactionSource = touch,
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick
            )
            .semantics { this.selected = selected },
    ) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun WindowFolderNameDialog(
    title: String,
    initialValue: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(title, initialValue) { mutableStateOf(initialValue) }
    SoftwareAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text("文件夹名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                enabled = value.isNotBlank(),
                onClick = { onConfirm(value.trim()) },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun WindowFolderDeleteDialog(
    folder: Folder,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    SoftwareAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除文件夹“" + folder.name + "”？") },
        text = { Text("窗口会移回未归类，聊天记录不会删除。") },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("删除") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun WindowMoveFolderDialog(
    folders: List<Folder>,
    currentFolderId: Uuid? = null,
    title: String = "移动到文件夹",
    onDismiss: () -> Unit,
    onMove: (Uuid?) -> Unit,
) {
    SoftwareAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WindowFolderDestination(
                    label = "未归类",
                    selected = currentFolderId == null,
                    onClick = { onMove(null) },
                )
                folders.forEach { folder ->
                    WindowFolderDestination(
                        label = folder.name,
                        selected = currentFolderId == folder.id,
                        onClick = { onMove(folder.id) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun WindowFolderDestination(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
        }
    }
}
