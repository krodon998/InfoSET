package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.UniverseAutoMode
import me.rerere.rikkahub.data.memory.universe.CalibrationSummary
import me.rerere.rikkahub.data.memory.universe.DefaultSeedStatus
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
    var rebuildNotice by remember(memoryId) { mutableStateOf("") }
    var rebuildFailed by remember(memoryId) { mutableStateOf(false) }
    MemoryNotice(rebuildNotice) { rebuildNotice = "" }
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
        title = { Text("星系整理") },
    ) {
        item(
            modifier = Modifier.testTag("memory.galaxy.settings.mode"),
            headlineContent = { Text("整理方式") },
            supportingContent = { Text("开启后，Aire 会提出整理建议。确认后才会调整星系。") },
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
            headlineContent = { Text("恢复默认星系") },
            supportingContent = { Text("恢复已归档的默认星系，保留合并和拆分记录") },
        )
        item(
            modifier = Modifier.testTag("memory.galaxy.settings.review"),
            onClick = { onOpen(GalaxySettingsDestination.REVIEW) },
            headlineContent = { Text("待整理星系") },
            trailingContent = { CardGroupValue(reviewCount.toString()) },
        )
        item(
            modifier = Modifier.testTag("memory.galaxy.settings.history"),
            onClick = { onOpen(GalaxySettingsDestination.HISTORY) },
            headlineContent = { Text("星系变化记录") },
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
                    rebuildFailed = false
                    scope.launch {
                        try {
                            val result = eventRunner.rebuild(memoryId)
                            rebuildNotice = "重建并标为已读 · ${result.inserted} 条天象"
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            rebuildFailed = true
                        } finally {
                            rebuildRunning = false
                        }
                    }
                }
            },
            headlineContent = { Text("重建天象记录") },
            supportingContent = {
                when {
                    rebuildRunning -> me.rerere.ui.toast.QuietLoading("正在重建天象记录")
                    rebuildFailed -> Text("重建失败，点此重试", color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                    else -> Text("最近 30 天 · 旧动画不重播")
                }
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
    SoftwareAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("校准小结") },
        text = {
            val value = summary
            if (value == null) {
                me.rerere.ui.toast.QuietLoading("读取校准记录")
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
    SoftwareAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("恢复默认星系") },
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
