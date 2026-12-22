package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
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
import me.rerere.rikkahub.data.datastore.AutonomousActivityKind
import me.rerere.rikkahub.data.datastore.AutonomousActivityPolicy
import me.rerere.rikkahub.data.datastore.activityPolicyFor
import me.rerere.rikkahub.data.datastore.updateActivityPolicy
import me.rerere.rikkahub.data.db.entity.ActivityJournalEntity
import me.rerere.rikkahub.data.repository.ActivityPeriod
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.activityRange
import me.rerere.rikkahub.service.AIRE_NUDGE_EXECUTION_SOURCE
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
            item("event-inbox") { EventInboxCard(target.id.toString()) }
            item("runtime") {
                val access = me.rerere.rikkahub.data.ai.tools.HomeToolAccess
                var connected by remember(target.id) { mutableStateOf(access.enabled(context, target.id.toString())) }
                CardGroup(title = { Text("运行状态") }) {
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
                        checked = policy.enabled,
                        onCheckedChange = { value -> update { it.copy(enabled = value) } },
                        headlineContent = { Text("允许自主活动") },
                        supportingContent = { Text("heartbeat 只在 InfoSET 内部提供一次行动机会，不产生 Android 通知。") },
                    )
                    switchItem(
                        checked = wake,
                        enabled = policy.enabled || wake,
                        onCheckedChange = { value ->
                            bridge.edit().putBoolean(target.id.toString(), value).apply()
                            wake = value
                        },
                        headlineContent = { Text("轻拍时唤醒叙说") },
                        supportingContent = { Text("仅此设备。当前助手可在主时间线发起一轮对话，按允许类型执行工具，在街机状态查看回执。每轮最多 6 步、4 次工具调用，可能产生消息和模型费用。需后台唤醒、活动记录、原文读取与工具授权。") },
                    )
                    switchItem(
                        checked = policy.paused,
                        enabled = policy.enabled,
                        onCheckedChange = { value -> update { it.copy(paused = value) } },
                        headlineContent = { Text(if (policy.paused) "已暂停" else "暂停自主活动") },
                        supportingContent = { Text("暂停状态会跨重启保留；恢复后继续沿用同一份策略。") },
                    )
                }
            }

            item("nudge-state") {
                CardGroup(title = { Text("街机状态") }) {
                    item(
                        headlineContent = { Text("当前状态") },
                        supportingContent = {
                            Text(runtimeSnapshot?.detail ?: if (policy.enabled) "等待系统调度" else "街机已关闭")
                        },
                        trailingContent = {
                            CardGroupValue(runtimeSnapshot?.state?.label() ?: if (policy.enabled) "待调度" else "已关闭")
                        },
                    )
                    if (recent.isEmpty()) {
                        item(
                            headlineContent = { Text("最近活动") },
                            supportingContent = { Text("还没有后台轻拍记录。") },
                        )
                    } else {
                        recent.take(4).forEach { row ->
                            item(
                                headlineContent = { Text(nudgeTimeLabel(row.startedAt)) },
                                supportingContent = { Text(row.summary ?: row.title) },
                                trailingContent = { CardGroupValue(row.result.resultLabel()) },
                            )
                        }
                    }
                }
            }

            item("usage") {
                CardGroup(title = { Text("今天的模型用量 · 当前助手") }) {
                    val u = usage
                    if (u != null) item(
                        headlineContent = { Text("${u.requests} 次 · 输入 ${u.inputTokens} tokens") },
                        supportingContent = {
                            val ratio = me.rerere.rikkahub.data.ai.cachePercentage(u.inputTokens, u.hits)
                            Text("缓存读取 ${u.hits}（$ratio） · 写入 ${u.writes} tokens。仅统计服务商回传的用量。")
                        },
                    )
                }
            }
            item("rhythm") {
                CardGroup(title = { Text("节奏与预算") }) {
                    formItem(
                        headlineContent = { Text("heartbeat 间隔") },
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
                        supportingContent = { Text("只统计真正开始并完成的自主活动；选择休息不扣额度。") },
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
                CardGroup(title = { Text("允许的活动类型") }) {
                    AutonomousActivityKind.entries.forEach { kind ->
                        switchItem(
                            checked = kind in policy.allowedKinds,
                            onCheckedChange = { checked ->
                                update {
                                    it.copy(
                                        allowedKinds = if (checked) {
                                            it.allowedKinds + kind
                                        } else {
                                            it.allowedKinds - kind
                                        }
                                    )
                                }
                            },
                            headlineContent = { Text(kind.label()) },
                            supportingContent = { Text(kind.description()) },
                        )
                    }
                }
            }

            item("note") {
                Text(
                    "空闲轻拍时按已选范围轮换日记申请、记忆整理、创作、游戏和待办。前台使用、正在生成、暂停、休息时段、省电或达到今日上限时跳过。此处记录唤醒是否送达，实际操作请看叙说和工具回执。",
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
    AutonomousActivityKind.PLAY -> "游戏、轻量娱乐等已经获准的活动"
    AutonomousActivityKind.ORGANIZE -> "整理房间、收藏、记忆或自己的资料"
    AutonomousActivityKind.CREATE -> "写作、设计、生成可保存的生活产出"
    AutonomousActivityKind.MAINTAIN -> "低风险维护、检查与可幂等修复"
}


class AutonomousActivityVM(
    private val home: DaddyHomeRepository,
    runtime: AireNudgeRuntime,
) : ViewModel() {
    val runtimeState = runtime.state

    fun recent(assistantId: String): Flow<List<ActivityJournalEntity>> =
        home.observeAssistantActivities(assistantId, activityRange(ActivityPeriod.DAY))
            .map { rows ->
                rows.filter { it.executionSource == AIRE_NUDGE_EXECUTION_SOURCE ||
                    it.executionSource == me.rerere.rikkahub.data.ai.tools.WAKE_ACTION }.take(12)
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
    "SUCCEEDED" -> "完成"
    "RESTED" -> "休息"
    "FAILED" -> "失败"
    "CANCELLED" -> "取消"
    else -> this
}
