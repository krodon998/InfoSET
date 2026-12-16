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
import me.rerere.ai.provider.Modality
import me.rerere.hugeicons.HugeIcons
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
import me.rerere.rikkahub.data.datastore.supportsOperation
import me.rerere.rikkahub.data.datastore.withOperationModelPool
import me.rerere.rikkahub.data.datastore.withOrderedPool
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
fun SettingModelRoutingPage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val navController = LocalNavController.current
    var editing by remember { mutableStateOf<ModelOperation?>(null) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        containerColor = CustomColors.topBarColors.containerColor,
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.setting_model_routing_title)) },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                colors = CustomColors.topBarColors,
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding + PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("vault-model") {
                VaultModelPicker(settings, vm)
            }
            item("default-models") {
                CardGroup {
                    item(
                        onClick = { navController.navigate(Screen.SettingModels) },
                        headlineContent = { Text(stringResource(R.string.setting_page_default_model)) },
                        trailingContent = { Icon(HugeIcons.ArrowRight01, null) },
                    )
                }
            }
            item("policy") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(
                            R.string.setting_model_routing_policy_version,
                            settings.modelRoutingPolicy.version,
                        ),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        stringResource(R.string.setting_model_routing_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ModelOperation.entries.forEach { operation ->
                item("operation:${operation.name}") {
                    val explicit = settings.modelRoutingPolicy.pools.firstOrNull { it.operation == operation }
                    val resolved = settings.resolveModelCandidates(operation)
                    CardGroup {
                        item(
                            onClick = { editing = operation },
                            headlineContent = { Text(operation.label()) },
                            supportingContent = {
                                Text(
                                    if (explicit == null) {
                                        stringResource(R.string.setting_model_routing_inherited)
                                    } else {
                                        stringResource(R.string.setting_model_routing_allowed_count, resolved.size)
                                    }
                                )
                            },
                            trailingContent = { Icon(HugeIcons.ArrowRight01, contentDescription = null) },
                        )
                    }
                }
            }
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
                vm.updateSettings { it.withOrderedPool(operation, selected, selected) }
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
    val explicit = settings.modelRoutingPolicy.pools.firstOrNull { it.operation == operation }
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
                "勾选决定本步骤授权候选；已选模型从上到下就是调用优先级，长按右侧拖动排序。",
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onReset) {
                    Text(stringResource(R.string.setting_model_routing_reset))
                }
                Button(
                    onClick = { onSave(selected) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(R.string.setting_model_routing_save))
                }
            }
        }
    }
}

@Composable
internal fun ModelOperation.label(): String = when (this) {
    ModelOperation.CHAT -> "Chat"
    ModelOperation.TITLE -> "Title"
    ModelOperation.SUGGESTION -> "Suggestion"
    ModelOperation.OCR -> "OCR"
    ModelOperation.MEMORY -> "记忆 · 默认候选池"
    ModelOperation.MEMORY_EXTRACT -> "原文提取与打标"
    ModelOperation.MEMORY_ORGANIZE -> "原子整理与成段"
    ModelOperation.MEMORY_EMBED -> "向量召回"
    ModelOperation.TOOL_REASONING -> "Tool reasoning"
    ModelOperation.BACKGROUND -> "Background"
    ModelOperation.TRANSLATION -> "Translation"
    ModelOperation.COMPRESSION -> "Compression"
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun VaultModelPicker(settings: Settings, vm: SettingVM) {
    val nav = LocalNavController.current
    val scope = rememberCoroutineScope()
    val choices = remember(settings.providers) { settings.vaultChoices() }
    val selected = choices.singleOrNull { it.endpoint?.pin == settings.vaultModelPin }
    var expanded by remember { mutableStateOf(false) }
    var result by remember(choices, settings.vaultModelPin) { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val compatible = choices.count { it.endpoint != null }
    fun openProvider(id: String?) {
        expanded = false
        if (id == null) nav.navigate(Screen.SettingProvider)
        else nav.navigate(Screen.SettingProviderDetail(id))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("私库专用模型", style = MaterialTheme.typography.titleMedium)
        Text(
            when {
                selected != null -> "${selected.provider.name} · ${selected.model.displayName.ifBlank { selected.model.modelId }} · ${selected.endpoint?.api?.label}"
                settings.vaultModelPin.isNotBlank() -> "原接口已变化或不可用，请重新选择"
                else -> "未选择。只向选定的 HTTPS 服务发送本次私密请求，不随聊天模型切换。"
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
                    val endpoint = selected?.endpoint ?: return@TextButton
                    result = ""
                    testing = true
                    scope.launch {
                        try {
                            endpoint.generate("Reply with OK.", "Connection test")
                            result = "${endpoint.api.label} · 已收到文本响应"
                        } catch (failure: PrivateFailure) {
                            result = "${endpoint.api.label} · ${failure.reason}"
                        } finally {
                            testing = false
                        }
                    }
                }
            ) { Text(if (testing) "测试中…" else "测试连接") }
            if (settings.vaultModelPin.isNotBlank()) TextButton({
                vm.updateSettings { it.copy(vaultModelPin = "") }
            }, enabled = !testing) { Text("停用") }
        }
        if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodySmall)
        if (result.isNotEmpty()) TextButton({ openProvider(selected?.provider?.id?.toString()) }) {
            Text("供应商设置")
        }
        if (expanded) {
            var query by remember { mutableStateOf("") }
            var available by remember { mutableStateOf(compatible > 0) }
            val filtered = remember(choices, available, query) {
                choices.filter { choice ->
                    (choice.endpoint != null) == available && listOf(
                        choice.provider.name, choice.model.displayName, choice.model.modelId,
                        choice.endpoint?.api?.label.orEmpty(), choice.endpoint?.url?.host.orEmpty(),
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
                    Text("仅使用带密钥的独立 HTTPS 接口，支持本地兼容服务。", style = MaterialTheme.typography.bodySmall)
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
                        FilterChip(available, { available = true }, label = { Text("可用 · $compatible") })
                        FilterChip(!available, { available = false }, label = { Text("需配置 · ${choices.size - compatible}") })
                    }
                    if (filtered.isEmpty()) {
                        Text(if (query.isNotBlank()) "没有匹配的模型" else if (available) "暂无兼容模型" else "没有待配置的模型",
                            modifier = Modifier.weight(1f).padding(top = 14.dp), style = MaterialTheme.typography.bodyMedium)
                    } else key(available, query) {
                        LazyColumn(Modifier.weight(1f)) {
                            items(filtered) { choice ->
                                val provider = choice.provider
                                val endpoint = choice.endpoint
                                val picked = endpoint != null && endpoint.pin == settings.vaultModelPin
                                ListItem(
                                    headlineContent = { Text(choice.model.displayName.ifBlank { choice.model.modelId }) },
                                    supportingContent = {
                                        Text("${provider.name} · " + (endpoint?.let { "${it.api.label} · ${it.url.host}" }
                                            ?: "${provider::class.simpleName} · ${choice.problem}"))
                                    },
                                    trailingContent = {
                                        if (endpoint == null) Icon(HugeIcons.ArrowRight01, "前往配置")
                                        else RadioButton(selected = picked, onClick = null)
                                    },
                                    modifier = Modifier.clickable {
                                        if (endpoint == null) openProvider(provider.id.toString())
                                        else {
                                            vm.updateSettings { it.copy(vaultModelPin = endpoint.pin) }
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
