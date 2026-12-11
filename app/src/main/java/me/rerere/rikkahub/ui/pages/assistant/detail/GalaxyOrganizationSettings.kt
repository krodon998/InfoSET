package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.UniverseAutoMode
import me.rerere.rikkahub.data.memory.universe.CalibrationSummary
import me.rerere.rikkahub.data.memory.universe.DefaultSeedStatus
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.memory.universe.events.EventRunResult
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue

internal enum class GalaxySettingsDestination {
    REVIEW,
    HISTORY,
    PROPOSALS,
    SYNC,
}

@Composable
internal fun GalaxyOrganizationSettingsCard(
    memoryId: String,
    settings: Settings,
    reviewCount: Int,
    pendingProposalCount: Int,
    syncConflictCount: Int,
    service: MemoryGalaxyService,
    eventRunner: EventRunner,
    onUpdateSettings: ((Settings) -> Settings) -> Unit,
    onOpen: (GalaxySettingsDestination) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val policy = settings.memoryUniversePolicies[memoryId] ?: MemoryUniversePolicy()
    val now = System.currentTimeMillis()
    var calibrationSummary by remember(memoryId) { mutableStateOf<CalibrationSummary?>(null) }
    var calibrationOpen by remember(memoryId) { mutableStateOf(false) }
    var seedStatuses by remember(memoryId) { mutableStateOf<List<DefaultSeedStatus>>(emptyList()) }
    var seedDialogOpen by remember(memoryId) { mutableStateOf(false) }
    var seedActionError by remember(memoryId) { mutableStateOf<String?>(null) }
    var seedLastChangeId by remember(memoryId) { mutableStateOf<String?>(null) }
    var rebuildResult by remember(memoryId) { mutableStateOf<EventRunResult?>(null) }
    var rebuildRunning by remember(memoryId) { mutableStateOf(false) }

    fun setMode(mode: UniverseAutoMode) {
        onUpdateSettings { current ->
            val currentPolicy = current.memoryUniversePolicies[memoryId] ?: MemoryUniversePolicy()
            current.copy(
                memoryUniversePolicies =
                    current.memoryUniversePolicies +
                        (memoryId to currentPolicy.copy(autoMode = mode))
            )
        }
    }

    CardGroup(
        title = { Text("Galaxy 整理") },
    ) {
        item(
            modifier = Modifier.testTag("memory.galaxy.settings.mode"),
            headlineContent = { Text("整理方式") },
            supportingContent = { Text("Galaxy 的后台整理只会关闭，或生成提议交给隐确认") },
            trailingContent = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { setMode(UniverseAutoMode.OFF) },
                        modifier = Modifier.testTag("memory.galaxy.settings.mode.off"),
                    ) {
                        Text(if (policy.autoMode == UniverseAutoMode.OFF) "● 关闭" else "○ 关闭")
                    }
                    TextButton(
                        onClick = { setMode(UniverseAutoMode.SUGGEST) },
                        modifier = Modifier.testTag("memory.galaxy.settings.mode.suggest"),
                    ) {
                        Text(if (policy.autoMode == UniverseAutoMode.SUGGEST) "● 只提议" else "○ 只提议")
                    }
                }
            },
        )
        policy.calibrationUntil?.let { until ->
            if (now < until) {
                item(
                    modifier = Modifier.testTag("memory.galaxy.settings.calibration"),
                    headlineContent = { Text("校准期") },
                    supportingContent = { Text("校准期至 ${dateLabel(until)}") },
                )
            } else {
                item(
                    modifier = Modifier.testTag("memory.galaxy.settings.calibration.summary"),
                    onClick = {
                        scope.launch {
                            calibrationSummary = service.calibrationSummary(memoryId)
                            calibrationOpen = true
                            onUpdateSettings { current ->
                                current.copy(
                                    memoryUniverseCalibrationSummaryReadAt =
                                        current.memoryUniverseCalibrationSummaryReadAt +
                                            (memoryId to System.currentTimeMillis())
                                )
                            }
                        }
                    },
                    headlineContent = { Text("查看校准小结") },
                    supportingContent = {
                        val read = memoryId in settings.memoryUniverseCalibrationSummaryReadAt
                        Text(if (read) "已查看" else "首次查看时生成当前静态摘要")
                    },
                )
            }
        }
        item(
            modifier = Modifier.testTag("memory.galaxy.settings.restore-seeds"),
            onClick = {
                scope.launch {
                    seedActionError = null
                    seedStatuses = service.defaultSeedStatuses(memoryId)
                    seedDialogOpen = true
                }
            },
            headlineContent = { Text("恢复默认 Galaxy") },
            supportingContent = { Text("只恢复已归档的默认 Galaxy；已并入或已拆分的角色保持原谱系") },
        )
        item(
            modifier = Modifier.testTag("memory.galaxy.settings.review"),
            onClick = { onOpen(GalaxySettingsDestination.REVIEW) },
            headlineContent = { Text("待整理 Galaxy") },
            trailingContent = { CardGroupValue(reviewCount.toString()) },
        )
        item(
            modifier = Modifier.testTag("memory.galaxy.settings.history"),
            onClick = { onOpen(GalaxySettingsDestination.HISTORY) },
            headlineContent = { Text("Galaxy 变化记录") },
            trailingContent = { Text("查看") },
        )
        item(
            modifier = Modifier.testTag("memory.galaxy.settings.proposals"),
            onClick = { onOpen(GalaxySettingsDestination.PROPOSALS) },
            headlineContent = { Text("待决提议") },
            trailingContent = { CardGroupValue(pendingProposalCount.toString()) },
        )
        item(
            modifier = Modifier.testTag("memory.galaxy.settings.sync"),
            onClick = { onOpen(GalaxySettingsDestination.SYNC) },
            headlineContent = { Text("同步待核对") },
            trailingContent = { CardGroupValue(syncConflictCount.toString()) },
        )
        item(
            modifier = Modifier.testTag("memory.galaxy.settings.rebuild-events"),
            onClick = {
                if (!rebuildRunning) {
                    rebuildRunning = true
                    scope.launch {
                        rebuildResult = runCatching { eventRunner.rebuild(memoryId) }.getOrNull()
                        rebuildRunning = false
                    }
                }
            },
            headlineContent = { Text("重建天象记录") },
            supportingContent = {
                val result = rebuildResult
                Text(
                    when {
                        rebuildRunning -> "正在从最近 30 天事实重建"
                        result != null -> "已重建并标记为已看过 · ${result.inserted} 条事件"
                        else -> "重新从最近 30 天事实投影事件；重建后不会补播旧动画"
                    }
                )
            },
        )
    }

    if (calibrationOpen) {
        CalibrationSummaryDialog(
            summary = calibrationSummary,
            onDismiss = { calibrationOpen = false },
        )
    }

    if (seedDialogOpen) {
        DefaultSeedsDialog(
            statuses = seedStatuses,
            actionError = seedActionError,
            lastChangeId = seedLastChangeId,
            onRestore = {
                scope.launch {
                    seedActionError = null
                    runCatching {
                        service.restoreDefaultSeeds(memoryId, UniverseActor.User)
                    }.onSuccess { receipt ->
                        seedLastChangeId = receipt.changeId
                        seedStatuses = service.defaultSeedStatuses(memoryId)
                    }.onFailure { error ->
                        seedActionError = error.message ?: "恢复没有完成"
                    }
                }
            },
            onOpenHistory = {
                seedDialogOpen = false
                onOpen(GalaxySettingsDestination.HISTORY)
            },
            onDismiss = { seedDialogOpen = false },
        )
    }
}

@Composable
private fun CalibrationSummaryDialog(
    summary: CalibrationSummary?,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("校准小结") },
        text = {
            val value = summary
            if (value == null) {
                Text("正在读取当前校准记录。")
            } else {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text("提议总数 ${value.total}")
                    Text("接受 ${value.accepted} · 拒绝 ${value.rejected} · 过期 ${value.expired} · 失效 ${value.stale}")
                    Text("待决 ${value.pending}")
                    if (value.kindDistribution.isNotEmpty()) {
                        Text("类型分布")
                        value.kindDistribution.forEach { (kind, count) -> Text("· $kind · $count") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun DefaultSeedsDialog(
    statuses: List<DefaultSeedStatus>,
    actionError: String?,
    lastChangeId: String?,
    onRestore: () -> Unit,
    onOpenHistory: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("恢复默认 Galaxy") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                statuses.forEach { seed ->
                    Text("${seed.displayName} · ${seedStatusLabel(seed)}")
                }
                actionError?.let { Text(it) }
                if (lastChangeId != null) {
                    TextButton(onClick = onOpenHistory) { Text("查看变化记录 / 撤销") }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onRestore,
                modifier = Modifier.testTag("memory.galaxy.settings.restore-seeds.confirm"),
            ) { Text("恢复已归档项") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

private fun seedStatusLabel(seed: DefaultSeedStatus): String =
    when (seed.status) {
        "ACTIVE" -> "使用中"
        "ARCHIVED" -> "可恢复"
        "MERGED" -> "已并入 " + seed.targetNames.joinToString("、").ifBlank { "目标 Galaxy" }
        "SPLIT" -> "已拆分为 " + seed.targetNames.joinToString("、").ifBlank { "子 Galaxy" }
        else -> seed.status
    }

private fun dateLabel(value: Long): String =
    Instant.ofEpochMilli(value)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("M月d日"))