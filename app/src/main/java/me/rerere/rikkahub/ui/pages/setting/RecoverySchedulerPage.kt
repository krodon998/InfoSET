package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.db.entity.ReminderScheduleEntity
import me.rerere.rikkahub.data.db.entity.SchedulerCheckpointEntity
import me.rerere.rikkahub.data.repository.RecoveryReconcileReason
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.compose.koinInject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun RecoverySchedulerPage(
    repository: RecoverySchedulerRepository = koinInject(),
) {
    val reminders by repository.observeAllReminders()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val checkpoints by repository.observeAllCheckpoints()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val events by repository.observeAllDeliveryEvents()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.recovery_scheduler_page_title)) },
                navigationIcon = { BackButton() },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("description") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.recovery_scheduler_page_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = {
                        scope.launch {
                            val result = repository.reconcile(RecoveryReconcileReason.APP_START)
                            summary = "待执行 ${result.pending} · 等权限 ${result.waitingPermission} · 等依赖 ${result.waitingDependency} · 错过 ${result.missed} · 已送达 ${result.delivered} · 已发布 ${result.published}"
                        }
                    }) {
                        Text(stringResource(R.string.recovery_scheduler_reconcile_now))
                    }
                    summary?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                }
            }
            item("checkpoint-title") {
                Text(stringResource(R.string.recovery_scheduler_checkpoints), style = MaterialTheme.typography.titleMedium)
            }
            if (checkpoints.isEmpty()) {
                item("checkpoint-empty") { Text(stringResource(R.string.recovery_scheduler_empty)) }
            } else {
                items(
                    checkpoints,
                    key = { "${it.sourceKind}:${it.sourceObjectId}:${it.occurrenceId}" },
                ) { CheckpointCard(it) }
            }
            item("reminder-title") {
                Text(stringResource(R.string.recovery_scheduler_reminders), style = MaterialTheme.typography.titleMedium)
            }
            items(reminders, key = ReminderScheduleEntity::id) { ReminderCard(it) }
            item("event-summary") {
                Text(
                    stringResource(R.string.recovery_scheduler_event_count, events.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CheckpointCard(checkpoint: SchedulerCheckpointEntity) {
    SchedulerSurface(
        title = "${checkpoint.sourceKind} · ${checkpoint.sourceObjectId}",
        subtitle = buildString {
            append("${formatTime(checkpoint.scheduledAt)} · occurrence ${checkpoint.occurrenceId}")
            checkpoint.requiredPermission?.let { append(" · $it") }
        },
        status = checkpoint.status,
    )
}

@Composable
private fun ReminderCard(reminder: ReminderScheduleEntity) {
    SchedulerSurface(
        title = reminder.title,
        subtitle = buildString {
            append(formatTime(reminder.dueAt))
            reminder.recurrenceIntervalMillis?.let { append(" · 每 ${it / 60_000} 分钟") }
            append(" · ")
            append(reminder.ownerActorId)
        },
        status = reminder.status,
    )
}

@Composable
private fun SchedulerSurface(title: String, subtitle: String, status: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AssistChip(onClick = {}, label = { Text(status) })
        }
    }
}

private val schedulerTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

private fun formatTime(epochMillis: Long): String = schedulerTimeFormatter.format(
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
)
