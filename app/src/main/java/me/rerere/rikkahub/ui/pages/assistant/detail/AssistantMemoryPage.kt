package me.rerere.rikkahub.ui.pages.assistant.detail

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import androidx.annotation.StringRes
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.Database02
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Settings03
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import me.rerere.rikkahub.ui.pages.software.MemoryGalaxyHeader
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.ObservationSurface
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.MemoryConsolidationStatus
import me.rerere.rikkahub.data.datastore.AUTO_COMPRESS_THRESHOLD_RANGE
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.groupByDirectory
import me.rerere.rikkahub.data.model.memoryTitleOf
import me.rerere.rikkahub.data.repository.ConversationRepository
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ui.components.ai.ExtensionEmptyState
import me.rerere.rikkahub.ui.components.ai.ModelField
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.ReasoningButton
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.PagerTab
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.pages.memory.resultText
import me.rerere.rikkahub.ui.pages.software.MemoryStarMap
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.ui.components.RikkaConfirmDialog
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

// 总览先把原文档案、工作记忆和请求上下文分开；文件页继续负责直接编辑工作记忆。
private enum class MemoryTab(
    override val icon: ImageVector,
    @param:StringRes private val labelRes: Int,
) : PagerTab {
    OVERVIEW(HugeIcons.Database02, R.string.memory_universe_overview),
    FILES(HugeIcons.Brain02, R.string.assistant_page_manage_memory_title),
    SETTINGS(HugeIcons.Settings03, R.string.settings);

    override val label: String
        @Composable get() = stringResource(labelRes)
}

@Composable
fun AssistantMemoryPage(
    id: String,
    libraryKey: String? = null,
    management: Boolean = false,
    isAxisRoot: Boolean = false,
) {
    val vm: AssistantDetailVM = koinViewModel(
        key = libraryKey?.let { "set-memory/$id/$it" },
        parameters = {
            parametersOf(id)
        }
    )
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val providers by vm.providers.collectAsStateWithLifecycle()
    val memories by vm.memories.collectAsStateWithLifecycle()
    val memoryAtoms by vm.memoryAtoms.collectAsStateWithLifecycle()
    val visibleMemoryAtoms = memoryAtoms.filter { it.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED }
    val consolidation by vm.memoryConsolidation.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    val context = LocalContext.current
    val conversationRepository = koinInject<ConversationRepository>()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val managementTabs = listOf(MemoryTab.FILES, MemoryTab.SETTINGS)
    val pagerState = rememberPagerState(initialPage = managementTabs.indexOf(MemoryTab.SETTINGS)) { managementTabs.size }
    val scope = rememberCoroutineScope()
    val returnToMap = navController::popBackStack

    Scaffold(
        topBar = {
            if (management) LargeFlexibleTopAppBar(
                title = {
                    Text(stringResource(R.string.memory_universe_title))
                },
                navigationIcon = {
                    SoftwareVisualHost {
                        RoundBack(returnToMap, stringResource(R.string.back), Modifier.testTag("memory.management.back"))
                    }
                },
                actions = {
                    if (managementTabs[pagerState.currentPage] == MemoryTab.FILES) {
                        IconButton(onClick = { navController.navigate(Screen.MemoryFile(vm.memoryId, null)) }) {
                            Icon(HugeIcons.Add01, contentDescription = stringResource(R.string.add))
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = if (isAxisRoot) WindowInsets.statusBars else ScaffoldDefaults.contentWindowInsets,
        containerColor = if (management) CustomColors.topBarColors.containerColor else NightPalette.base,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (!management) {
                Box(Modifier.fillMaxSize().testTag("memory.galaxy.overview")) {
                    MemoryStarMap(
                        memoryId = vm.memoryId,
                        atoms = visibleMemoryAtoms,
                        modifier = Modifier.fillMaxSize(),
                        onOpenMarkdownSource = { path ->
                            navController.navigate(Screen.MemoryFile(vm.memoryId, path))
                        },
                        onOpenChatSource = { conversationId, messageId ->
                            scope.launch {
                                val sourceId = runCatching { Uuid.parse(conversationId) }.getOrNull()
                                val exists = sourceId?.let {
                                    conversationRepository.getConversationById(it) != null
                                } == true
                                if (exists) {
                                    navController.openChatSurface(
                                        Screen.Chat(
                                            id = conversationId,
                                            messageId = messageId,
                                        )
                                    )
                                } else {
                                    Toast.makeText(context, "来源聊天已不可用", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onUpdateAtom = vm::updateMemoryAtom,
                        onDeleteAtom = vm::deleteMemoryAtom,
                    )
                    SoftwareVisualHost {
                        ObservationSurface {
                            Row(
                                Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = if (isAxisRoot) Arrangement.End else Arrangement.SpaceBetween,
                            ) {
                                if (!isAxisRoot) RoundBack(navController::popBackStack, stringResource(R.string.back))
                                IconButton(
                                    onClick = { navController.navigate(Screen.AssistantMemory(id, management = true)) { launchSingleTop = true } },
                                    modifier = Modifier.testTag("memory.galaxy.settings"),
                                ) {
                                    Icon(HugeIcons.Settings03, stringResource(R.string.settings), tint = Infoset.palette.ink)
                                }
                            }
                        }
                    }
                }
            } else {
                PrimaryTabRow(selectedTabIndex = managementTabs[pagerState.currentPage].ordinal) {
                    MemoryTab.entries.forEach { tab ->
                        Tab(
                            selected = managementTabs[pagerState.currentPage] == tab,
                            onClick = {
                                if (tab == MemoryTab.OVERVIEW) returnToMap()
                                else scope.launch { pagerState.animateScrollToPage(managementTabs.indexOf(tab)) }
                            },
                            text = { Text(tab.label) },
                        )
                    }
                }
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().weight(1f)) { page ->
                    if (managementTabs[page] == MemoryTab.FILES) {
                        MemoryFilesTab(
                            memories = memories,
                            consolidation = consolidation.takeIf { assistant.enableMemory },
                            onOrganizeMemory = { vm.organizeMemory() },
                            onOpenMemory = { path -> navController.navigate(Screen.MemoryFile(vm.memoryId, path)) },
                            onDeleteMemory = { vm.deleteMemory(it) },
                            onOpenSettings = {
                                scope.launch { pagerState.animateScrollToPage(managementTabs.indexOf(MemoryTab.SETTINGS)) }
                            },
                        )

                    } else {
                        MemorySettingsTab(
                            assistant = assistant,
                            settings = settings,
                            providers = providers,
                            onUpdateAssistant = { vm.update(it) },
                            onUpdateSettings = { vm.updateSettings { _ -> it } },
                            management = {
                                SoftwareVisualHost { MemoryWorkbench(vm.memoryId, settings) { edit -> vm.updateSettings(edit) } }
                                SoftwareVisualHost { MemoryGalaxyHeader(vm.memoryId, visibleMemoryAtoms) }
                                MemoryManagementItems(
                                    assistant, visibleMemoryAtoms.size, memories.size, consolidation.takeIf { assistant.enableMemory },
                                    onOpenArchive = { navController.navigate(Screen.History) },
                                    onOpenFiles = { scope.launch { pagerState.scrollToPage(managementTabs.indexOf(MemoryTab.FILES)) } },
                                    onOpenRecall = { navController.navigate(Screen.MemoryRecallInspector(vm.memoryId)) },
                                    onOrganizeMemory = vm::organizeMemory,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryManagementItems(
    assistant: Assistant,
    atomCount: Int,
    memoryCount: Int,
    consolidation: MemoryConsolidationStatus?,
    onOpenArchive: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenRecall: () -> Unit,
    onOrganizeMemory: () -> Unit,
) {
    CardGroup(
        title = { Text(stringResource(R.string.memory_universe_for_assistant, assistant.name)) },
    ) {
        item(
            onClick = onOpenArchive,
            headlineContent = { Text(stringResource(R.string.memory_universe_archive)) },
            supportingContent = { Text(stringResource(R.string.memory_universe_archive_desc)) },
            trailingContent = { Text(stringResource(R.string.memory_universe_open)) },
        )
        item(
            onClick = onOpenRecall,
            headlineContent = { Text(stringResource(R.string.memory_universe_working)) },
            supportingContent = { Text(stringResource(R.string.memory_universe_working_desc)) },
            trailingContent = {
                Text(stringResource(R.string.memory_universe_entry_count, atomCount))
            },
        )
        item(
            onClick = onOpenFiles,
            headlineContent = { Text(stringResource(R.string.memory_universe_documents)) },
            supportingContent = { Text(stringResource(R.string.memory_universe_documents_desc)) },
            trailingContent = { Text(stringResource(R.string.memory_universe_entry_count, memoryCount)) },
        )
        item(
            onClick = onOpenRecall,
            headlineContent = { Text(stringResource(R.string.memory_recall_inspector)) },
            supportingContent = { Text(stringResource(R.string.memory_recall_inspector_desc)) },
            trailingContent = { Text(stringResource(R.string.memory_universe_open)) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.memory_universe_context)) },
            supportingContent = { Text(stringResource(R.string.memory_universe_context_desc)) },
            trailingContent = { Text(stringResource(R.string.memory_universe_follows_chat)) },
        )
    }

    if (consolidation != null) {
        MemoryConsolidationSection(
            status = consolidation,
            onOrganize = onOrganizeMemory,
        )
    }

    CardGroup(
        title = { Text(stringResource(R.string.memory_universe_rules_title)) },
    ) {
        item(
            headlineContent = { Text(stringResource(R.string.memory_universe_unknown_time)) },
            supportingContent = { Text(stringResource(R.string.memory_universe_unknown_time_desc)) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.memory_universe_worker)) },
            supportingContent = { Text(stringResource(R.string.memory_universe_worker_desc)) },
        )
    }
}

@Composable
private fun MemorySettingsTab(
    assistant: Assistant,
    settings: Settings,
    providers: List<ProviderSetting>,
    onUpdateAssistant: (Assistant) -> Unit,
    onUpdateSettings: (Settings) -> Unit,
    management: @Composable () -> Unit,
) {
    val chatModel = settings.findModelById(assistant.chatModelId ?: settings.chatModelId)
    val memoryToolsAvailable = assistant.enableMemory &&
        chatModel?.abilities?.contains(ModelAbility.TOOL) == true
    val memoryModel = rememberModelListState(
        modelId = settings.memoryModelId,
        providers = providers,
        type = ModelType.CHAT,
    )
    ModelListSheet(state = memoryModel) { model ->
        onUpdateSettings(settings.copy(memoryModelId = model.id))
    }

    var showTimeReminderIntervalDialog by remember(assistant.id) { mutableStateOf(false) }
    var timeReminderIntervalInput by remember(assistant.id) { mutableStateOf("") }

    if (showTimeReminderIntervalDialog) {
        val interval = timeReminderIntervalInput.toIntOrNull()?.takeIf { it > 0 }
        AlertDialog(
            onDismissRequest = { showTimeReminderIntervalDialog = false },
            title = { Text(stringResource(R.string.assistant_page_time_reminder_interval)) },
            text = {
                TextField(
                    value = timeReminderIntervalInput,
                    onValueChange = { timeReminderIntervalInput = it },
                    label = { Text(stringResource(R.string.assistant_page_time_reminder_interval_label)) },
                    supportingText = { Text(stringResource(R.string.assistant_page_time_reminder_interval_hint)) },
                    isError = interval == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = interval != null,
                    onClick = {
                        interval?.let {
                            onUpdateAssistant(assistant.copy(timeReminderIntervalMinutes = it))
                        }
                        showTimeReminderIntervalDialog = false
                    },
                ) {
                    Text(stringResource(R.string.assistant_page_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimeReminderIntervalDialog = false }) {
                    Text(stringResource(R.string.assistant_page_cancel))
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        management()
        CardGroup {
            formItem(
                headlineContent = { Text(stringResource(R.string.setting_model_page_memory_model)) },
                supportingContent = { Text(stringResource(R.string.setting_model_page_memory_model_desc)) },
            ) {
                ModelField(
                    model = memoryModel.currentModel,
                    onClick = { memoryModel.open() },
                    placeholder = stringResource(R.string.setting_model_page_memory_model_follow_fast),
                    onClear = {
                        onUpdateSettings(settings.copy(memoryModelId = null))
                    },
                )
            }
            if (memoryModel.currentModel != null) {
                item(
                    headlineContent = { Text(stringResource(R.string.assistant_page_thinking_budget)) },
                    trailingContent = {
                        ReasoningButton(
                            reasoningLevel = settings.memoryModelReasoningLevel,
                            onUpdateReasoningLevel = {
                                onUpdateSettings(settings.copy(memoryModelReasoningLevel = it))
                            },
                        )
                    },
                )
            }
            item(
                headlineContent = { Text(stringResource(R.string.memory_recall_inspector)) },
                supportingContent = { Text(stringResource(R.string.memory_recall_inspector_desc)) },
            )
        }

        CardGroup(title = { Text("记忆处理链") }) {
            item(
                headlineContent = { Text("原文 → 原子记忆") },
                supportingContent = {
                    Text("记忆整理模型只从用户原话提取稳定事实，打上时间、人物、主题、来源消息与关系标记。")
                },
                trailingContent = {
                    CardGroupValue(
                        memoryModel.currentModel?.let { it.displayName.ifBlank { it.modelId } }
                            ?: "跟随快速模型"
                    )
                },
            )
            item(
                headlineContent = { Text("原子记忆 → 叙说上下文") },
                supportingContent = {
                    Text("原子就是正式记忆事实层；Context Composer 每轮按相关性与预算组成提示词，需要原话时再召回 Archive。")
                },
                trailingContent = { CardGroupValue("本地编排") },
            )
            item(
                headlineContent = { Text("原子记忆 → 记忆之宇") },
                supportingContent = {
                    Text("原子写入后立即成为可定位的星星；后台模型可归入已有星系，Aire 可在叙说里创建星系、改名与调整归属。")
                },
                trailingContent = { CardGroupValue("即时投影") },
            )
            item(
                headlineContent = { Text("叙说内记忆工具") },
                supportingContent = {
                    Text("开启记忆并使用支持工具的聊天模型后，Aire 可直接读、写、更新、遗忘、召回原文，也可管理星系与星星归属。")
                },
                trailingContent = {
                    CardGroupValue(
                        when {
                            memoryToolsAvailable -> "已开放"
                            assistant.enableMemory -> "模型缺少工具能力"
                            else -> "未开启"
                        }
                    )
                },
            )
        }

        CardGroup {
            switchItem(
                checked = assistant.enableMemory,
                onCheckedChange = {
                    onUpdateAssistant(
                        assistant.copy(
                            enableMemory = it
                        )
                    )
                },
                supportingContent = { Text(stringResource(R.string.assistant_page_memory_desc)) },
                headlineContent = { Text(stringResource(R.string.assistant_page_memory)) },
            )
            switchItem(
                checked = assistant.useGlobalMemory,
                onCheckedChange = {
                    onUpdateAssistant(
                        assistant.copy(
                            useGlobalMemory = it
                        )
                    )
                },
                enabled = assistant.enableMemory,
                supportingContent = { Text(stringResource(R.string.assistant_page_global_memory_desc)) },
                headlineContent = { Text(stringResource(R.string.assistant_page_global_memory)) },
            )
            switchItem(
                checked = assistant.autoConsolidateMemory,
                onCheckedChange = {
                    onUpdateAssistant(
                        assistant.copy(
                            autoConsolidateMemory = it
                        )
                    )
                },
                enabled = assistant.enableMemory,
                supportingContent = { Text(stringResource(R.string.assistant_page_memory_auto_dream_desc)) },
                headlineContent = { Text(stringResource(R.string.assistant_page_memory_auto_dream)) },
            )
            switchItem(
                checked = assistant.enableRecentChatsReference,
                onCheckedChange = {
                    onUpdateAssistant(
                        assistant.copy(
                            enableRecentChatsReference = it
                        )
                    )
                },
                supportingContent = { Text(stringResource(R.string.assistant_page_recent_chats_desc)) },
                headlineContent = { Text(stringResource(R.string.assistant_page_recent_chats)) },
            )
        }

        CardGroup {
            switchItem(
                checked = settings.enableAutoCompress,
                onCheckedChange = {
                    onUpdateSettings(settings.copy(enableAutoCompress = it))
                },
                supportingContent = { Text("长聊达到预算阈值时生成派生检查点，Archive 原文保持不动") },
                headlineContent = { Text("自动压缩与续接") },
            )
            if (settings.enableAutoCompress) {
                formItem(
                    headlineContent = { Text("上下文占用阈值") },
                    supportingContent = { Text("达到模型上下文窗口的此比例时建立检查点") },
                    trailingContent = {
                        CardGroupValue("${(settings.autoCompressThreshold * 100).roundToInt()}%")
                    },
                ) {
                    Slider(
                        value = settings.autoCompressThreshold,
                        onValueChange = {
                            val value = (it * 20).roundToInt() / 20f
                            onUpdateSettings(settings.copy(autoCompressThreshold = value))
                        },
                        valueRange = AUTO_COMPRESS_THRESHOLD_RANGE,
                        steps = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                formItem(
                    headlineContent = { Text("经济压缩阈值") },
                    supportingContent = { Text("超大上下文模型也会在热历史到达此 token 数时建立检查点") },
                    trailingContent = {
                        CardGroupValue("${settings.autoCompressTokenThreshold / 1_000}K")
                    },
                ) {
                    Slider(
                        value = settings.autoCompressTokenThreshold.toFloat(),
                        onValueChange = {
                            val value = (it / 5_000).roundToInt() * 5_000
                            onUpdateSettings(settings.copy(autoCompressTokenThreshold = value))
                        },
                        valueRange = 20_000f..120_000f,
                        steps = 19,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        CardGroup {
            val budgetOptions = listOf<Int?>(null, 32_000, 48_000, 64_000)
            item(
                headlineContent = { Text("请求上下文总预算") },
                supportingContent = {
                    Text("当前消息、最近原文、被动浮现、主动召回工具结果与必要系统上下文共同受此预算约束")
                },
                trailingContent = {
                    TextButton(
                        onClick = {
                            val current = assistant.contextTokenBudgetOverride
                            val next = budgetOptions[(budgetOptions.indexOf(current).takeIf { it >= 0 } ?: 0).let {
                                (it + 1) % budgetOptions.size
                            }]
                            onUpdateAssistant(assistant.copy(contextTokenBudgetOverride = next))
                        },
                    ) {
                        Text(assistant.contextTokenBudgetOverride?.let { "${it / 1_000}K" } ?: "Auto")
                    }
                },
            )
            formItem(
                headlineContent = { Text("被动浮现预算") },
                supportingContent = { Text("只控制每轮自动浮现的少量原子记忆；主动召回按工具结果进入统一总预算") },
                trailingContent = { CardGroupValue("${assistant.contextRecallTokenBudget / 1_000.0}K") },
            ) {
                Slider(
                    value = assistant.contextRecallTokenBudget.toFloat(),
                    onValueChange = {
                        val value = (it / 500).roundToInt() * 500
                        onUpdateAssistant(assistant.copy(contextRecallTokenBudget = value))
                    },
                    valueRange = 1_000f..8_000f,
                    steps = 13,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            formItem(
                headlineContent = { Text("至少保留最近轮次") },
                supportingContent = { Text("预算回落时仍完整保留的最近用户轮次") },
                trailingContent = { CardGroupValue("${assistant.contextMinimumRecentTurns}") },
            ) {
                Slider(
                    value = assistant.contextMinimumRecentTurns.toFloat(),
                    onValueChange = {
                        onUpdateAssistant(
                            assistant.copy(contextMinimumRecentTurns = it.roundToInt().coerceIn(2, 12))
                        )
                    },
                    valueRange = 2f..12f,
                    steps = 9,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        CardGroup {
            switchItem(
                checked = assistant.enableTimeReminder,
                onCheckedChange = {
                    onUpdateAssistant(
                        assistant.copy(
                            enableTimeReminder = it
                        )
                    )
                },
                supportingContent = { Text(stringResource(R.string.assistant_page_time_reminder_desc)) },
                headlineContent = { Text(stringResource(R.string.assistant_page_time_reminder)) },
            )
            if (assistant.enableTimeReminder) {
                item(
                    headlineContent = { Text(stringResource(R.string.assistant_page_time_reminder_interval)) },
                    supportingContent = { Text(stringResource(R.string.assistant_page_time_reminder_interval_desc)) },
                    trailingContent = {
                        Text(
                            text = stringResource(
                                R.string.assistant_page_time_reminder_interval_value,
                                assistant.timeReminderIntervalMinutes
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                    onClick = {
                        timeReminderIntervalInput = assistant.timeReminderIntervalMinutes.toString()
                        showTimeReminderIntervalDialog = true
                    },
                )
            }
        }
    }
}

@Composable
private fun MemoryFilesTab(
    memories: List<MemoryFile>,
    // 为 null 时不显示整理入口
    consolidation: MemoryConsolidationStatus?,
    onOrganizeMemory: () -> Unit,
    onOpenMemory: (path: String) -> Unit,
    onDeleteMemory: (MemoryFile) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var pendingDeleteMemory by remember { mutableStateOf<MemoryFile?>(null) }
    val memoryGroups = remember(memories) { memories.groupByDirectory() }

    // 空列表不滚动，占位才能在剩余空间里居中
    if (memoryGroups.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (consolidation != null) {
                MemoryConsolidationSection(
                    status = consolidation,
                    onOrganize = onOrganizeMemory,
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                ExtensionEmptyState(
                    message = stringResource(R.string.assistant_page_memory_empty),
                    description = stringResource(
                        if (consolidation != null) {
                            R.string.assistant_page_memory_empty_hint
                        } else {
                            R.string.assistant_page_memory_empty_disabled_hint
                        }
                    ),
                    buttonText = stringResource(R.string.settings).takeIf { consolidation == null },
                    onAction = onOpenSettings,
                    icon = HugeIcons.Brain02,
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (consolidation != null) {
            MemoryConsolidationSection(
                status = consolidation,
                onOrganize = onOrganizeMemory,
            )
        }

        memoryGroups.fastForEach { (directory, files) ->
            CardGroup(
                title = { Text(memorySectionTitle(directory)) },
            ) {
                files.fastForEach { memory ->
                    item(
                        onClick = { onOpenMemory(memory.path) },
                        trailingContent = {
                            ItemActionMenu(
                                actions = listOf(
                                    ItemAction(
                                        text = stringResource(R.string.delete),
                                        icon = HugeIcons.Delete01,
                                        destructive = true,
                                        onClick = { pendingDeleteMemory = memory },
                                    ),
                                )
                            )
                        },
                        headlineContent = {
                            Text(
                                text = memory.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (memory.description.isNotEmpty()) {
                                    Text(
                                        text = memory.description,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = stringResource(
                                        R.string.assistant_page_memory_updated_at,
                                        relativeTimeOf(memory.updatedAt),
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    RikkaConfirmDialog(
        show = pendingDeleteMemory != null,
        title = stringResource(R.string.confirm_delete),
        confirmText = stringResource(R.string.confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            pendingDeleteMemory?.let(onDeleteMemory)
            pendingDeleteMemory = null
        },
        onDismiss = { pendingDeleteMemory = null },
        text = {
            Text(
                text = pendingDeleteMemory?.path.orEmpty(),
                maxLines = 8,
                overflow = TextOverflow.Ellipsis
            )
        }
    )
}

/** 后台整理的状态和手动入口 */
@Composable
private fun MemoryConsolidationSection(
    status: MemoryConsolidationStatus,
    onOrganize: () -> Unit,
) {
    val lastRun = status.lastRun
    CardGroup {
        item(
            headlineContent = { Text(stringResource(R.string.memory_dream_title)) },
            supportingContent = { Text(memoryConsolidationSummary(status)) },
            trailingContent = {
                if (status.running) {
                    ContainedLoadingIndicator(modifier = Modifier.size(32.dp))
                } else {
                    FilledTonalButton(onClick = onOrganize) {
                        Text(
                            stringResource(
                                if (lastRun?.error != null) {
                                    R.string.assistant_page_memory_dream_retry
                                } else {
                                    R.string.assistant_page_memory_dream_now
                                }
                            )
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun memoryConsolidationSummary(status: MemoryConsolidationStatus): String {
    val lastRun = status.lastRun
    return when {
        status.running -> stringResource(R.string.memory_dreaming)
        lastRun?.error != null -> lastRun.resultText()
        else -> listOfNotNull(
            status.pendingTurns.takeIf { it > 0 }?.let {
                stringResource(R.string.assistant_page_memory_dream_pending, it)
            },
            lastRun?.let { "${relativeTimeOf(it.finishedAt)}: ${it.resultText()} (${durationTextOf(it.duration)})" },
        ).joinToString("\n").ifEmpty { stringResource(R.string.assistant_page_memory_dream_hint) }
    }
}

// 按整秒显示成 "42s"、"1m 5s"
private fun durationTextOf(duration: Duration): String = duration.inWholeSeconds.coerceAtLeast(1).seconds.toString()

// 根目录下是 profile 和 preferences，都是关于用户本人的；记忆格式约定的几个目录有译名，其余的从目录名推
@Composable
private fun memorySectionTitle(directory: String): String = when (directory) {
    "/" -> stringResource(R.string.assistant_page_memory_section_you)
    "/topics" -> stringResource(R.string.assistant_page_memory_section_topics)
    "/areas" -> stringResource(R.string.assistant_page_memory_section_areas)
    "/people" -> stringResource(R.string.assistant_page_memory_section_people)
    else -> memoryTitleOf(directory.removePrefix("/"))
}

// 一周内显示"41 分钟前"这样的相对时间，更早的显示日期
private fun relativeTimeOf(time: Long): String = DateUtils.getRelativeTimeSpanString(
    time,
    System.currentTimeMillis(),
    DateUtils.MINUTE_IN_MILLIS,
    DateUtils.FORMAT_ABBREV_MONTH,
).toString()
