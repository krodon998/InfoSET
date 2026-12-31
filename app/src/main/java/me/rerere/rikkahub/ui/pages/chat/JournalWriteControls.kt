package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.vault.VaultRecordKind
import me.rerere.rikkahub.data.vault.VaultWriteConsent
import me.rerere.rikkahub.data.vault.WriteChoice
import kotlin.uuid.Uuid

@Composable
internal fun JournalWriteControls(actor: Uuid, chat: Uuid, name: String) {
    val pending by VaultWriteConsent.pending.collectAsStateWithLifecycle()
    val prompt = pending?.takeIf { it.actor == actor && it.chat == chat } ?: return
    val kind = when (prompt.kind) {
        VaultRecordKind.JOURNAL -> "私密日记"
        VaultRecordKind.INTENT -> "私密意图"
        VaultRecordKind.HANDOFF -> "私密交接"
    }
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .97f),
        modifier = Modifier.fillMaxWidth().testTag("vault.write.approval"),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("${name.ifBlank { "Aire" }} 申请写入$kind", style = MaterialTheme.typography.titleSmall)
            if (prompt.ownJournal) {
                TextButton(onClick = { prompt.answer.complete(WriteChoice.ALWAYS) }) {
                    Text("始终允许此助手写自己的私密日记")
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { prompt.answer.complete(WriteChoice.DENY) }) { Text("拒绝") }
                FilledTonalButton(onClick = { prompt.answer.complete(WriteChoice.ONCE) }) { Text("仅本次") }
            }
        }
    }
}
