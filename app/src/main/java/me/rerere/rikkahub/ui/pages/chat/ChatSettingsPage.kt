package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.pages.setting.SettingVM
import me.rerere.rikkahub.ui.pages.assistant.detail.AssistantDetailVM
import me.rerere.rikkahub.ui.pages.assistant.detail.BackgroundPicker
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.pages.search.SearchIndexMaintenanceVM
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import kotlin.uuid.Uuid
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.ChartColumn
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.InLove
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.UIAvatar
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.theme.CustomColors

@Composable
fun ChatSettingsPage(assistantId: String, currentId: String? = null) {
    val navController = LocalNavController.current
    val settings = LocalSettings.current
    val assistant = runCatching { Uuid.parse(assistantId) }.getOrNull()
        ?.let(settings::getAssistantById)
        ?: settings.getCurrentAssistant()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("聊天设置") },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                CardGroup {
                    item(
                        onClick = { navController.navigate(Screen.AssistantDetail(assistant.id.toString())) },
                        leadingContent = {
                            UIAvatar(
                                name = assistant.name,
                                value = assistant.avatar,
                                modifier = Modifier.size(52.dp),
                            )
                        },
                        supportingContent = { Text("Aire 与智能") },
                        trailingContent = { TrailingArrow() },
                        headlineContent = {
                            Text(assistant.name.ifBlank { "Aire" }, style = MaterialTheme.typography.titleMedium)
                        },
                    )
                }
            }

            item {
                CardGroup {
                    item(
                        onClick = { navController.navigate(Screen.WindowPreview(assistant.id.toString(), currentId)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Folder01) },
                        trailingContent = { TrailingArrow() },
                        headlineContent = { Text("窗口与档案") },
                    )
                    item(
                        onClick = { navController.navigate(Screen.Favorite) },
                        leadingContent = { CardGroupIcon(HugeIcons.InLove) },
                        trailingContent = { TrailingArrow() },
                        headlineContent = { Text("收藏的消息") },
                    )
                    item(
                        onClick = { navController.navigate(Screen.Stats) },
                        leadingContent = { CardGroupIcon(HugeIcons.ChartColumn) },
                        trailingContent = { TrailingArrow() },
                        supportingContent = { Text("请求、Token、缓存与费用") },
                        headlineContent = { Text("仪表盘") },
                    )
                }
            }

            item {
                CardGroup {
                    item(
                        onClick = { navController.navigate(Screen.ChatSettingsFolder(assistant.id.toString(), currentId)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Folder01) },
                        trailingContent = { TrailingArrow() },
                        headlineContent = { Text("设置") },
                    )
                }
            }
        }
    }
}

@Composable
private fun TrailingArrow() {
    Column(
        modifier = Modifier.size(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = HugeIcons.ArrowRight01,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}


@Composable
private fun ChatSettingsScaffold(title: String, children: @Composable () -> Unit) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { LargeFlexibleTopAppBar(title = { Text(title) },
            navigationIcon = { BackButton() }, scrollBehavior = scroll, colors = CustomColors.topBarColors) },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) { item { children() } }
    }
}

@Composable
fun ChatSettingsFolderPage(
    id: String,
    currentId: String? = null,
    maintenance: SearchIndexMaintenanceVM = koinViewModel(),
) {
    val nav = LocalNavController.current
    var confirmRebuild by remember { mutableStateOf(false) }
    if (confirmRebuild) {
        SoftwareAlertDialog(
            onDismissRequest = { confirmRebuild = false },
            title = { Text(stringResource(R.string.search_page_rebuild_index)) },
            text = { Text(stringResource(R.string.search_page_rebuild_index_desc)) },
            confirmButton = { TextButton(onClick = { confirmRebuild = false; maintenance.rebuild() }) { Text(stringResource(R.string.confirm)) } },
            dismissButton = { TextButton(onClick = { confirmRebuild = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    ChatSettingsScaffold("设置") {
        CardGroup {
            item(onClick = { nav.navigate(Screen.ChatCompressionSettings(id)) },
                leadingContent = { CardGroupIcon(HugeIcons.Folder01) },
                headlineContent = { Text("压缩设置") }, trailingContent = { TrailingArrow() })
            item(onClick = { nav.navigate(Screen.ChatCacheSettings(currentId)) },
                leadingContent = { CardGroupIcon(HugeIcons.Clock01) },
                headlineContent = { Text("缓存设置") }, trailingContent = { TrailingArrow() })
            item(onClick = { nav.navigate(Screen.ChatBackground(id)) },
                leadingContent = { CardGroupIcon(HugeIcons.Image02) },
                headlineContent = { Text("界面背景") }, trailingContent = { TrailingArrow() })
            item(onClick = { nav.navigate(Screen.InfoOsSetting("FONT")) },
                headlineContent = { Text("字体") }, trailingContent = { TrailingArrow() })
            item(onClick = { nav.navigate(Screen.SettingPreferencesTheme) },
                headlineContent = { Text("主题") }, trailingContent = { TrailingArrow() })
            item(onClick = { nav.navigate(Screen.SettingPreferencesUI) },
                headlineContent = { Text("界面偏好设置") }, trailingContent = { TrailingArrow() })
            item(onClick = { if (!maintenance.running) confirmRebuild = true },
                headlineContent = { Text("搜索维护") },
                supportingContent = {
                    val (current, total) = maintenance.progress
                    Column {
                        Text(when {
                            maintenance.running && total > 0 -> stringResource(R.string.search_page_rebuilding, current, total)
                            maintenance.running -> stringResource(R.string.search_page_rebuilding_simple)
                            maintenance.result == true -> "搜索索引已重建"
                            maintenance.result == false -> "重建失败，可重试"
                            else -> stringResource(R.string.search_page_rebuild_index)
                        })
                        if (maintenance.running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                },
                trailingContent = { TrailingArrow() })

        }
    }
}

@Composable
fun ChatCacheSettingsPage(currentId: String?) {
    val window = remember(currentId) { currentId?.let { runCatching { Uuid.parse(it) }.getOrNull() } }
    ChatSettingsScaffold("缓存设置") {
        if (window == null) {
            Text("请从准备继续聊天的窗口打开缓存设置。")
        } else {
            CacheKeepAliveCard(window)
        }
    }
}

/** All history compression limits live here, not in memory extraction. */
@Composable
fun ChatCompressionSettingsPage(id: String, vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val nav = LocalNavController.current
    ChatSettingsScaffold("压缩设置") {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            CardGroup {
                switchItem(checked = settings.enableAutoCompress,
                    onCheckedChange = { value -> vm.updateSettings { it.copy(enableAutoCompress = value) } },
                    headlineContent = { Text("自动压缩") },
                    supportingContent = { Text("关闭后仍可手动压缩，原话保留。") })
                switchItem(checked = settings.enableProactiveCompress,
                    onCheckedChange = { value -> vm.updateSettings { it.copy(enableProactiveCompress = value) } },
                    enabled = settings.enableAutoCompress,
                    headlineContent = { Text("无感压缩") })
                formItem(headlineContent = { Text("距离上限提前压缩（K token）") }) {
                    CompressionNumberField("提前量", settings.autoCompressHeadroomTokens / 1000, 1..128) { value ->
                        vm.updateSettings { it.copy(autoCompressHeadroomTokens = value * 1000) }
                    }
                }
                formItem(headlineContent = { Text("默认保留原话条数") }) {
                    CompressionNumberField("保留条数", settings.compressKeepRecentMessages, 2..1000) { value ->
                        vm.updateSettings { it.copy(compressKeepRecentMessages = value) }
                    }
                }
                formItem(headlineContent = { Text("压缩最大输出额度（token）") }) {
                    CompressionNumberField("输出额度", settings.compressionOutputTokens, 512..131072) { value ->
                        vm.updateSettings { it.copy(compressionOutputTokens = value) }
                    }
                }
                formItem(headlineContent = { Text("摘要目标长度（token）") }) {
                    CompressionNumberField("摘要目标", settings.compressionSummaryTargetTokens, 256..3072) { value ->
                        vm.updateSettings { it.copy(compressionSummaryTargetTokens = value) }
                    }
                }
            }
            if (settings.enableAutoCompress) CardGroup {
                formItem(headlineContent = { Text("普通自动压缩比例（%）") }) {
                    CompressionNumberField("比例", (settings.autoCompressThreshold * 100f).toInt(), 50..95) { value ->
                        vm.updateSettings { it.copy(autoCompressThreshold = value / 100f) }
                    }
                }
                formItem(headlineContent = { Text("新增对话自动阈值（K token）") }) {
                    CompressionNumberField("阈值", settings.autoCompressTokenThreshold / 1000, 20..120) { value ->
                        vm.updateSettings { it.copy(autoCompressTokenThreshold = value * 1000) }
                    }
                }
            }
            CardGroup {
                item(onClick = { nav.navigate(Screen.ChatCompressionModels(id)) },
                    headlineContent = { Text("模型与提示词") }, trailingContent = { TrailingArrow() })
            }
        }
    }
}

@Composable
private fun CompressionNumberField(label: String, value: Int, range: IntRange, onCommit: (Int) -> Unit) {
    var draft by remember(value) { mutableStateOf(value.toString()) }
    val focusManager = LocalFocusManager.current
    var wasFocused by remember { mutableStateOf(false) }
    val parsed = draft.toIntOrNull()
    val error = parsed == null || parsed !in range
    fun commit() {
        val number = draft.toIntOrNull()
        if (number != null && number in range) {
            if (number != value) onCommit(number)
        } else draft = value.toString()
    }
    OutlinedTextField(
        value = draft, onValueChange = { text -> if (text.length <= 8 && text.all(Char::isDigit)) draft = text },
        modifier = Modifier.fillMaxWidth().onFocusChanged { state ->
            if (wasFocused && !state.isFocused) commit()
            wasFocused = state.isFocused
        },
        singleLine = true, label = { Text(label) }, isError = error,
        supportingText = { if (error) Text("${range.first}–${range.last}") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { commit(); focusManager.clearFocus() }),
    )
}

@Composable
fun ChatBackgroundPage(id: String) {
    val vm: AssistantDetailVM = koinViewModel(parameters = { parametersOf(id) })
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    ChatSettingsScaffold("界面背景") {
        CardGroup {
            switchItem(checked = assistant.useGradientBackground,
                onCheckedChange = { vm.update(assistant.copy(useGradientBackground = it)) },
                headlineContent = { Text("渐变背景") })
            if (!assistant.useGradientBackground) {
                formItem(headlineContent = { Text("聊天背景") }) {
                    BackgroundPicker(background = assistant.background,
                        backgroundOpacity = assistant.backgroundOpacity,
                        onUpdate = { vm.update(assistant.copy(background = it)) })
                }
                if (assistant.background != null) formItem(headlineContent = { Text("背景不透明度") }) {
                    Slider(value = assistant.backgroundOpacity.coerceIn(0f, 1f), valueRange = 0f..1f,
                        onValueChange = { vm.update(assistant.copy(backgroundOpacity = it)) })
                }
            }
        }
    }
}
