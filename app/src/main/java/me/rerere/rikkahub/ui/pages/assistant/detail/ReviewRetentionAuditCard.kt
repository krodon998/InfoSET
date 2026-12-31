package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.repository.ReviewProgress
import me.rerere.rikkahub.data.repository.retentionAudit

/** Aggregates only the disclosed run result. Individual evidence remains in the ordinary,
 * permission-checked atom archive rather than exposing a stale review snapshot as a new reader. */
@Composable
internal fun ReviewRetentionAuditCard(progress: ReviewProgress, onOpenAtomArchive: (() -> Unit)? = null) {
    val report = progress.retentionAudit()?.takeIf { it.visible } ?: return
    var expanded by remember(progress.run) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    TextButton(onClick = { expanded = true }, modifier = Modifier.testTag("review-retention-toggle")) {
        Text("处置明细")
    }
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        modifier = Modifier.testTag("review-retention-audit"),
        title = { Text("保留与未执行") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${report.retainedAtoms} 颗有保留记录 · ${report.pendingProposals} 条待确认",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (report.missingOriginals > 0) Text("${report.missingOriginals} 颗缺少可核对的原话，保持原样",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                for (category in report.categories) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(category.label, Modifier.weight(1f),
                            color = colors.onSurface, style = MaterialTheme.typography.bodyMedium)
                        Text("${category.count} 颗", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (report.legacyAttempts > 0) Text("旧轮次只有 ${report.legacyAttempts} 项次的汇总，未记录分项原因。",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Text("保留记录不是已合并结果；本机未执行的建议没有改动原子。只有另列的待确认提案可以提交。",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text("关闭") } },
        dismissButton = {
            if (onOpenAtomArchive != null) TextButton(onClick = { expanded = false; onOpenAtomArchive() }) {
                Text("原子档案")
            }
        }
    )
}
