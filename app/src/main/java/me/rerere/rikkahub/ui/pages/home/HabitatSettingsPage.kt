package me.rerere.rikkahub.ui.pages.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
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
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.InfoOsNotificationPreference
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.setting.SettingVM
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel

/**
 * Single software-mode settings source for Habitat. Room and Journal facts stay in their
 * repositories; this page stores presentation preferences only.
 */
@Composable
fun HabitatSettingsPage(vm: SettingVM = koinViewModel()) {
    val nav = LocalNavController.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val habitat = settings.habitatSetting
    val notification = settings.infoOsSettings.notifications["habitat"] ?: InfoOsNotificationPreference()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    fun updateNotification(transform: (InfoOsNotificationPreference) -> InfoOsNotificationPreference) {
        vm.updateSettings { latest ->
            val current = latest.infoOsSettings.notifications["habitat"] ?: InfoOsNotificationPreference()
            latest.copy(
                infoOsSettings = latest.infoOsSettings.copy(
                    notifications = latest.infoOsSettings.notifications + ("habitat" to transform(current))
                )
            )
        }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("栖所设置") },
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
            item("notification") {
                CardGroup(title = { Text("通知") }) {
                    switchItem(
                        checked = notification.enabled,
                        onCheckedChange = { enabled -> updateNotification { it.copy(enabled = enabled) } },
                        headlineContent = { Text("允许栖所内部提醒") },
                        supportingContent = { Text("只控制 InfoSET 内部提醒与角标，不修改 Android 系统 Channel。") },
                    )
                    switchItem(
                        checked = notification.categoryEnabled("activity"),
                        enabled = notification.enabled,
                        onCheckedChange = { enabled ->
                            updateNotification { it.copy(categories = it.categories + ("activity" to enabled)) }
                        },
                        headlineContent = { Text("Aire 活动") },
                    )
                    switchItem(
                        checked = notification.categoryEnabled("maintenance"),
                        enabled = notification.enabled,
                        onCheckedChange = { enabled ->
                            updateNotification { it.copy(categories = it.categories + ("maintenance" to enabled)) }
                        },
                        headlineContent = { Text("维修与故障") },
                    )
                    switchItem(
                        checked = notification.badge,
                        enabled = notification.enabled,
                        onCheckedChange = { enabled -> updateNotification { it.copy(badge = enabled) } },
                        headlineContent = { Text("角标") },
                    )
                }
            }

            item("data") {
                CardGroup(title = { Text("数据管理") }) {
                    item(
                        onClick = { nav.navigate(Screen.Backup) },
                        headlineContent = { Text("导出 / 恢复栖所") },
                        supportingContent = {
                            Text("使用现有选择性备份恢复 RoomLayout / Object / Placement / Link；Activity 与维修记录仍使用各自正本。")
                        },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                }
            }

            item("room") {
                CardGroup(title = { Text("房间显示偏好") }) {
                    switchItem(
                        checked = habitat.compactObjectLabels,
                        onCheckedChange = { value ->
                            vm.updateSettings { it.copy(habitatSetting = it.habitatSetting.copy(compactObjectLabels = value)) }
                        },
                        headlineContent = { Text("紧凑物件标签") },
                        supportingContent = { Text("只改变房间呈现，不修改物件或摆放正本。") },
                    )
                    switchItem(
                        checked = habitat.showObjectSourceStatus,
                        onCheckedChange = { value ->
                            vm.updateSettings { it.copy(habitatSetting = it.habitatSetting.copy(showObjectSourceStatus = value)) }
                        },
                        headlineContent = { Text("显示来源状态") },
                        supportingContent = { Text("显示已删除、未恢复或受限等安全占位状态。") },
                    )
                }
            }

            item("journal") {
                CardGroup(title = { Text("Activity Journal 显示偏好") }) {
                    switchItem(
                        checked = habitat.journalShowSummaries,
                        onCheckedChange = { value ->
                            vm.updateSettings { it.copy(habitatSetting = it.habitatSetting.copy(journalShowSummaries = value)) }
                        },
                        headlineContent = { Text("显示日 / 周 / 月摘要") },
                    )
                    switchItem(
                        checked = habitat.journalShowPeriodComparison,
                        enabled = habitat.journalShowSummaries,
                        onCheckedChange = { value ->
                            vm.updateSettings { it.copy(habitatSetting = it.habitatSetting.copy(journalShowPeriodComparison = value)) }
                        },
                        headlineContent = { Text("显示上周期对比") },
                    )
                    item(
                        onClick = { nav.navigate(Screen.ActivityJournal) },
                        headlineContent = { Text("打开 Activity Journal") },
                        supportingContent = { Text("查看同一份真实活动记录与 Task Cost 关联。") },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                }
            }
        }
    }
}
