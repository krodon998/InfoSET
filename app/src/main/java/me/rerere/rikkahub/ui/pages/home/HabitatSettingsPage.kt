package me.rerere.rikkahub.ui.pages.home

import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.hugeicons.stroke.Notification01
import me.rerere.hugeicons.stroke.Database02
import me.rerere.hugeicons.stroke.Settings02
import me.rerere.hugeicons.stroke.Book01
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
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    val folders = listOf(
        Triple("notification", "通知", HugeIcons.Notification01),
        Triple("data", "数据管理", HugeIcons.Database02),
        Triple("room", "房间显示偏好", HugeIcons.Settings02),
        Triple("journal", "活动记录", HugeIcons.Book01),
    )
    androidx.activity.compose.BackHandler(folder != null) { folder = null }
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
                title = { Text(folders.firstOrNull { it.first == folder }?.second ?: "栖所设置") },
                navigationIcon = {
                    if (folder == null) BackButton()
                    else androidx.compose.material3.IconButton({ folder = null }) {
                        Icon(HugeIcons.ArrowRight01, "返回设置", Modifier.rotate(180f))
                    }
                },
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
            if (folder == null) item("folders") {
                CardGroup {
                    folders.forEach { (id, title, icon) ->
                        item(onClick = { folder = id },
                            leadingContent = { CardGroupIcon(icon) },
                            headlineContent = { Text(title) },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, null) })
                    }
                }
            }
            if (folder == "notification") item("notification") {
                CardGroup {
                    switchItem(
                        checked = notification.enabled,
                        onCheckedChange = { enabled -> updateNotification { it.copy(enabled = enabled) } },
                        headlineContent = { Text("允许栖所内部提醒") },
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

            if (folder == "data") item("data") {
                CardGroup {
                    item(
                        onClick = { nav.navigate(Screen.Backup) },
                        headlineContent = { Text("导出 / 恢复栖所") },
                        supportingContent = {
                            Text("可选房间布局、物件、摆放与关联。")
                        },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                }
            }

            if (folder == "room") item("room") {
                CardGroup {
                    switchItem(
                        checked = habitat.compactObjectLabels,
                        onCheckedChange = { value ->
                            vm.updateSettings { it.copy(habitatSetting = it.habitatSetting.copy(compactObjectLabels = value)) }
                        },
                        headlineContent = { Text("紧凑物件标签") },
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

            if (folder == "journal") item("journal") {
                CardGroup {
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
                        headlineContent = { Text("打开活动记录") },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                }
            }
        }
    }
}
