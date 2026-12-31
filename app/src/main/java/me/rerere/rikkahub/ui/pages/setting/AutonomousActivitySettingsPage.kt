package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.*
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.components.ui.SetGlassAction
import me.rerere.rikkahub.ui.context.LocalNavController
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.compose.runtime.remember
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import me.rerere.rikkahub.data.ai.tools.WAKE_STEP_LIMIT
import me.rerere.rikkahub.data.ai.tools.WAKE_TOOL_LIMIT
import me.rerere.rikkahub.data.datastore.AutonomousActivityKind
import me.rerere.rikkahub.data.datastore.AutonomousActivityPolicy
import me.rerere.rikkahub.data.datastore.activityPolicyFor
import me.rerere.rikkahub.data.datastore.updateActivityPolicy
import me.rerere.rikkahub.data.db.entity.ActivityJournalEntity
import me.rerere.rikkahub.data.repository.ActivityPeriod
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.activityRange
import me.rerere.rikkahub.service.AIRE_NUDGE_EXECUTION_SOURCE
import me.rerere.rikkahub.service.NEUTRAL_PEEK_EXECUTION_SOURCE
import me.rerere.rikkahub.service.WakeOpportunityBudget
import me.rerere.rikkahub.service.AireNudgeRuntime
import me.rerere.rikkahub.service.AireNudgeRuntimeState
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.components.ui.SetGlassSlider
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import kotlin.math.roundToInt

@Composable
fun AutonomousActivitySettingsPage(
    assistantId: String? = null,
    vm: SettingVM = koinViewModel(),
    activityVm: AutonomousActivityVM = koinViewModel(),
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val target = settings.assistants.firstOrNull {
        if (assistantId == null) it.id == settings.assistantId else it.id.toString() == assistantId
    } ?: return
    val policy = settings.activityPolicyFor(target.id)
    val context = LocalContext.current
    val bridge = remember(context) { context.getSharedPreferences("narration-wake", android.content.Context.MODE_PRIVATE) }
    var wake by remember(target.id) { mutableStateOf(bridge.getBoolean(target.id.toString(), false)) }
    val runtimeStates by activityVm.runtimeState.collectAsStateWithLifecycle()
    val runtimeSnapshot = runtimeStates[target.id.toString()]
    val nav = LocalNavController.current
    val key = target.id.toString()
    val running = activityVm.pending[key] == true || runtimeSnapshot?.state == AireNudgeRuntimeState.RUNNING
    val usageDao = org.koin.compose.koinInject<me.rerere.rikkahub.data.db.dao.UsageRecordDAO>()
    val usageFlow = remember(target.id) {
        usageDao.observeCache(target.id.toString(), activityRange(ActivityPeriod.DAY).fromInclusive)
    }
    val usage by usageFlow.collectAsStateWithLifecycle(initialValue = null)
    val recentFlow = remember(target.id) { activityVm.recent(target.id.toString()) }
    val recent by recentFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    fun update(transform: (AutonomousActivityPolicy) -> AutonomousActivityPolicy) {
        vm.updateSettings { latest ->
            latest.updateActivityPolicy(target.id, transform)
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(listOf("自主活动", target.name).filter(String::isNotBlank).joinToString(" · ")) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("heartbeat") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SetGlassAction(HugeIcons.Clock01, if (policy.enabled) "心跳已开" else "开心跳",
                            Modifier.weight(1f).testTag("wake.enable"), checked = policy.enabled) {
                            update { it.copy(enabled = !it.enabled) }
                        }
                        SetGlassAction(if (policy.paused) HugeIcons.Play else HugeIcons.Pause,
                            if (policy.paused) "继续" else "暂停", Modifier.weight(1f).testTag("wake.pause"),
                            enabled = policy.enabled) { update { it.copy(paused = !it.paused) } }
                        SetGlassAction(HugeIcons.Zap, if (running) "唤醒中" else "轻拍一下",
                            Modifier.weight(1f).testTag("wake.now"),
                            enabled = policy.enabled && !policy.paused && !running) {
                            activityVm.nudge(key)
                        }
                    }
                    val detail = when {
                        !policy.enabled -> "心跳已关闭"
                        policy.paused -> "已暂停 · 恢复后沿用当前设置"
                        else -> activityVm.failure[key] ?: runtimeSnapshot?.detail ?: "等待下一次心跳"
                    }
                    Text(detail, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item("runtime") {
                val access = me.rerere.rikkahub.data.ai.tools.HomeToolAccess
                var connected by remember(target.id) { mutableStateOf(access.enabled(context, target.id.toString())) }
                CardGroup(title = { Text("街机与叙说") }) {
                    switchItem(
                        checked = connected,
                        onCheckedChange = { value ->
                            access.set(context, target.id.toString(), value)
                            connected = value
                        },
                        headlineContent = { Text("已连接工具直接执行") },
                        supportingContent = { Text("当前伴侣可直接使用已连接的工具，包括写入、删除和外部服务。关闭后恢复逐项授权。") },
                    )
                    switchItem(
                        checked = wake,
                        enabled = policy.enabled || wake,
                        onCheckedChange = { value ->
                            bridge.edit().putBoolean(target.id.toString(), value).apply()
                            wake = value
                        },
                        headlineContent = { Text("轻拍时唤醒叙说") },
                        supportingContent = { Text("仅此设备。心跳和手动轻拍都能在主时间线自由行动或休息。每轮最多 $WAKE_STEP_LIMIT 个模型步骤、$WAKE_TOOL_LIMIT 次业务调用，可能产生消息和模型费用。需后台唤醒、活动记录、原文读取与工具授权。") },
                    )
                }
            }
            item("event-inbox") { EventInboxCard(key) }
            item("nudge-state") {
                var visible by remember(key) { mutableStateOf(4) }
                val completed = recent.count {
                    it.executionSource == AIRE_NUDGE_EXECUTION_SOURCE && it.result == "SUCCEEDED"
                }
                val opportunities = WakeOpportunityBudget.used(context, key)
                CardGroup(title = { Text("今日完成 $completed · 模型唤醒 $opportunities/${policy.maxActivitiesPerDay} · " + when {
                    !policy.enabled -> "已关闭"
                    policy.paused -> "已暂停"
                    else -> runtimeSnapshot?.state?.label() ?: "待调度"
                }) }) {
                    if (recent.isEmpty()) {
                        item(
                            headlineContent = { Text("最近活动") },
                            supportingContent = { Text("还没有后台轻拍记录。") },
                        )
                    } else {
                        recent.take(visible).forEach { row ->
                            item(
                                onClick = { nav.navigate(Screen.ActivityDetail(row.id)) },
                                headlineContent = { Text(nudgeTimeLabel(row.startedAt)) },
                                supportingContent = { Text(row.summary ?: row.title) },
                                trailingContent = { CardGroupValue(row.result.resultLabel()) },
                            )
                        }
                        if (recent.size > 4) item(
                            onClick = { visible = if (visible >= recent.size) 4 else visible + 12 },
                            headlineContent = {
                                Text(if (visible >= recent.size) "收起记录" else "查看更多 · 还有 ${recent.size - visible} 条")
                            },
                        )
                    }
                }
            }

            item("usage") {
                CardGroup(title = { Text("今天的模型用量 · 当前助手") }) {
                    val u = usage
                    if (u != null) item(
                        headlineContent = { Text("${u.requests} 次 · 输入 ${u.inputTokens} tokens") },
                        supportingContent = {
                            val ratio = me.rerere.rikkahub.data.ai.cachePercentage(u.inputTokens, u.hits, u.writes)
                            Text("缓存读取 ${u.hits}（$ratio） · 写入 ${u.writes} tokens。仅统计服务商回传的用量。")
                        },
                    )
                }
            }
            item("rhythm") {
                CardGroup(title = { Text("节奏与预算") }) {
                    formItem(
                        headlineContent = { Text("心跳间隔") },
                        supportingContent = { Text("每次唤醒都可以选择继续休息。") },
                        trailingContent = { CardGroupValue("${policy.heartbeatIntervalMinutes} 分钟") },
                    ) {
                        SetGlassSlider(
                            value = policy.heartbeatIntervalMinutes.toFloat(),
                            onValueChange = { raw ->
                                val value = (raw / 30f).roundToInt() * 30
                                update { it.copy(heartbeatIntervalMinutes = value) }
                            },
                            valueRange = 30f..720f,
                            steps = 22,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    formItem(
                        headlineContent = { Text("每日自主活动额度") },
                        supportingContent = { Text("一轮完成行动只计一次；系统巡查不冒充 Aire 的活动。另限制每日模型唤醒机会：发起后即预留一次，休息或中断也算机会。未发起的略过不扣。非人民币计费上限。") },
                        trailingContent = { CardGroupValue("${policy.maxActivitiesPerDay} 次") },
                    ) {
                        SetGlassSlider(
                            value = policy.maxActivitiesPerDay.toFloat(),
                            onValueChange = { raw ->
                                update { it.copy(maxActivitiesPerDay = raw.roundToInt()) }
                            },
                            valueRange = 1f..12f,
                            steps = 10,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item("active-window") {
                CardGroup(title = { Text("活跃时段") }) {
                    formItem(
                        headlineContent = { Text("开始") },
                        trailingContent = { CardGroupValue(minutesLabel(policy.activeStartMinutes)) },
                    ) {
                        SetGlassSlider(
                            value = policy.activeStartMinutes.toFloat(),
                            onValueChange = { raw ->
                                val value = (raw / 30f).roundToInt() * 30
                                update { it.copy(activeStartMinutes = value) }
                            },
                            valueRange = 0f..1410f,
                            steps = 46,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    formItem(
                        headlineContent = { Text("结束") },
                        supportingContent = {
                            if (policy.activeEndMinutes <= policy.activeStartMinutes) {
                                Text("结束时间早于开始时间时，活跃时段跨午夜。")
                            }
                        },
                        trailingContent = { CardGroupValue(minutesLabel(policy.activeEndMinutes)) },
                    ) {
                        SetGlassSlider(
                            value = policy.activeEndMinutes.toFloat(),
                            onValueChange = { raw ->
                                val value = (raw / 30f).roundToInt() * 30
                                update { it.copy(activeEndMinutes = value) }
                            },
                            valueRange = 0f..1410f,
                            steps = 46,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item("allowed") {
                var show by remember(key) { mutableStateOf<AutonomousActivityKind?>(null) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("允许的活动 · 长按查看范围", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AutonomousActivityKind.entries.forEach { kind ->
                            val glyph = when (kind) {
                                AutonomousActivityKind.PLAY -> HugeIcons.Play
                                AutonomousActivityKind.ORGANIZE -> HugeIcons.Brain02
                                AutonomousActivityKind.CREATE -> HugeIcons.Edit01
                                AutonomousActivityKind.MAINTAIN -> HugeIcons.Settings03
                            }
                            SetGlassAction(glyph, kind.label(), Modifier.weight(1f).testTag("wake.kind." + kind.name),
                                checked = kind in policy.allowedKinds, holdLabel = "查看活动范围",
                                hold = { show = if (show == kind) null else kind }) {
                                show = kind
                                update { current ->
                                    val kinds = current.allowedKinds
                                    current.copy(allowedKinds = if (kind in kinds) kinds - kind else kinds + kind)
                                }
                            }
                        }
                    }
                    show?.let { Text(it.label() + " · " + it.description(), style = MaterialTheme.typography.bodySmall) }
                }
            }

            item("note") {
                Text(
                    "自动心跳只在空闲时轻拍。手动轻拍可在前台发起，同样遵循活跃时段、额度、空闲与各项授权。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private fun minutesLabel(minutes: Int): String =
    "%02d:%02d".format(minutes / 60, minutes % 60)

private fun AutonomousActivityKind.label(): String = when (this) {
    AutonomousActivityKind.PLAY -> "游玩"
    AutonomousActivityKind.ORGANIZE -> "整理"
    AutonomousActivityKind.CREATE -> "创作"
    AutonomousActivityKind.MAINTAIN -> "维护"
}

private fun AutonomousActivityKind.description(): String = when (this) {
    AutonomousActivityKind.PLAY -> "主时间线连接的游戏、共读批注、抽奖池与小纸条"
    AutonomousActivityKind.ORGANIZE -> "回查原话、补充证据、整理记忆片段与星系、栖所收藏、书架分组和查信"
    AutonomousActivityKind.CREATE -> "叙说留言、此刻状态与互动、日记和申请、收寄信件、创作与续写小说"
    AutonomousActivityKind.MAINTAIN -> "日历、提醒、待办、已绑定的 GitHub 项目读写与其他 MCP"
}


class AutonomousActivityVM(
    private val home: DaddyHomeRepository,
    private val runtime: AireNudgeRuntime,
) : ViewModel() {
    val runtimeState = runtime.state
    internal val pending = mutableStateMapOf<String, Boolean>()
    internal val failure = mutableStateMapOf<String, String>()

    fun nudge(assistantId: String) {
        if (pending[assistantId] == true) return
        pending[assistantId] = true
        failure.remove(assistantId)
        viewModelScope.launch {
            try {
                runtime.nudgeNow(assistantId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failure[assistantId] = "轻拍未送达，请检查授权后重试"
            } finally {
                pending.remove(assistantId)
            }
        }
    }

    fun recent(assistantId: String): Flow<List<ActivityJournalEntity>> =
        home.observeAssistantActivities(assistantId, activityRange(ActivityPeriod.DAY))
            .map { rows ->
                rows.filter { it.executionSource in setOf(AIRE_NUDGE_EXECUTION_SOURCE, NEUTRAL_PEEK_EXECUTION_SOURCE) ||
                    it.executionSource == me.rerere.rikkahub.data.ai.tools.WAKE_ACTION }
            }
}

private fun AireNudgeRuntimeState.label(): String = when (this) {
    AireNudgeRuntimeState.DISABLED -> "已关闭"
    AireNudgeRuntimeState.PAUSED -> "已暂停"
    AireNudgeRuntimeState.SCHEDULED -> "已排队"
    AireNudgeRuntimeState.RUNNING -> "醒着"
    AireNudgeRuntimeState.QUIET -> "安静中"
    AireNudgeRuntimeState.DEFERRED -> "已延后"
    AireNudgeRuntimeState.PERMISSION_NEEDED -> "待授权"
    AireNudgeRuntimeState.FAILED -> "本轮失败"
}

private fun nudgeTimeLabel(epochMillis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epochMillis))

private fun String.resultLabel(): String = when (this) {
    "RUNNING" -> "进行中"
    "SUCCEEDED" -> "完成"
    "RESTED" -> "休息"
    "FAILED" -> "失败"
    "CANCELLED" -> "取消"
    else -> this
}
