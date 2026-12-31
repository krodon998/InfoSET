package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun MessageEditorPage(
    value: String,
    onChange: (String) -> Unit,
    onClose: () -> Unit,
    canSave: Boolean,
    onSave: () -> Unit,
    busy: Boolean = false,
    error: String? = null,
    onFork: (() -> Unit)? = null,
) {
    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose, enabled = !busy) { Text("取消") }
                    Text("编辑消息", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onSave, enabled = canSave && !busy) { Text("保存") }
                }
                OutlinedTextField(value, onValueChange = onChange, readOnly = busy,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (onFork != null) TextButton(onClick = onFork, enabled = canSave && !busy) { Text("另存为分支") }
            }
        }
    }
}
