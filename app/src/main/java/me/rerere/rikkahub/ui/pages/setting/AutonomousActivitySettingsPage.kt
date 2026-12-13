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
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.datastore.AutonomousActivityKind
import me.rerere.rikkahub.data.datastore.AutonomousActivityPolicy
import me.rerere.rikkahub.data.datastore.activityPolicyFor
import me.rerere.rikkahub.data.datastore.updateActivityPolicy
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
fun AutonomousActivitySettingsPage(assistantId: String? = null, vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val target = settings.assistants.firstOrNull {
        if (assistantId == null) it.id == settings.assistantId else it.id.toString() == assistantId
    } ?: return
    val policy = settings.activityPolicyFor(target.id)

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
            item("runtime") {
                CardGroup(title = { Text("运行状态") }) {
                    switchItem(
                        checked = policy.enabled,
                        onCheckedChange = { value -> update { it.copy(enabled = value) } },
                        headlineContent = { Text("允许自主活动") },
                        supportingContent = { Text("heartbeat 只在 InfoSET 内部提供一次行动机会，不产生 Android 通知。") },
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
                    "同一时刻只允许一个自主活动。聊天、人工接管、设备忙等运行条件由 heartbeat runtime 读取这份策略后统一判断。",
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
