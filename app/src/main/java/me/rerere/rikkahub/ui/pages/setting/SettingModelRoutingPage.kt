package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RangeSlider
import androidx.compose.ui.text.style.TextAlign
import kotlin.math.roundToInt
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.vault.vaultChoices
import me.rerere.rikkahub.data.vault.vaultDispatch
import me.rerere.rikkahub.data.vault.generate
import me.rerere.rikkahub.data.vault.PrivateFailure
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import me.rerere.hugeicons.stroke.FloppyDisk
import me.rerere.hugeicons.stroke.MoreVertical
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.providers.openai.isOfficialOpenAI
import me.rerere.ai.provider.providers.openai.officialTier
import me.rerere.ai.provider.providers.openai.OfficialOpenAITier
import me.rerere.ai.provider.supportedReasoningLevels
import me.rerere.rikkahub.ui.components.ai.ReasoningButton
import me.rerere.ai.provider.Modality
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Brain02
import me.rerere.hugeicons.stroke.BubbleChat
import me.rerere.hugeicons.stroke.ScanText
import me.rerere.hugeicons.stroke.Translate
import me.rerere.hugeicons.stroke.Zap
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Search01
import androidx.compose.material3.IconButton
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.taskModelProfile
import me.rerere.rikkahub.data.vault.supportsOutputBudget
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.rikkahub.data.datastore.effectiveModelPool
import me.rerere.rikkahub.data.datastore.supportsOperation
import me.rerere.rikkahub.data.datastore.withOperationModelPool
import me.rerere.rikkahub.data.datastore.withTaskEffort
import me.rerere.rikkahub.data.datastore.EffortRange
import me.rerere.ai.core.ReasoningLevel
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import me.rerere.rikkahub.data.datastore.withoutOperationModelPool
import me.rerere.rikkahub.data.runtime.ProviderAvailabilityRepository
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import me.rerere.rikkahub.ui.pages.software.visual.SearchTopBar
import androidx.activity.compose.BackHandler
import me.rerere.rikkahub.ui.components.ui.LiftReorderList
import me.rerere.rikkahub.ui.components.ui.liftedCardBorder
import me.rerere.rikkahub.ui.components.ui.previewLiftOrder
import kotlin.uuid.Uuid

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingModelRoutingPage(vm: SettingVM = koinViewModel()) = SettingModelPage(vm, routing = true)

@Composable
internal fun RoutingSettings(
    settings: Settings,
    vm: SettingVM,
    contentPadding: PaddingValues,
    listState: LazyListState,
    edit: (ModelOperation) -> Unit,
) {
    var effort by remember { mutableStateOf<ModelOperation?>(null) }
    val groups = listOf(
        "对话" to listOf(ModelOperation.CHAT, ModelOperation.TOOL_REASONING),
        "后台任务" to listOf(ModelOperation.BACKGROUND, ModelOperation.TITLE, ModelOperation.SUGGESTION,
            ModelOperation.OCR, ModelOperation.TRANSLATION),
    )
    LazyColumn(
        Modifier.fillMaxSize(),
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        for ((title, operations) in groups) {
            item(title) {
                Text(title, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary)
            }
            if (title == "后台任务") item("fast-default") { FastModelDefaults(settings, vm) }
            for (op in operations) item(op.name) {
                val pool = settings.modelRoutingPolicy.pools.firstOrNull { it.operation == op }
                val resolved = settings.resolveModelCandidates(op)
                val priority = settings.effectiveModelPool(op)?.priority.orEmpty()
                val first = priority.firstNotNullOfOrNull { ref -> resolved.find { it.ref == ref } }
                    ?: resolved.firstOrNull()
                val name = first?.model?.let { it.displayName.ifBlank { it.modelId } } ?: "未选择"
                val colors = MaterialTheme.colorScheme
                val (tint, ink) = when (title) {
                    "对话" -> colors.primaryContainer to colors.onPrimaryContainer
                    else -> colors.tertiaryContainer to colors.onTertiaryContainer
                }
                val glyph = when (op) {
                    ModelOperation.CHAT, ModelOperation.SUGGESTION -> HugeIcons.BubbleChat
                    ModelOperation.OCR -> HugeIcons.ScanText
                    ModelOperation.TRANSLATION -> HugeIcons.Translate
                    else -> HugeIcons.Zap
                }
                val range = settings.modelRoutingPolicy.effort[op]
                CardGroup {
                    item(
                        onClick = { edit(op) },
                        leadingContent = { CardGroupIcon(glyph, containerColor = tint, contentColor = ink) },
                        headlineContent = { Text(op.label()) },
                        supportingContent = {
                            Text((if (pool == null) "继承 · " else "") + name +
                                if (resolved.size > 1) " · 备用 ${resolved.size - 1}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 14.sp),
                                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        },
                        trailingContent = {
                            TextButton({ effort = op }) {
                                Text(range?.labelText() ?: "思考 · 跟随",
                                    style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                        },
                    )
                    if (op == ModelOperation.TITLE) switchItem(
                        checked = settings.enableAutoTitle,
                        onCheckedChange = { value -> vm.updateSettings { it.copy(enableAutoTitle = value) } },
                        headlineContent = { Text(stringResource(R.string.setting_model_page_enable_auto_title)) },
                    )
                    if (op == ModelOperation.SUGGESTION) switchItem(
                        checked = settings.enableSuggestion,
                        onCheckedChange = { value -> vm.updateSettings { it.copy(enableSuggestion = value) } },
                        headlineContent = { Text(stringResource(R.string.setting_model_page_enable_suggestion)) },
                    )

                }
            }
        }
        item("vault-model") { VaultModelPicker(settings, vm) }
    }
    effort?.let { op ->
        EffortDialog(op, settings.modelRoutingPolicy.effort[op], { effort = null }) { range ->
            vm.updateSettings { it.withTaskEffort(op, range) }
            effort = null
        }
    }

}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelPoolSheet(
    operation: ModelOperation,
    settings: Settings,
    onDismiss: () -> Unit,
    onReset: () -> Unit,
    onSave: (List<ModelCandidateRef>) -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        ModelSelectionPage(operation, settings, onDismiss, onReset, onSave)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelSelectionPage(
    operation: ModelOperation,
    settings: Settings,
    onDismiss: () -> Unit,
    onReset: () -> Unit,
    onSave: (List<ModelCandidateRef>) -> Unit,
    onAdvanced: (() -> Unit)? = null,
    defaultSelected: Boolean = settings.modelRoutingPolicy.pools.none { it.operation == operation },
) {
    val availability = koinInject<ProviderAvailabilityRepository>()
    val explicit = settings.effectiveModelPool(operation)
    val inherited = settings.resolveModelCandidates(operation).map { it.ref }
    val initialOrder = explicit?.let { pool ->
        (pool.priority.filter { it in pool.allowedCandidates } +
            pool.allowedCandidates.filterNot { it in pool.priority }).distinct()
    } ?: inherited
    val options = remember(settings.providers, operation) {
        settings.providers.flatMap { provider ->
            provider.models.filter { it.supportsOperation(operation) }.map { model ->
                Triple(provider, model, ModelCandidateRef(provider.id, model.id))
            }
        }.distinctBy { it.third }
    }
    val optionByRef = remember(options) { options.associateBy { it.third } }
    val orderSaver = remember {
        listSaver<List<ModelCandidateRef>, String>(
            save = { refs -> refs.map { "${it.providerId}:${it.modelId}" } },
            restore = { keys -> keys.map { ModelCandidateRef(Uuid.parse(it.substringBefore(':')), Uuid.parse(it.substringAfter(':'))) } },
        )
    }
    var selected by rememberSaveable(operation, stateSaver = orderSaver) {
        mutableStateOf(if (defaultSelected) emptyList() else initialOrder.distinct())
    }
    var followsDefault by rememberSaveable(operation) { mutableStateOf(defaultSelected) }
    val selectedSet = remember(selected, followsDefault) { if (followsDefault) emptySet() else selected.toSet() }
    var searching by rememberSaveable(operation) { mutableStateOf(false) }
    var more by remember(operation) { mutableStateOf(false) }
    var query by rememberSaveable(operation) { mutableStateOf("") }
    fun closeSearch() { searching = false; query = "" }
    BackHandler(enabled = searching) { closeSearch() }
    val rows = remember(options, selected, query, followsDefault) {
        val needle = query.trim()
        val ordered = if (followsDefault) emptyList() else selected
        val matches = options.filter { (provider, model, _) ->
            needle.isBlank() || listOf(provider.name, model.modelId, model.displayName).any { it.contains(needle, ignoreCase = true) }
        }.map { it.third }.toSet()
        (ordered.filter { needle.isBlank() || it in matches } + options.map { it.third }.filter { it !in selectedSet && it in matches }).distinct()
    }
    val list = rememberLazyListState()
    fun keyOf(ref: ModelCandidateRef) = "candidate:${ref.providerId}:${ref.modelId}"

    Scaffold(
        modifier = Modifier.fillMaxSize().testTag("routing.picker"),
        topBar = {
            SearchHeader(active = searching, iconFromEnd = if (onAdvanced != null) 120.dp else 76.dp) { open ->
                if (open) SearchTopBar {
                    SearchCapsule(query, { query = it }, "查找模型或供应商", { closeSearch() },
                        field = Modifier.testTag("routing.search.field"),
                        clearLabel = "清除搜索", closeLabel = "收起搜索")
                } else TopAppBar(
                    title = { Text("选择模型", maxLines = 1) },
                    navigationIcon = {
                        SoftwareVisualHost {
                            RoundBack(onDismiss, stringResource(R.string.back))
                        }
                    },
                    actions = {
                        IconButton({ searching = true }) {
                            Icon(HugeIcons.Search01, "查找模型或供应商")
                        }
                        if (onAdvanced != null) Box {
                            IconButton({ more = true }) { Icon(HugeIcons.MoreVertical, "模型池设置") }
                            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                DropdownMenuItem(text = { Text("预算") }, onClick = { more = false; onAdvanced() })
                            }
                        }
                        IconButton({ if (followsDefault) onReset() else onSave(selected) }) {
                            Icon(HugeIcons.FloppyDisk, stringResource(R.string.setting_model_routing_save))
                        }
                    },
                )
            }
        },
    ) { padding ->
        LiftReorderList(
            modifier = Modifier.fillMaxSize().padding(padding).testTag("routing.candidates"),
            list = list,
            rows = rows,
            rowKey = ::keyOf,
            gestureKey = operation,
            canSort = !followsDefault && query.isBlank() && selected.size > 1,
            canLift = { it in selectedSet },
            sameGroup = { _, target -> target in selectedSet },
            inset = 18.dp,
            gap = 8.dp,
            topSpace = 8.dp,
            trailingControl = DpSize(56.dp, 48.dp),
            onDrop = { ref, target ->
                selected = previewLiftOrder(selected, selected.indexOf(ref), selected.indexOfFirst { keyOf(it) == target })
            },
            row = { ref, lifted ->
                val option = optionByRef[ref]
                val checked = ref in selectedSet
                val colors = MaterialTheme.colorScheme
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = if (lifted) colors.surfaceContainerHighest else if (checked) colors.primary.copy(.075f) else colors.surfaceContainerLow,
                    border = if (lifted) liftedCardBorder() else BorderStroke(.8.dp,
                        if (checked) colors.primary.copy(.29f) else colors.outlineVariant.copy(.44f)),
                    shadowElevation = if (lifted) 13.dp else 0.dp,
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .testTag(if (checked) "selected:${ref.providerId}:${ref.modelId}" else keyOf(ref))
                            .toggleable(
                                value = checked, enabled = !lifted, role = Role.Checkbox,
                                onValueChange = { enabled ->
                                    // Pin the viewport even when its first visible model moves to the top group.
                                    list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                                    selected = if (followsDefault) listOf(ref) else if (enabled) selected + ref else selected - ref
                                    followsDefault = false
                                },
                            ).padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CardGroupIcon(HugeIcons.Brain02, containerColor = colors.primary.copy(.09f),
                            contentColor = if (checked) colors.primary else colors.onSurfaceVariant)
                        Column(Modifier.weight(1f)) {
                            val model = option?.second
                            Text(
                                model?.run { displayName.ifBlank { modelId } } ?: "模型已不可用",
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            val provider = option?.first
                            val status = provider?.let { availability.status(it) }
                            Text(
                                buildString {
                                    append(provider?.name ?: ref.modelId.toString())
                                    if (status?.ready == false) append(" · ${status.reason}")
                                    if (model != null) {
                                        if ((model.providerOverwrite ?: provider).isOfficialOpenAI()) {
                                            when (model.officialTier()) {
                                                OfficialOpenAITier.FLEX -> append(" · Flex")
                                                OfficialOpenAITier.STANDARD -> append(" · 标准")
                                                OfficialOpenAITier.AUTO -> append(" · 自动")
                                                null -> Unit
                                            }
                                        }
                                        append(" · ctx ${model.contextLength}")
                                        if (Modality.IMAGE in model.inputModalities) append(" · image")
                                        if (ModelAbility.TOOL in model.abilities) append(" · tool")
                                        if (ModelAbility.REASONING in model.abilities) append(" · reasoning")
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.size(48.dp))
                    }
                }
            },
            header = {
                item("routing.default") {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = if (followsDefault) MaterialTheme.colorScheme.primary.copy(.075f) else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(.56f)),
                    ) {
                        Row(Modifier.fillMaxWidth().testTag("routing.default").toggleable(
                            value = followsDefault, role = Role.Checkbox,
                            onValueChange = { _ -> followsDefault = true; selected = emptyList() }
                        ).padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("默认")
                                Text("随默认模型配置", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Checkbox(checked = followsDefault, onCheckedChange = null, modifier = Modifier.size(48.dp))
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun ModelOperation.label(): String = when (this) {
    ModelOperation.CHAT -> "叙说"
    ModelOperation.TITLE -> "标题"
    ModelOperation.SUGGESTION -> "建议回复"
    ModelOperation.OCR -> "图文识别"
    ModelOperation.MEMORY -> "记忆 · 默认候选池"
    ModelOperation.MEMORY_EXTRACT -> "原文提取与打标"
    ModelOperation.MEMORY_ORGANIZE -> "原子整理与成段"
    ModelOperation.MEMORY_EMBED -> "向量召回"
    ModelOperation.TOOL_REASONING -> "工具推理"
    ModelOperation.BACKGROUND -> "后台活动"
    ModelOperation.TRANSLATION -> "翻译"
    ModelOperation.COMPRESSION -> "上下文压缩"
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun VaultModelPicker(settings: Settings, vm: SettingVM, owner: Uuid = settings.assistantId) {
    val nav = LocalNavController.current
    val scope = rememberCoroutineScope()
    val providers = koinInject<me.rerere.ai.provider.ProviderManager>()
    val availability = koinInject<ProviderAvailabilityRepository>()
    val accounts = koinInject<me.rerere.rikkahub.data.ai.account.ProviderAccountManager>()
    val login by accounts.loginStatus.collectAsStateWithLifecycle()
    val choices = remember(settings.providers, login) {
        settings.vaultChoices { availability.status(it).ready }
    }
    val selected = choices.singleOrNull { it.pin == settings.vaultModelPin }
    var expanded by remember { mutableStateOf(false) }
    var effortOpen by remember { mutableStateOf(false) }
    var budgetOpen by remember(owner) { mutableStateOf(false) }
    val budget = settings.taskModelProfile(owner, TaskModelKey.PRIVATE_VAULT)
    val toaster = me.rerere.rikkahub.ui.context.LocalToaster.current
    var testFailure by remember(choices, settings.vaultModelPin) { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val compatible = choices.count { it.pin != null }
    fun openProvider(id: String?) {
        expanded = false
        if (id == null) nav.navigate(Screen.SettingProvider)
        else nav.navigate(Screen.SettingProviderDetail(id))
    }
    CardGroup {
        item(
            onClick = { if (!testing) expanded = true },
            leadingContent = { CardGroupIcon(HugeIcons.Brain02,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer) },
            headlineContent = { Text("私库专用模型") },
            supportingContent = {
                Text(when {
                    selected != null -> selected.model.displayName.ifBlank { selected.model.modelId }
                    settings.vaultModelPin.isNotBlank() -> "原接口不可用，请重新选择"
                    else -> "未选择 · 仅手选模型"
                }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall)
            },
            trailingContent = {
                TextButton(onClick = { effortOpen = true }, enabled = !testing) {
                    Text(settings.vaultModelEffort?.labelText() ?: "思考 · 默认", maxLines = 1,
                        style = MaterialTheme.typography.labelMedium)
                }
            },
        )
    }
    if (effortOpen) EffortDialog(ModelOperation.CHAT, settings.vaultModelEffort,
        { effortOpen = false }, title = "私库专用模型") { range ->
        vm.updateSettings { it.copy(vaultModelEffort = range) }
        effortOpen = false
    }
    if (budgetOpen) TaskProfileBudgetEditor(settings, owner, TaskModelKey.PRIVATE_VAULT,
        update = { edit -> vm.updateSettings(edit) }, close = { budgetOpen = false },
        allowOutputBudget = selected?.supportsOutputBudget() == true)
    if (expanded) {
        val controls: @Composable () -> Unit = {
        selected?.let { Text(it.label, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text("测试只发送固定短句；不可用时停止，不跟随聊天模型。", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextButton(
                enabled = selected != null && !testing,
                onClick = {
                    val choice = selected ?: return@TextButton
                    testFailure = ""
                    testing = true
                    scope.launch {
                        try {
                            choice.generate(providers.vaultDispatch(), "Reply with OK.", "Connection test", settings.vaultModelEffort,
                                budget?.maxOutputTokens, budget?.contextTokens)
                            toaster.show("${choice.type} · 已收到文本响应", me.rerere.ui.toast.ToastType.Success)
                        } catch (failure: PrivateFailure) {
                            testFailure = "${choice.type} · ${failure.reason}"
                        } finally {
                            testing = false
                        }
                    }
                }
            ) { Text(if (testing) "测试中…" else "测试连接") }
            if (settings.assistants.any { it.id == owner && !it.isSecretary }) TextButton(
                { budgetOpen = true }, enabled = !testing) { Text("预算") }
            if (selected != null) TextButton({ openProvider(selected.provider.id.toString()) }, enabled = !testing) {
                Text("供应商设置")
            }
            if (settings.vaultModelPin.isNotBlank()) TextButton({
                vm.updateSettings { it.copy(vaultModelPin = "") }
            }, enabled = !testing) { Text("停用") }
        }
        if (testFailure.isNotEmpty()) Text(testFailure, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error)
        }

            var query by remember { mutableStateOf("") }
            var available by remember { mutableStateOf(false) }
            val filtered = remember(choices, available, query) {
                choices.filter { choice ->
                    (!available || choice.pin != null) && listOf(
                        choice.provider.name, choice.model.displayName, choice.model.modelId,
                        choice.type, choice.source, choice.host,
                    ).any { it.contains(query.trim(), ignoreCase = true) }
                }
            }
            val sheet = rememberBottomSheetState(
                initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
            )
            ModalBottomSheet(onDismissRequest = { expanded = false }, sheetState = sheet) {
                Column(Modifier.fillMaxWidth().fillMaxHeight(.87f).padding(horizontal = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("私库专用模型", style = MaterialTheme.typography.titleLarge)
                    controls()
                    Text("所选服务会收到本次私库任务的内容。不可用时停止，不会自动换模型。", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), placeholder = { Text("搜索供应商、模型或域名") },
                        leadingIcon = { Icon(HugeIcons.Search01, null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) IconButton({ query = "" }) {
                                Icon(HugeIcons.Cancel01, "清空搜索")
                            }
                        },
                        shape = MaterialTheme.shapes.extraLarge,
                    )
                    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(
                        12.dp, androidx.compose.ui.Alignment.CenterHorizontally)) {
                        FilterChip(!available, { available = false }, label = { Text("全部") })
                        FilterChip(available, { available = true }, label = { Text("可用") })
                    }
                    if (filtered.isEmpty()) {
                        Text(if (query.isNotBlank()) "没有匹配的模型" else if (available) "暂无可用模型" else "请先配置模型",
                            modifier = Modifier.weight(1f).padding(top = 14.dp), style = MaterialTheme.typography.bodyMedium)
                    } else key(available, query) {
                        LazyColumn(Modifier.weight(1f)) {
                            items(filtered) { choice ->
                                val provider = choice.provider
                                val pin = choice.pin
                                val picked = pin != null && pin == settings.vaultModelPin
                                ListItem(
                                    headlineContent = { Text(choice.model.displayName.ifBlank { choice.model.modelId }) },
                                    supportingContent = {
                                        Text(listOfNotNull(choice.source, choice.type, choice.host.takeIf { it.isNotBlank() },
                                            choice.problem?.let { "不可用 · $it" }).joinToString(" · "))
                                    },
                                    trailingContent = {
                                        if (pin == null) Icon(HugeIcons.ArrowRight01, "前往配置")
                                        else RadioButton(selected = picked, onClick = null)
                                    },
                                    modifier = Modifier.clickable {
                                        if (pin == null) openProvider(provider.id.toString())
                                        else {
                                            vm.updateSettings { it.copy(vaultModelPin = pin) }
                                            expanded = false
                                        }
                                    },
                                )
                            }
                        }
                    }
                    TextButton({ openProvider(null) }, Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally)) {
                        Text("供应商设置")
                    }
                }
            }
        }
}

private fun ReasoningLevel.caption() = when (this) {
    ReasoningLevel.OFF -> "关闭"
    ReasoningLevel.AUTO -> "自动"
    ReasoningLevel.LOW -> "低"
    ReasoningLevel.MEDIUM -> "中"
    ReasoningLevel.HIGH -> "高"
    ReasoningLevel.XHIGH -> "超高"
    ReasoningLevel.MAX -> "最大"
}

internal fun EffortRange.labelText() =
    if (min == max) "思考 · ${min.caption()}" else "${min.caption()} 至 ${max.caption()}"

private val effortStops = ReasoningLevel.entries.filterNot { it == ReasoningLevel.AUTO }

internal fun effortRangeFromPositions(low: Float, high: Float): EffortRange {
    val a = low.roundToInt().coerceIn(effortStops.indices)
    val b = high.roundToInt().coerceIn(effortStops.indices)
    return EffortRange(effortStops[minOf(a, b)], effortStops[maxOf(a, b)])
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EffortDialog(op: ModelOperation, saved: EffortRange?, close: () -> Unit, title: String? = null, save: (EffortRange?) -> Unit) {
    val initialLow = effortStops.indexOf(saved?.min ?: ReasoningLevel.OFF).coerceAtLeast(0)
    val initialHigh = effortStops.indexOf(saved?.max ?: ReasoningLevel.LOW).coerceAtLeast(initialLow)
    var positions by remember(op, saved) {
        mutableStateOf(initialLow.toFloat()..initialHigh.toFloat())
    }
    val range = effortRangeFromPositions(positions.start, positions.endInclusive)
    SoftwareAlertDialog(
        onDismissRequest = close,
        title = { Text((title ?: op.label()) + " · 思考程度") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("拖动两个圆点：重合为固定档位，分开为限定范围。自动请求采用上限，无适用档位时关闭思考。")
                Text(range.labelText(), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.align(Alignment.CenterHorizontally))
                RangeSlider(
                    value = positions,
                    onValueChange = { positions = it },
                    valueRange = 0f..effortStops.lastIndex.toFloat(),
                    steps = effortStops.size - 2,
                    modifier = Modifier.fillMaxWidth().testTag("model.effort.range"),
                )
                Row(Modifier.fillMaxWidth()) {
                    effortStops.forEach { level ->
                        Text(level.caption(), modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
                TextButton({ save(null) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text("恢复跟随")
                }
            }
        },
        confirmButton = { Button({ save(range) }) { Text("保存") } },
        dismissButton = { TextButton(close) { Text("取消") } },
    )
}
