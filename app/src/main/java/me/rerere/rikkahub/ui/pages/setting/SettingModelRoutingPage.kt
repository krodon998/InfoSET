package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.provider.ModelAbility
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
import me.rerere.hugeicons.stroke.DragDropHorizontal
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.rikkahub.data.datastore.effectiveModelPool
import me.rerere.rikkahub.data.datastore.supportsOperation
import me.rerere.rikkahub.data.datastore.withOperationModelPool
import me.rerere.rikkahub.data.datastore.saveTaskOrder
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
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingModelRoutingPage(vm: SettingVM = koinViewModel()) = SettingModelPage(vm, routing = true)

@Composable
internal fun RoutingSettings(settings: Settings, vm: SettingVM, contentPadding: PaddingValues) {
    var editing by remember { mutableStateOf<ModelOperation?>(null) }
    var effort by remember { mutableStateOf<ModelOperation?>(null) }
    val groups = listOf(
        "对话" to listOf(ModelOperation.CHAT, ModelOperation.TOOL_REASONING, ModelOperation.COMPRESSION),
        "后台任务" to listOf(ModelOperation.BACKGROUND, ModelOperation.TITLE, ModelOperation.SUGGESTION,
            ModelOperation.OCR, ModelOperation.TRANSLATION),
        "记忆" to listOf(ModelOperation.MEMORY, ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE,
            ModelOperation.MEMORY_EMBED),
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
                    "记忆" -> colors.secondaryContainer to colors.onSecondaryContainer
                    else -> colors.tertiaryContainer to colors.onTertiaryContainer
                }
                val glyph = when (op) {
                    ModelOperation.CHAT, ModelOperation.SUGGESTION -> HugeIcons.BubbleChat
                    ModelOperation.OCR -> HugeIcons.ScanText
                    ModelOperation.TRANSLATION -> HugeIcons.Translate
                    ModelOperation.MEMORY, ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE,
                    ModelOperation.MEMORY_EMBED -> HugeIcons.Brain02
                    else -> HugeIcons.Zap
                }
                val range = settings.modelRoutingPolicy.effort[op]
                val inherited = when (op) {
                    ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE ->
                        settings.modelRoutingPolicy.effort[ModelOperation.MEMORY]
                    else -> null
                }
                CardGroup {
                    item(
                        onClick = { editing = op },
                        leadingContent = { CardGroupIcon(glyph, containerColor = tint, contentColor = ink) },
                        headlineContent = { Text(op.label()) },
                        supportingContent = {
                            Text((if (pool == null) "继承 · " else "") + name +
                                if (resolved.size > 1) " · 备用 ${resolved.size - 1}" else "",
                                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        },
                        trailingContent = {
                            if (op == ModelOperation.MEMORY_EMBED) Icon(HugeIcons.ArrowRight01, null)
                            else TextButton({ effort = op }) {
                                Text(range?.labelText() ?: inherited?.let { "继承 " + it.labelText() } ?: "思考 · 跟随")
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
                    if (op == ModelOperation.MEMORY && first != null && range == null) item(
                        headlineContent = { Text("默认思考程度") },
                        trailingContent = {
                            ReasoningButton(
                                reasoningLevel = settings.memoryModelReasoningLevel,
                                levels = first.model.supportedReasoningLevels(),
                                onUpdateReasoningLevel = { value -> vm.updateSettings { it.copy(memoryModelReasoningLevel = value) } },
                            )
                        },
                    )
                    if (op == ModelOperation.MEMORY && settings.memoryModelId != null) item(
                        onClick = { vm.updateSettings { it.withoutOperationModelPool(op).copy(memoryModelId = null) } },
                        headlineContent = { Text("清除记忆默认值并跟随快速模型") },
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

    editing?.let { operation ->
        ModelPoolSheet(
            operation = operation,
            settings = settings,
            onDismiss = { editing = null },
            onReset = {
                vm.updateSettings { it.withoutOperationModelPool(operation) }
                editing = null
            },
            onSave = { selected ->
                vm.updateSettings { it.saveTaskOrder(operation, selected) }
                editing = null
            },
        )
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
    val availability = koinInject<ProviderAvailabilityRepository>()
    val explicit = settings.effectiveModelPool(operation)
    val inherited = settings.resolveModelCandidates(operation).map { it.ref }
    val initialOrder = explicit?.let { pool ->
        (pool.priority.filter { it in pool.allowedCandidates } +
            pool.allowedCandidates.filterNot { it in pool.priority }).distinct()
    } ?: inherited
    var selected by remember(operation, settings.modelRoutingPolicy.version) {
        mutableStateOf(initialOrder)
    }
    val options = settings.providers.flatMap { provider ->
        provider.models.filter { it.supportsOperation(operation) }.map { model ->
            Triple(provider, model, ModelCandidateRef(provider.id, model.id))
        }
    }
    val optionByRef = options.associateBy { it.third }
    val selectedListState = rememberLazyListState()
    fun keyOf(ref: ModelCandidateRef) = "selected:${ref.providerId}:${ref.modelId}"
    val reorderableState = rememberReorderableLazyListState(selectedListState) { from, to ->
        val fromRef = selected.firstOrNull { keyOf(it) == from.key }
        val toRef = selected.firstOrNull { keyOf(it) == to.key }
        if (fromRef != null && toRef != null && fromRef != toRef) {
            val next = selected.toMutableList()
            val fromIndex = next.indexOf(fromRef)
            val toIndex = next.indexOf(toRef)
            next.add(toIndex, next.removeAt(fromIndex))
            selected = next
        }
    }

    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                operation.label(),
                modifier = Modifier.padding(horizontal = 24.dp),
                style = MaterialTheme.typography.titleLarge,
            )
            Text(
                "勾选可用模型，按从上到下的顺序调用。长按右侧手柄排序。",
                modifier = Modifier.padding(horizontal = 24.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (selected.isNotEmpty()) {
                Text(
                    "调用顺序",
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                LazyColumn(
                    state = selectedListState,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp).testTag("routing.priority"),
                ) {
                    items(
                        items = selected,
                        key = { keyOf(it) },
                    ) { ref ->
                        val option = optionByRef[ref] ?: return@items
                        val (provider, model, _) = option
                        val runtimeStatus = availability.status(provider)
                        ReorderableItem(
                            state = reorderableState,
                            key = keyOf(ref),
                        ) {
                            ListItem(
                                modifier = Modifier.toggleable(
                                    value = true,
                                    role = Role.Checkbox,
                                    onValueChange = { selected = selected.filterNot { it == ref } },
                                ),
                                headlineContent = {
                                    Text(
                                        "${selected.indexOf(ref) + 1}. " +
                                            model.displayName.ifBlank { model.modelId }
                                    )
                                },
                                supportingContent = {
                                    Text(buildString {
                                        append(provider.name)
                                        if (!runtimeStatus.ready) append(" · ${runtimeStatus.reason}")
                                    })
                                },
                                leadingContent = { Checkbox(checked = true, onCheckedChange = null) },
                                trailingContent = {
                                    Icon(
                                        imageVector = HugeIcons.DragDropHorizontal,
                                        contentDescription = "拖动调整调用顺序",
                                        modifier = Modifier.longPressDraggableHandle(),
                                    )
                                },
                            )
                        }
                    }
                }
            }

            Text(
                "候选模型",
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelLarge,
            )
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().testTag("routing.candidates"),
            ) {
                options.forEach { (provider, model, ref) ->
                    item("candidate:${provider.id}:${model.id}") {
                        val runtimeStatus = availability.status(provider)
                        val checked = ref in selected
                        ListItem(
                            modifier = Modifier.toggleable(
                                value = checked,
                                role = Role.Checkbox,
                                onValueChange = { value ->
                                    selected = when {
                                        value && ref !in selected -> selected + ref
                                        !value && ref in selected -> selected.filterNot { it == ref }
                                        else -> selected
                                    }
                                },
                            ),
                            headlineContent = { Text(model.displayName.ifBlank { model.modelId }) },
                            supportingContent = {
                                Text(buildString {
                                    append(provider.name)
                                    if (checked) {
                                        append(" · 已授权")
                                    } else {
                                        append(" · ctx ")
                                        append(model.contextLength)
                                    }
                                    if (Modality.IMAGE in model.inputModalities) append(" · image")
                                    if (ModelAbility.TOOL in model.abilities) append(" · tool")
                                    if (ModelAbility.REASONING in model.abilities) append(" · reasoning")
                                    if (!runtimeStatus.ready) append(" · ${runtimeStatus.reason}")
                                })
                            },
                            leadingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.CenterHorizontally),
            ) {
                TextButton(onClick = onReset) {
                    Text(stringResource(R.string.setting_model_routing_reset))
                }
                Button(
                    onClick = { onSave(selected) },
                ) {
                    Text(stringResource(R.string.setting_model_routing_save))
                }
            }
        }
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
private fun VaultModelPicker(settings: Settings, vm: SettingVM) {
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
    val toaster = me.rerere.rikkahub.ui.context.LocalToaster.current
    var testFailure by remember(choices, settings.vaultModelPin) { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val compatible = choices.count { it.pin != null }
    fun openProvider(id: String?) {
        expanded = false
        if (id == null) nav.navigate(Screen.SettingProvider)
        else nav.navigate(Screen.SettingProviderDetail(id))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("私库专用模型", style = MaterialTheme.typography.titleMedium)
        Text(
            when {
                selected != null -> selected.label
                settings.vaultModelPin.isNotBlank() -> "原接口已变化或不可用，请重新选择"
                else -> "未选择。私库只使用手选模型，不跟随聊天切换。"
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        Text("测试只发送固定短句。", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextButton({ expanded = true }, enabled = !testing) { Text("选择模型 · $compatible") }
            TextButton(
                enabled = selected != null && !testing,
                onClick = {
                    val choice = selected ?: return@TextButton
                    testFailure = ""
                    testing = true
                    scope.launch {
                        try {
                            choice.generate(providers.vaultDispatch(), "Reply with OK.", "Connection test")
                            toaster.show("${choice.type} · 已收到文本响应", me.rerere.ui.toast.ToastType.Success)
                        } catch (failure: PrivateFailure) {
                            testFailure = "${choice.type} · ${failure.reason}"
                        } finally {
                            testing = false
                        }
                    }
                }
            ) { Text(if (testing) "测试中…" else "测试连接") }
            if (selected != null) TextButton({ openProvider(selected.provider.id.toString()) }, enabled = !testing) {
                Text("供应商设置")
            }
            if (settings.vaultModelPin.isNotBlank()) TextButton({
                vm.updateSettings { it.copy(vaultModelPin = "") }
            }, enabled = !testing) { Text("停用") }
        }
        if (testFailure.isNotEmpty()) Text(testFailure, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error)
        if (expanded) {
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
                        FilterChip(!available, { available = false }, label = { Text("全部 · ${choices.size}") })
                        FilterChip(available, { available = true }, label = { Text("可用 · $compatible") })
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

private fun EffortRange.labelText() =
    if (min == max) "思考 · ${min.caption()}" else "${min.caption()} 至 ${max.caption()}"

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun EffortDialog(op: ModelOperation, saved: EffortRange?, close: () -> Unit, save: (EffortRange?) -> Unit) {
    var low by remember(op) { mutableStateOf(saved?.min ?: ReasoningLevel.OFF) }
    var high by remember(op) { mutableStateOf(saved?.max ?: ReasoningLevel.LOW) }
    var fixed by remember(op) { mutableStateOf(saved != null && saved.min == saved.max) }
    SoftwareAlertDialog(
        onDismissRequest = close,
        title = { Text(op.label() + " · 思考程度") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("自动请求采用上限。服务商没有范围内的档位时请求关闭思考，实际用量由服务商决定。")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp,
                    androidx.compose.ui.Alignment.CenterHorizontally)) {
                    FilterChip(selected = fixed, onClick = { fixed = true }, label = { Text("固定档位") })
                    FilterChip(selected = !fixed, onClick = { fixed = false }, label = { Text("限定范围") })
                }
                for (lower in if (fixed) listOf(false) else listOf(false, true)) {
                    if (!fixed) Text(if (lower) "下限" else "上限", style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 12.dp))
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp,
                            androidx.compose.ui.Alignment.CenterHorizontally),
                    ) {
                        for (level in ReasoningLevel.entries.filterNot { it == ReasoningLevel.AUTO }) {
                            FilterChip(
                                selected = level == (if (lower) low else high),
                                onClick = {
                                    if (lower) { low = level; if (high < low) high = low }
                                    else { high = level; if (low > high) low = high }
                                },
                                label = { Text(level.caption()) },
                            )
                        }
                    }
                }
                TextButton({ save(null) }, modifier = Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally)) {
                    Text("恢复跟随")
                }
            }
        },
        confirmButton = { Button({ save(EffortRange(if (fixed) high else low, high)) }) { Text("保存") } },
        dismissButton = { TextButton(close) { Text("取消") } },
    )
}
