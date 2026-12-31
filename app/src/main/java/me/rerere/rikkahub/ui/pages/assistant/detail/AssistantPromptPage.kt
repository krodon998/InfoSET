package me.rerere.rikkahub.ui.pages.assistant.detail

import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDown01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Refresh03
import me.rerere.hugeicons.stroke.Tick01
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import me.rerere.rikkahub.data.datastore.assistantTaskOperations
import me.rerere.rikkahub.data.datastore.routingForAssistant
import me.rerere.rikkahub.data.datastore.withAssistantPool
import me.rerere.rikkahub.data.datastore.withAssistantEffort
import me.rerere.rikkahub.ui.pages.setting.ModelSelectionPage
import me.rerere.rikkahub.ui.pages.setting.ContextWorkbenchInfo
import me.rerere.rikkahub.data.datastore.promptView
import me.rerere.rikkahub.ui.pages.setting.EffortDialog
import me.rerere.rikkahub.ui.pages.setting.label
import me.rerere.rikkahub.ui.pages.setting.labelText
import me.rerere.rikkahub.ui.pages.setting.VaultModelPicker
import me.rerere.rikkahub.ui.pages.setting.FastModelDefaults
import me.rerere.rikkahub.ui.pages.setting.SettingVM
import me.rerere.hugeicons.stroke.Zap
import me.rerere.hugeicons.stroke.BubbleChat
import me.rerere.hugeicons.stroke.ScanText
import me.rerere.hugeicons.stroke.Translate
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import me.rerere.rikkahub.ui.pages.software.localPageTravel
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import me.rerere.rikkahub.ui.components.ui.PagerTab
import me.rerere.rikkahub.ui.components.ui.PagerTabs
import me.rerere.rikkahub.ui.components.ui.InkTab
import androidx.compose.foundation.selection.selectableGroup
import me.rerere.hugeicons.stroke.AiBrain01
import me.rerere.hugeicons.stroke.AiEditing
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.key
import kotlinx.coroutines.flow.drop
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastForEachIndexed
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.routingForTaskProfile
import me.rerere.rikkahub.data.datastore.localTaskModelProfile
import me.rerere.rikkahub.data.datastore.withTaskProfilePool
import me.rerere.rikkahub.data.datastore.withTaskProfileEffort
import me.rerere.rikkahub.ui.pages.setting.TaskProfileBudgetEditor
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.ai.provider.ModelType
import me.rerere.rikkahub.ui.components.ai.ModelField
import me.rerere.rikkahub.ui.components.ai.ModelListSheet
import me.rerere.rikkahub.ui.components.ai.ReasoningButton
import me.rerere.rikkahub.ui.components.ai.rememberModelListState
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.data.ai.transformers.DefaultPlaceholderProvider
import me.rerere.rikkahub.data.ai.transformers.TemplateTransformer
import me.rerere.rikkahub.data.ai.transformers.TransformerContext
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.AssistantRegex
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.ui.components.message.ChatMessage
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.Tag
import me.rerere.rikkahub.ui.components.ui.TextArea
import me.rerere.rikkahub.ui.components.ui.cardGroupItemShape
import me.rerere.rikkahub.ui.components.ui.longPressReorder
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.theme.ChatFontProvider
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import me.rerere.rikkahub.utils.UiState
import me.rerere.rikkahub.utils.insertAtCursor
import me.rerere.rikkahub.utils.onError
import me.rerere.rikkahub.utils.onSuccess
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.ui.components.Select
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import sh.calvin.reorderable.ReorderableColumn
import kotlin.uuid.Uuid

private enum class AssistantConfigurationTab(
    override val icon: androidx.compose.ui.graphics.vector.ImageVector,
    private val title: String
) : PagerTab {
    MODEL(HugeIcons.AiBrain01, "模型配置"),
    PROMPT(HugeIcons.AiEditing, "提示词");
    override val label: String
        @Composable get() = title
}

@Composable
fun AssistantPromptPage(id: String) = AgentModelPromptPage(id, compressionOnly = false)

@Composable
fun AssistantCompressionModelPage(id: String) = AgentModelPromptPage(id, compressionOnly = true)

@Composable
private fun AgentModelPromptPage(id: String, compressionOnly: Boolean) {
    val vm: AssistantDetailVM = koinViewModel(
        parameters = {
            parametersOf(id)
        }
    )
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val providers by vm.providers.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pager = rememberPagerState { AssistantConfigurationTab.entries.size }
    val navigator = LocalNavController.current
    val sharedSettings: SettingVM = koinViewModel()
    var poolOperation by rememberSaveable(id) { mutableStateOf<ModelOperation?>(null) }
    var effortOperation by rememberSaveable(id) { mutableStateOf<ModelOperation?>(null) }
    var budgetOperation by rememberSaveable(id) { mutableStateOf<ModelOperation?>(null) }
    var contextInfoVisible by remember(id) { mutableStateOf(false) }
    fun taskKey(operation: ModelOperation) = TaskModelKey.forRequest(operation, secretary = assistant.isSecretary)
    Box(Modifier.fillMaxSize().localPageTravel(poolOperation, if (poolOperation == null) 0 else 1)) {
    if (!settings.init && assistant.id.toString() == id) {
        poolOperation?.let { operation ->
            val key = taskKey(operation)
            BackHandler { poolOperation = null }
            ModelSelectionPage(operation, settings.routingForTaskProfile(assistant.id, operation, key.name, ""),
                defaultSelected = assistant.taskRouting.pools.none { it.operation == operation } &&
                    settings.localTaskModelProfile(assistant.id, key).pool == null,
                onDismiss = { poolOperation = null },
                onReset = { vm.updateSettings { it.withAssistantPool(assistant.id, operation, null)
                    .withTaskProfilePool(assistant.id, key, null) }; poolOperation = null },
                onSave = { refs -> vm.updateSettings { it.withAssistantPool(assistant.id, operation, refs)
                    .withTaskProfilePool(assistant.id, key, refs) }; poolOperation = null },
                onAdvanced = { budgetOperation = operation })
            budgetOperation?.let { budget ->
                TaskProfileBudgetEditor(settings, assistant.id, taskKey(budget),
                    update = { edit -> vm.updateSettings(edit) }, close = { budgetOperation = null },
                    chatAdvanced = if (budget == ModelOperation.CHAT && !assistant.isSecretary) {
                        { poolOperation = null; navigator.navigate(Screen.AssistantRequest(id)) }
                    } else null)
            }
            return@Box
        }
        effortOperation?.let { operation ->
            val key = taskKey(operation)
            val local = settings.localTaskModelProfile(assistant.id, key)
            EffortDialog(operation, local.effort ?: assistant.taskRouting.effort[operation], { effortOperation = null }) { range ->
                vm.updateSettings { it.withAssistantEffort(assistant.id, operation, range)
                    .withTaskProfileEffort(assistant.id, key, range) }
                effortOperation = null
            }
        }
    }

    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = {
                    Text(stringResource(R.string.assistant_page_tab_prompt))
                },
                navigationIcon = {
                    BackButton()
                },
                actions = {
                    if (!compressionOnly && !settings.init && pager.currentPage == AssistantConfigurationTab.PROMPT.ordinal && contextInfoVisible)
                        ContextWorkbenchInfo(true, settings.promptView(assistant.id).contextConfiguration)
                },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        if (settings.init || assistant.id.toString() != id) {
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            if (!compressionOnly && !assistant.isSecretary) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically) {
                    AssistantConfigurationTab.entries.forEachIndexed { index, tab ->
                        InkTab(tab.label, pager, index, Modifier.weight(1f))
                    }
                    TextButton(onClick = { navigator.navigate(Screen.AssistantInjections(assistant.id.toString())) },
                        modifier = Modifier.weight(1f)) {
                        Text("扩展", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    }
                }
            } else PagerTabs(pager, AssistantConfigurationTab.entries,
                contentPadding = PaddingValues(horizontal = 16.dp))
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), beyondViewportPageCount = 1) { page ->
                when (AssistantConfigurationTab.entries[page]) {
                    AssistantConfigurationTab.MODEL -> Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val operations = when {
                            compressionOnly -> listOf(ModelOperation.COMPRESSION)
                            assistant.isSecretary -> listOf(ModelOperation.CHAT)
                            else -> assistantTaskOperations.filterNot { it == ModelOperation.COMPRESSION }
                        }
                        if (!compressionOnly && !assistant.isSecretary) {
                            Text("对话", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                        }
                        operations.forEach { operation ->
                            if (!assistant.isSecretary && !compressionOnly && operation == ModelOperation.BACKGROUND) {
                                Text("后台任务", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                                FastModelDefaults(settings, sharedSettings, assistant.id)
                            }
                            val route = settings.routingForTaskProfile(assistant.id, operation, taskKey(operation).name, "")
                            val models = route.resolveModelCandidates(operation)
                            val priority = route.modelRoutingPolicy.pools.firstOrNull { it.operation == operation }?.priority.orEmpty()
                            val first = priority.firstNotNullOfOrNull { ref -> models.find { candidate -> candidate.ref == ref } }
                                ?: models.firstOrNull()
                            val name = first?.model?.let { it.displayName.ifBlank { it.modelId } } ?: "未选择"
                            val range = route.modelRoutingPolicy.effort[operation]
                            val icon = when (operation) {
                                ModelOperation.CHAT, ModelOperation.SUGGESTION -> HugeIcons.BubbleChat
                                ModelOperation.OCR -> HugeIcons.ScanText
                                ModelOperation.TRANSLATION -> HugeIcons.Translate
                                else -> HugeIcons.Zap
                            }
                            CardGroup {
                                item(
                                    modifier = Modifier.testTag("agent.model." + operation.name),
                                    headlineContent = { Text(if (assistant.isSecretary && operation == ModelOperation.CHAT) "秘书工作模型" else operation.label()) },
                                    leadingContent = { CardGroupIcon(icon) },
                                    onClick = { poolOperation = operation },
                                    supportingContent = {
                                        Text(name + if (models.size > 1) " · 备用 ${models.size - 1}" else "",
                                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                                            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 14.sp))
                                    },
                                    trailingContent = {
                                        TextButton({ effortOperation = operation }) {
                                            Text(range?.labelText() ?: "思考 · 跟随", maxLines = 1,
                                                style = MaterialTheme.typography.labelMedium)
                                        }
                                    },
                                )
                                if (operation == ModelOperation.TITLE) switchItem(
                                    checked = settings.enableAutoTitle,
                                    onCheckedChange = { value -> vm.updateSettings { it.copy(enableAutoTitle = value) } },
                                    headlineContent = { Text(stringResource(R.string.setting_model_page_enable_auto_title)) },
                                )
                                if (operation == ModelOperation.SUGGESTION) switchItem(
                                    checked = settings.enableSuggestion,
                                    onCheckedChange = { value -> vm.updateSettings { it.copy(enableSuggestion = value) } },
                                    headlineContent = { Text(stringResource(R.string.setting_model_page_enable_suggestion)) },
                                )
                            }
                        }
                        if (!compressionOnly && !assistant.isSecretary) VaultModelPicker(settings, sharedSettings, assistant.id)
                    }
                    AssistantConfigurationTab.PROMPT -> key(assistant.id) {
                        if (compressionOnly) {
                            CompressionTaskPromptEditor(assistant, settings, vm)
                        } else AssistantPromptStudio(assistant, settings, vm, active = pager.currentPage == AssistantConfigurationTab.PROMPT.ordinal,
                            onContextVisible = { contextInfoVisible = it }) {
                            AssistantPromptContent(
                            innerPadding = PaddingValues(0.dp),
                            assistant = assistant,
                            settings = settings,
                            providers = providers,
                            onSystemPrompt = { value -> vm.editPromptText(systemPrompt = value) },
                            onSharedState = { value -> vm.editPromptText(sharedState = value) },
                                onUpdate = { vm.update(it) },
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun AssistantPromptContent(
    innerPadding: PaddingValues,
    assistant: Assistant,
    settings: Settings,
    providers: List<me.rerere.ai.provider.ProviderSetting>,
    onSystemPrompt: (String) -> Unit,
    onSharedState: (String) -> Unit,
    onUpdate: (Assistant) -> Unit
) {
    val context = LocalContext.current
    val templateTransformer = koinInject<TemplateTransformer>()
    if (assistant.isSecretary) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val value = rememberTextFieldState(initialText = assistant.systemPrompt)
            LaunchedEffect(assistant.id) {
                snapshotFlow { value.text }.drop(1).collect { onSystemPrompt(it.toString()) }
            }
            Text("工作指令", style = MaterialTheme.typography.titleMedium)
            TextArea(state = value, label = "仅用于秘书实际受委托的工作",
                minLines = 5, maxLines = 12)
        }
        return
    }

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
            formItem {
                val systemPromptValue = rememberTextFieldState(
                    initialText = assistant.systemPrompt,
                )
                LaunchedEffect(Unit) {
                    snapshotFlow { systemPromptValue.text }.drop(1).collect {
                        onSystemPrompt(it.toString())
                    }
                }

                TextArea(
                    state = systemPromptValue,
                    label = stringResource(R.string.assistant_page_system_prompt),
                    minLines = 5,
                    maxLines = 10
                )

                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.assistant_page_available_variables),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DefaultPlaceholderProvider.placeholders.forEach { (k, info) ->
                            Tag(
                                onClick = {
                                    systemPromptValue.insertAtCursor("{{$k}}")
                                }
                            ) {
                                info.displayName()
                                Text(": {{$k}}")
                            }
                        }
                    }
                }
            }
            formItem(
                headlineContent = { Text("Current Shared State") },
                supportingContent = { Text("近期项目、关系状态与未完事项；作为独立动态区块进入上下文。") },
            ) {
                val sharedState = rememberTextFieldState(initialText = assistant.currentSharedState)
                LaunchedEffect(Unit) {
                    snapshotFlow { sharedState.text }.drop(1).collect {
                        onSharedState(it.toString())
                    }
                }
                TextArea(
                    state = sharedState,
                    label = "当前共同状态",
                    minLines = 3,
                    maxLines = 8,
                )
            }
        }

        CardGroup {
            formItem(
                headlineContent = { Text(stringResource(R.string.assistant_page_message_template)) },
                supportingContent = {
                    Text(stringResource(R.string.assistant_page_message_template_desc))
                    Text(buildAnnotatedString {
                        append(stringResource(R.string.assistant_page_template_variables_label))
                        append(" ")
                        append(stringResource(R.string.assistant_page_template_variable_role))
                        append(": ")
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) {
                            append("{{ role }}")
                        }
                        append(", ")
                        append(stringResource(R.string.assistant_page_template_variable_message))
                        append(": ")
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) {
                            append("{{ message }}")
                        }
                        append(", ")
                        append(stringResource(R.string.assistant_page_template_variable_time))
                        append(": ")
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) {
                            append("{{ time }}")
                        }
                        append(", ")
                        append(stringResource(R.string.assistant_page_template_variable_date))
                        append(": ")
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) {
                            append("{{ date }}")
                        }
                    })
                },
                trailingContent = {
                    IconButton(
                        onClick = {
                            onUpdate(assistant.copy(messageTemplate = "{{ message }}"))
                        },
                        enabled = assistant.messageTemplate != "{{ message }}",
                    ) {
                        Icon(
                            imageVector = HugeIcons.Refresh03,
                            contentDescription = null,
                        )
                    }
                },
            ) {
                val missingMessage = "{{ message }}" !in assistant.messageTemplate
                OutlinedTextField(
                    value = assistant.messageTemplate,
                    onValueChange = {
                        onUpdate(
                            assistant.copy(
                                messageTemplate = it
                            )
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 5,
                    maxLines = 15,
                    isError = missingMessage,
                    supportingText = if (missingMessage) {
                        { Text(stringResource(R.string.assistant_page_message_template_missing_message)) }
                    } else null,
                    textStyle = LocalTextStyle.current.copy(
                        fontSize = 12.sp,
                        fontFamily = JetbrainsMono,
                        lineHeight = 16.sp
                    )
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.assistant_page_template_preview),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val rawMessages = listOf(
                        UIMessage.user("你好啊"),
                        UIMessage.assistant("你好，有什么我可以帮你的吗？"),
                    )
                    val preview by produceState<UiState<List<UIMessage>>>(
                        UiState.Success(rawMessages),
                        assistant
                    ) {
                        value = runCatching {
                            UiState.Success(
                                templateTransformer.transform(
                                    ctx = TransformerContext(
                                        context = context,
                                        model = Model(modelId = "gpt-4o", displayName = "GPT-4o"),
                                        assistant = assistant,
                                        settings = settings
                                    ),
                                    messages = rawMessages
                                )
                            )
                        }.getOrElse {
                            UiState.Error(it)
                        }
                    }
                    preview.onError {
                        Text(
                            text = it.message ?: it.javaClass.name,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    preview.onSuccess {
                        ChatFontProvider(displaySetting = settings.displaySetting) {
                            it.fastForEach { message ->
                                ChatMessage(
                                    node = message.toMessageNode(),
                                    onFork = { _ -> },
                                    onRegenerate = {},
                                    onEdit = {},
                                    onShare = {},
                                    onDelete = {},
                                    onReply = { _, _ -> },
                                    onOpenReplyReference = {},
                                    onUpdate = {},
                                    lastMessage = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        SectionHeader(
            title = stringResource(R.string.assistant_page_preset_messages),
            description = stringResource(R.string.assistant_page_preset_messages_desc),
            action = {
                SectionAddButton(
                    onClick = {
                        val lastRole = assistant.presetMessages.lastOrNull()?.role ?: MessageRole.ASSISTANT
                        val nextRole = when (lastRole) {
                            MessageRole.USER -> MessageRole.ASSISTANT
                            MessageRole.ASSISTANT -> MessageRole.USER
                            else -> MessageRole.USER
                        }
                        onUpdate(
                            assistant.copy(
                                presetMessages = assistant.presetMessages + UIMessage(
                                    role = nextRole,
                                    parts = listOf(UIMessagePart.Text(""))
                                )
                            )
                        )
                    }
                )
            },
        )
        CardGroup {
            assistant.presetMessages.fastForEachIndexed { index, presetMessage ->
                formItem {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Select(
                            options = listOf(MessageRole.USER, MessageRole.ASSISTANT),
                            selectedOption = presetMessage.role,
                            onOptionSelected = { role ->
                                onUpdate(
                                    assistant.copy(
                                        presetMessages = assistant.presetMessages.mapIndexed { i, msg ->
                                            if (i == index) {
                                                msg.copy(role = role)
                                            } else {
                                                msg
                                            }
                                        }
                                    )
                                )
                            },
                            modifier = Modifier.width(180.dp)
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = {
                                onUpdate(
                                    assistant.copy(
                                        presetMessages = assistant.presetMessages.filterIndexed { i, _ ->
                                            i != index
                                        }
                                    )
                                )
                            }
                        ) {
                            Icon(HugeIcons.Cancel01, stringResource(R.string.delete))
                        }
                    }
                    OutlinedTextField(
                        value = presetMessage.toText(),
                        onValueChange = { text ->
                            onUpdate(
                                assistant.copy(
                                    presetMessages = assistant.presetMessages.mapIndexed { i, msg ->
                                        if (i == index) {
                                            msg.copy(parts = listOf(UIMessagePart.Text(text)))
                                        } else {
                                            msg
                                        }
                                    }
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 6
                    )
                }
            }
        }

        SectionHeader(
            title = stringResource(R.string.assistant_page_regex_title),
            description = stringResource(R.string.assistant_page_regex_desc),
            action = {
                SectionAddButton(
                    onClick = {
                        onUpdate(
                            assistant.copy(
                                regexes = assistant.regexes + AssistantRegex(
                                    id = Uuid.random()
                                )
                            )
                        )
                    }
                )
            },
        )
        var expandedIds by remember { mutableStateOf(emptySet<Uuid>()) }
        ReorderableColumn(
            list = assistant.regexes,
            onSettle = { fromIndex, toIndex ->
                val regexes = assistant.regexes.toMutableList().apply {
                    add(toIndex, removeAt(fromIndex))
                }
                onUpdate(assistant.copy(regexes = regexes))
            },
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) { index, regex, isDragging ->
            key(regex.id) {
                ReorderableItem(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val expanded = regex.id in expandedIds
                    AssistantRegexCard(
                        regex = regex,
                        onUpdate = onUpdate,
                        assistant = assistant,
                        index = index,
                        shape = cardGroupItemShape(index, assistant.regexes.size),
                        expanded = expanded,
                        onExpandedChange = {
                            expandedIds = if (it) expandedIds + regex.id else expandedIds - regex.id
                        },
                        // 展开后内部是输入框，长按拖拽会与文本选择冲突
                        modifier = longPressReorder(
                            isDragging = isDragging,
                            enabled = !expanded && assistant.regexes.size > 1,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantRegexCard(
    regex: AssistantRegex,
    onUpdate: (Assistant) -> Unit,
    assistant: Assistant,
    index: Int,
    shape: Shape,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showDeleteDialog by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = CustomColors.listItemColors.containerColor,
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(MaterialTheme.shapes.large)
                    .clickable { onExpandedChange(!expanded) }
                    .padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val arrowRotation by animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                )
                Icon(
                    imageVector = HugeIcons.ArrowDown01,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(end = 12.dp)
                        .rotate(arrowRotation)
                )
                Text(
                    text = regex.name.ifBlank { stringResource(R.string.extension_content_unnamed) },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = regex.enabled,
                    onCheckedChange = { enabled ->
                        onUpdate(
                            assistant.copy(
                                regexes = assistant.regexes.mapIndexed { i, reg ->
                                    if (i == index) {
                                        reg.copy(enabled = enabled)
                                    } else {
                                        reg
                                    }
                                }
                            )
                        )
                    },
                    modifier = Modifier.padding(start = 8.dp)
                )
                ItemActionMenu(
                    actions = listOf(
                        ItemAction(
                            text = stringResource(R.string.delete),
                            icon = HugeIcons.Delete01,
                            destructive = true,
                            onClick = { showDeleteDialog = true },
                        ),
                    )
                )
            }

            if (expanded) {
                Column(
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = regex.name,
                        onValueChange = { name ->
                            onUpdate(
                                assistant.copy(
                                    regexes = assistant.regexes.mapIndexed { i, reg ->
                                        if (i == index) {
                                            reg.copy(name = name)
                                        } else {
                                            reg
                                        }
                                    }
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.assistant_page_regex_name)) }
                    )

                    OutlinedTextField(
                        value = regex.findRegex,
                        onValueChange = { findRegex ->
                            onUpdate(
                                assistant.copy(
                                    regexes = assistant.regexes.mapIndexed { i, reg ->
                                        if (i == index) {
                                            reg.copy(findRegex = findRegex.trim())
                                        } else {
                                            reg
                                        }
                                    }
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.assistant_page_regex_find_regex)) },
                        placeholder = { Text("e.g., \\b\\w+@\\w+\\.\\w+\\b") },
                    )

                    OutlinedTextField(
                        value = regex.replaceString,
                        onValueChange = { replaceString ->
                            onUpdate(
                                assistant.copy(
                                    regexes = assistant.regexes.mapIndexed { i, reg ->
                                        if (i == index) {
                                            reg.copy(replaceString = replaceString)
                                        } else {
                                            reg
                                        }
                                    }
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.assistant_page_regex_replace_string)) },
                        placeholder = { Text("e.g., [EMAIL]") }
                    )

                    Text(
                        text = stringResource(R.string.assistant_page_regex_affecting_scopes),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AssistantAffectScope.entries.forEach { scope ->
                            val selected = scope in regex.affectingScope
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val newScopes = if (selected) {
                                        regex.affectingScope - scope
                                    } else {
                                        regex.affectingScope + scope
                                    }
                                    onUpdate(
                                        assistant.copy(
                                            regexes = assistant.regexes.mapIndexed { i, reg ->
                                                if (i == index) {
                                                    reg.copy(affectingScope = newScopes)
                                                } else {
                                                    reg
                                                }
                                            }
                                        )
                                    )
                                },
                                label = {
                                    Text(scope.name.lowercase().replaceFirstChar { it.uppercase() })
                                },
                                leadingIcon = if (selected) {
                                    {
                                        Icon(
                                            imageVector = HugeIcons.Tick01,
                                            contentDescription = null,
                                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                                        )
                                    }
                                } else null,
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.assistant_page_regex_visual_only),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = regex.visualOnly,
                            onCheckedChange = { visualOnly ->
                                onUpdate(
                                    assistant.copy(
                                        regexes = assistant.regexes.mapIndexed { i, reg ->
                                            if (i == index) {
                                                reg.copy(visualOnly = visualOnly)
                                            } else {
                                                reg
                                            }
                                        }
                                    )
                                )
                            }
                        )
                    }
                }
            }
        }
    }

    RikkaConfirmDialog(
        show = showDeleteDialog,
        title = stringResource(R.string.confirm_delete),
        confirmText = stringResource(R.string.delete),
        dismissText = stringResource(R.string.cancel),
        onConfirm = {
            showDeleteDialog = false
            onUpdate(assistant.copy(regexes = assistant.regexes.filter { it.id != regex.id }))
        },
        onDismiss = { showDeleteDialog = false },
    ) {
        Text(stringResource(R.string.common_delete_confirm_message, regex.name))
    }
}

@Composable
private fun AssistantModelControls(
    assistant: Assistant,
    settings: Settings,
    providers: List<me.rerere.ai.provider.ProviderSetting>,
    onUpdate: (Assistant) -> Unit,
) {
    val explicitChatPool = settings.modelRoutingPolicy.pools.firstOrNull {
        it.operation == ModelOperation.CHAT
    }
    val allowedChatRefs = explicitChatPool?.allowedCandidates?.toSet()
    val selectableProviders = if (allowedChatRefs == null) {
        providers
    } else {
        providers.mapNotNull { provider ->
            val models = provider.models.filter { model ->
                allowedChatRefs.any { it.providerId == provider.id && it.modelId == model.id }
            }
            provider.copyProvider(models = models).takeIf { models.isNotEmpty() }
        }
    }
    val modelListState = rememberModelListState(
        modelId = assistant.chatModelId,
        providers = selectableProviders,
        type = ModelType.CHAT,
    )
    ModelListSheet(
        state = modelListState,
        onSelect = { onUpdate(assistant.copy(chatModelId = it.id)) },
    )
    val preferredModelId = assistant.chatModelId ?: settings.chatModelId
    val preferredModel = settings.findModelById(preferredModelId)
    val preferredProvider = providers.firstOrNull { provider ->
        provider.models.any { it.id == preferredModelId }
    }
    val preferredLabel = listOfNotNull(
        preferredModel?.let { model -> model.displayName.ifBlank { model.modelId } },
        preferredProvider?.name?.takeIf(String::isNotBlank),
    ).distinct().joinToString(" · ").ifBlank { stringResource(R.string.model_list_select_model) }
    val resolvedChatPool = settings.resolveModelCandidates(ModelOperation.CHAT)
    val preferredInPool = resolvedChatPool.any { it.model.id == preferredModelId }

    CardGroup {
        formItem(
            headlineContent = { Text(stringResource(R.string.assistant_page_chat_model)) },
            supportingContent = { Text(stringResource(R.string.assistant_page_chat_model_desc)) },
        ) {
            ModelField(
                model = modelListState.currentModel,
                onClick = { modelListState.open() },
                placeholder = stringResource(R.string.assistant_page_chat_model_follow_global),
                onClear = { onUpdate(assistant.copy(chatModelId = null)) },
            )
        }
        item(
            headlineContent = { Text(stringResource(R.string.assistant_page_chat_model_effective)) },
            supportingContent = {
                Text(
                    when {
                        explicitChatPool != null && preferredInPool -> stringResource(
                            R.string.assistant_page_chat_model_pool_preferred,
                            preferredLabel,
                            resolvedChatPool.size,
                        )
                        explicitChatPool != null -> stringResource(
                            R.string.assistant_page_chat_model_pool_controlled,
                            resolvedChatPool.size,
                        )
                        assistant.chatModelId != null -> stringResource(
                            R.string.assistant_page_chat_model_assistant_preferred,
                            preferredLabel,
                        )
                        else -> stringResource(
                            R.string.assistant_page_chat_model_global_preferred,
                            preferredLabel,
                        )
                    }
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.assistant_page_thinking_budget)) },
            trailingContent = {
                ReasoningButton(
                    reasoningLevel = assistant.reasoningLevel,
                    onUpdateReasoningLevel = { level ->
                        onUpdate(assistant.copy(reasoningLevel = level))
                    }
                )
            },
        )
        item(
            headlineContent = { Text(stringResource(R.string.assistant_context_budget)) },
            supportingContent = { Text(stringResource(R.string.assistant_context_budget_auto_desc)) },
            trailingContent = { Text(stringResource(R.string.auto)) },
        )
        item(
            headlineContent = { Text(stringResource(R.string.assistant_max_output_tokens)) },
            supportingContent = { Text(stringResource(R.string.assistant_max_output_tokens_auto_desc)) },
            trailingContent = { Text(stringResource(R.string.auto)) },
        )
    }
}
