package me.rerere.rikkahub.ui.pages.backup.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.sync.importer.DeepSeekImportScan
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog

@Composable
fun DeepSeekWindowSelectionDialog(
    scan: DeepSeekImportScan,
    selectedIds: Set<String>,
    onSelectedIdsChange: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val allIds = scan.windows.mapTo(linkedSetOf()) { it.sourceConversationId }
    val allSelected = selectedIds.size == allIds.size && selectedIds.containsAll(allIds)
    SoftwareAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_page_import_deepseek_preview_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(
                            R.string.backup_page_import_deepseek_preview_summary,
                            scan.conversations,
                            selectedIds.size,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(
                        onClick = { onSelectedIdsChange(if (allSelected) emptySet() else allIds) },
                    ) {
                        Text(
                            stringResource(
                                if (allSelected) R.string.chat_page_deselect_all else R.string.chat_page_select_all
                            )
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(scan.windows, key = { it.sourceConversationId }) { window ->
                        val checked = window.sourceConversationId in selectedIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { selected ->
                                    onSelectedIdsChange(
                                        if (selected) {
                                            selectedIds + window.sourceConversationId
                                        } else {
                                            selectedIds - window.sourceConversationId
                                        }
                                    )
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = window.title, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = stringResource(
                                        R.string.backup_page_import_deepseek_preview_messages,
                                        window.messages,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = selectedIds.isNotEmpty()) {
                Text(stringResource(R.string.backup_page_import_selected))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
