package me.rerere.rikkahub.ui.pages.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.MaintenanceIncidentStatuses
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HabitatMaintenancePage(
    repository: CrossAppOperationRepository = koinInject(),
) {
    val nav = LocalNavController.current
    val incidents by remember(repository) { repository.observeIncidents() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pendingRows = incidents.filter {
        it.status == MaintenanceIncidentStatuses.OPEN ||
            it.status == MaintenanceIncidentStatuses.NEEDS_MANUAL ||
            it.status == MaintenanceIncidentStatuses.NEEDS_VERIFICATION
    }
    val history = incidents.filterNot { it in pendingRows }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("栖所 · 电闸日志") },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding + PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item("summary") {
                Text(
                    "待处理 " + pendingRows.size + " · 历史 " + history.size,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "诊断、恢复尝试与真实复核都沿用 HomeMaintenanceIncident / CrossAppOperation 正本。",
                    style = MaterialTheme.typography.bodySmall,
                )
                AssistChip(
                    onClick = { nav.navigate(Screen.CrossAppOperations) },
                    label = { Text("查看跨 App 待处理") },
                )
            }

            if (pendingRows.isEmpty()) {
                item("pending-empty") { Text("当前没有待处理故障。") }
            } else {
                item("pending-head") { Text("待处理", style = MaterialTheme.typography.titleSmall) }
                items(pendingRows, key = { it.id }) { incident ->
                    IncidentCard(incident, pending = true)
                }
            }

            if (history.isNotEmpty()) {
                item("history-head") { Text("历史", style = MaterialTheme.typography.titleSmall) }
                items(history, key = { it.id }) { incident ->
                    IncidentCard(incident, pending = false)
                }
            }
        }
    }
}

@Composable
private fun IncidentCard(
    incident: me.rerere.rikkahub.data.db.entity.HomeMaintenanceIncidentEntity,
    pending: Boolean,
) {
    androidx.compose.material3.Card {
        androidx.compose.foundation.layout.Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                when (incident.status) {
                    MaintenanceIncidentStatuses.OPEN -> "等待诊断"
                    MaintenanceIncidentStatuses.NEEDS_VERIFICATION -> "等待 Aire 复核"
                    MaintenanceIncidentStatuses.NEEDS_MANUAL -> "需要受控开发 / 人类确认"
                    MaintenanceIncidentStatuses.RESOLVED_NOT_REPRODUCED -> "复核完成 · 未复现"
                    MaintenanceIncidentStatuses.RESOLVED_REPAIRED -> "复核完成 · 已修复"
                    else -> incident.status
                },
                style = MaterialTheme.typography.titleSmall,
            )
            Text(incident.originAppId + " · " + incident.reasonCode)
            incident.diagnosticStatus?.let { Text("诊断 · " + it, style = MaterialTheme.typography.bodySmall) }
            incident.diagnosticReason?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "恢复尝试 " + incident.recoveryAttemptCount +
                    " · " + maintenanceTime.format(Date(incident.updatedAt)),
                style = MaterialTheme.typography.labelSmall,
            )
            if (pending && incident.status == MaintenanceIncidentStatuses.NEEDS_VERIFICATION) {
                Text("系统不会自动关闭；等待 Aire 检查真实结果后复核。", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private val maintenanceTime = SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.getDefault())
