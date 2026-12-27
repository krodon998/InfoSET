package me.rerere.rikkahub.ui.pages.assistant.detail

import android.Manifest
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ui.toast.ToastType
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Calendar03
import me.rerere.hugeicons.stroke.ChartLineData01
import me.rerere.hugeicons.stroke.ClipboardPaste
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.JavaScript
import me.rerere.hugeicons.stroke.MessageQuestion
import me.rerere.hugeicons.stroke.SmartPhone01
import me.rerere.hugeicons.stroke.Tap01
import me.rerere.hugeicons.stroke.VolumeHigh
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.phoneuse.PhoneUseManager
import me.rerere.rikkahub.phoneuse.isPhoneUseCheckedInSystem
import me.rerere.rikkahub.phoneuse.isFloatingChatWindowOn
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.CardGroupScope
import me.rerere.rikkahub.ui.components.ui.permission.PermissionInfo
import me.rerere.rikkahub.ui.components.ui.permission.PermissionManager
import me.rerere.rikkahub.ui.components.ui.permission.rememberPermissionState
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.hasUsageStatsPermission
import me.rerere.rikkahub.utils.openAccessibilitySettings
import me.rerere.rikkahub.utils.openUsageAccessSettings
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

@Composable
fun AssistantLocalToolPage(id: String) {
    val vm: AssistantDetailVM = koinViewModel(
        parameters = {
            parametersOf(id)
        }
    )
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(stringResource(R.string.assistant_page_tab_local_tools))
                },
                navigationIcon = {
                    BackButton()
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        AssistantLocalToolContent(
            innerPadding = innerPadding,
            assistant = assistant,
            onUpdate = { vm.update(it) }
        )
    }
}

@Composable
private fun AssistantLocalToolContent(
    innerPadding: PaddingValues,
    assistant: Assistant,
    onUpdate: (Assistant) -> Unit
) {
    if (assistant.isSecretary) {
        val tools = listOf(
            "infoset_tasks" to "待办", "infoset_reading" to "阅读",
            "infoset_event_inbox" to "事件", "infoset_app_local_search" to "应用内搜索",
            "activity_journal" to "工作记录", "infoset_now_manage" to "此刻（已公开内容）")
        Column(Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CardGroup {
                tools.forEach { (name, label) ->
                    switchItem(checked = name in assistant.secretaryLocalReads,
                        onCheckedChange = { checked ->
                            onUpdate(assistant.copy(secretaryLocalReads = if (checked) assistant.secretaryLocalReads + name
                                else assistant.secretaryLocalReads - name))
                        }, headlineContent = { Text(label) })
                }
            }
            Text("仅在委托者原有权限和当前委托范围内读取，不会扩大权限。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val navController = LocalNavController.current
    val settingsStore: SettingsStore = koinInject()
    val toolSettings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    var overlayAllowed by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(context)) }
    val floatingReady = overlayAllowed && toolSettings.displaySetting.enableFloatingChatWindow
    val phoneUseManager: PhoneUseManager = koinInject()
    val phoneUseServiceOn = phoneUseManager.controller.collectAsStateWithLifecycle().value != null
    // 系统设置里勾选着但服务没连上：被系统停掉了，要关掉重开。从系统设置回来时重新读
    var phoneUseCheckedInSystem by remember { mutableStateOf(isPhoneUseCheckedInSystem(context)) }
    var usageGranted by remember { mutableStateOf(context.hasUsageStatsPermission()) }
    LifecycleResumeEffect(Unit) {
        overlayAllowed = android.provider.Settings.canDrawOverlays(context)
        usageGranted = context.hasUsageStatsPermission()
        phoneUseCheckedInSystem = isPhoneUseCheckedInSystem(context)
        onPauseOrDispose {}
    }
    val phoneUseServiceStopped = !phoneUseServiceOn && phoneUseCheckedInSystem
    val permissionRequiredText =
        stringResource(R.string.assistant_page_local_tools_screen_time_permission_required)
    val floatingWindowRequiredText =
        stringResource(R.string.assistant_page_local_tools_phone_use_floating_window_required)
    val enableServiceText = stringResource(R.string.assistant_page_local_tools_phone_use_enable_service)
    val restartServiceText = stringResource(R.string.assistant_page_local_tools_phone_use_restart_service)

    val calendarPermissionState = rememberPermissionState(
        permissions = setOf(
            PermissionInfo(
                permission = Manifest.permission.READ_CALENDAR,
                displayName = { Text(stringResource(R.string.permission_calendar_read)) },
                usage = { Text(stringResource(R.string.permission_calendar_read_desc)) },
                required = true
            ),
            PermissionInfo(
                permission = Manifest.permission.WRITE_CALENDAR,
                displayName = { Text(stringResource(R.string.permission_calendar_write)) },
                usage = { Text(stringResource(R.string.permission_calendar_write_desc)) },
                required = true
            ),
        )
    )
    PermissionManager(permissionState = calendarPermissionState)

    var pendingTool by rememberSaveable(assistant.id.toString()) { mutableStateOf<String?>(null) }
    val calendarGranted = calendarPermissionState.allPermissionsGranted
    LaunchedEffect(pendingTool, calendarGranted, usageGranted, floatingReady, phoneUseServiceOn) {
        val option = when (pendingTool) {
            "calendar" -> LocalToolOption.Calendar.takeIf { calendarGranted }
            "phone" -> LocalToolOption.PhoneUse.takeIf { floatingReady && phoneUseServiceOn }
            "usage" -> LocalToolOption.ScreenTime.takeIf { usageGranted }
            else -> null
        }
        if (option != null) {
            pendingTool = null
            if (option !in assistant.localTools) onUpdate(assistant.copy(localTools = assistant.localTools + option))
        }
    }

    fun toggleLocalTool(option: LocalToolOption, enabled: Boolean) {
        pendingTool = null
        // 没有悬浮窗就看不到 AI 在做什么、也不方便随时停下，先去把它打开，这次不开启工具
        if (enabled && option == LocalToolOption.PhoneUse &&
            !isFloatingChatWindowOn(context, settingsStore.settingsFlow.value)
        ) {
            pendingTool = "phone"
            toaster.show(message = floatingWindowRequiredText, type = ToastType.Warning)
            navController.navigate(Screen.SettingPreferencesNotification)
            return
        }
        // 无障碍服务连接后再启用工具
        if (enabled && option == LocalToolOption.PhoneUse && !phoneUseServiceOn) {
            toaster.show(
                message = if (phoneUseServiceStopped) restartServiceText else enableServiceText,
                type = ToastType.Warning,
            )
            pendingTool = "phone"
            context.openAccessibilitySettings()
            return
        }
        if (enabled && option == LocalToolOption.ScreenTime && !context.hasUsageStatsPermission()) {
            toaster.show(message = permissionRequiredText, type = ToastType.Warning)
            pendingTool = "usage"
            context.openUsageAccessSettings()
            return
        }
        if (enabled && option == LocalToolOption.Calendar && !calendarPermissionState.allPermissionsGranted) {
            pendingTool = "calendar"
            calendarPermissionState.requestPermissions()
            return
        }
        val newLocalTools = if (enabled) {
            assistant.localTools + option
        } else {
            assistant.localTools - option
        }
        onUpdate(assistant.copy(localTools = newLocalTools))
    }

    fun CardGroupScope.toolItem(
        option: LocalToolOption,
        icon: ImageVector,
        title: @Composable () -> Unit,
        description: @Composable () -> Unit,
    ) {
        val checked = assistant.localTools.contains(option)
        switchItem(
            checked = checked,
            onCheckedChange = { toggleLocalTool(option, it) },
            // 图标底色跟着开关状态变化
            leadingContent = {
                CardGroupIcon(
                    icon = icon,
                    containerColor = if (checked) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (checked) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            },
            supportingContent = {
                Column {
                    description()
                    if (option == LocalToolOption.PhoneUse && (!floatingReady || !phoneUseServiceOn)) {
                        TextButton(onClick = { toggleLocalTool(option, true) }) {
                            Text(if (!floatingReady) "设置悬浮窗权限与开关" else if (phoneUseServiceStopped) "重新启用无障碍服务" else "启用无障碍服务")
                        }
                    }
                    if (option == LocalToolOption.Calendar && !calendarGranted) {
                        TextButton(onClick = { toggleLocalTool(option, true) }) { Text("授权读取和写入日历") }
                    }
                    if (option == LocalToolOption.ScreenTime && !usageGranted) {
                        TextButton(onClick = { toggleLocalTool(option, true) }) { Text("授权使用情况访问") }
                    }
                }
            },
            headlineContent = title,
        )
    }

    fun CardGroupScope.toolItem(
        option: LocalToolOption,
        icon: ImageVector,
        @StringRes title: Int,
        @StringRes description: Int,
    ) = toolItem(
        option = option,
        icon = icon,
        title = { Text(stringResource(title)) },
        description = { Text(stringResource(description)) },
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(innerPadding)
            .padding(bottom = 16.dp)
            .imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CardGroup {
            toolItem(
                option = LocalToolOption.JavascriptEngine,
                icon = HugeIcons.JavaScript,
                title = R.string.assistant_page_local_tools_javascript_engine_title,
                description = R.string.assistant_page_local_tools_javascript_engine_desc,
            )
            toolItem(
                option = LocalToolOption.TimeInfo,
                icon = HugeIcons.Clock01,
                title = R.string.assistant_page_local_tools_time_info_title,
                description = R.string.assistant_page_local_tools_time_info_desc,
            )
            toolItem(
                option = LocalToolOption.Clipboard,
                icon = HugeIcons.ClipboardPaste,
                title = R.string.assistant_page_local_tools_clipboard_title,
                description = R.string.assistant_page_local_tools_clipboard_desc,
            )
            toolItem(
                option = LocalToolOption.Tts,
                icon = HugeIcons.VolumeHigh,
                title = R.string.assistant_page_local_tools_tts_title,
                description = R.string.assistant_page_local_tools_tts_desc,
            )
            toolItem(
                option = LocalToolOption.AskUser,
                icon = HugeIcons.MessageQuestion,
                title = R.string.assistant_page_local_tools_ask_user_title,
                description = R.string.assistant_page_local_tools_ask_user_desc,
            )
            toolItem(
                option = LocalToolOption.ScreenTime,
                icon = HugeIcons.SmartPhone01,
                title = R.string.assistant_page_local_tools_screen_time_title,
                description = R.string.assistant_page_local_tools_screen_time_desc,
            )
            toolItem(
                option = LocalToolOption.Calendar,
                icon = HugeIcons.Calendar03,
                title = R.string.assistant_page_local_tools_calendar_title,
                description = R.string.assistant_page_local_tools_calendar_desc,
            )
            toolItem(
                option = LocalToolOption.ChartDisplay,
                icon = HugeIcons.ChartLineData01,
                title = R.string.assistant_page_local_tools_chart_display_title,
                description = R.string.assistant_page_local_tools_chart_display_desc,
            )
            toolItem(
                option = LocalToolOption.Mailbox,
                icon = HugeIcons.MessageQuestion,
                title = R.string.assistant_page_local_tools_mailbox_title,
                description = R.string.assistant_page_local_tools_mailbox_desc,
            )
            // 只有 github 渠道的 Android 11 及以上才有
            if (PhoneUseManager.isSupported) {
                toolItem(
                    option = LocalToolOption.PhoneUse,
                    icon = HugeIcons.Tap01,
                    title = { Text(stringResource(R.string.assistant_page_local_tools_phone_use_title)) },
                    description = {
                        Column {
                            Text(stringResource(R.string.assistant_page_local_tools_phone_use_desc))
                            // 开了工具但服务没开时模型调用会直接报错，在这里说明原因
                            if (LocalToolOption.PhoneUse in assistant.localTools && !phoneUseServiceOn) {
                                Text(
                                    text = stringResource(
                                        if (phoneUseServiceStopped) {
                                            R.string.assistant_page_local_tools_phone_use_service_stopped
                                        } else {
                                            R.string.assistant_page_local_tools_phone_use_service_off
                                        }
                                    ),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}
