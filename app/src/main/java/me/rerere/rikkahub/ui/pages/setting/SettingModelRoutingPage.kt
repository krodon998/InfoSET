package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.Modality
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.rikkahub.data.datastore.supportsOperation
import me.rerere.rikkahub.data.datastore.withOperationModelPool
import me.rerere.rikkahub.data.datastore.withoutOperationModelPool
import me.rerere.rikkahub.data.runtime.ProviderAvailabilityRepository
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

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
                vm.updateSettings { it.withOperationModelPool(operation, selected) }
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
    var selected by remember(operation, settings.modelRoutingPolicy.version) {
        mutableStateOf((explicit?.allowedCandidates ?: inherited).toSet())
    }
    val options = settings.providers.flatMap { provider ->
        provider.models.filter { it.supportsOperation(operation) }.map { model ->
            Triple(provider, model, ModelCandidateRef(provider.id, model.id))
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
            LazyColumn(modifier = Modifier.weight(1f, fill = false).fillMaxWidth().testTag("routing.candidates")) {
                options.forEach { (provider, model, ref) ->
                    item("candidate:${provider.id}:${model.id}") {
                        val checked = ref in selected
                        val runtimeStatus = availability.status(provider)
                        ListItem(
                            modifier = Modifier.toggleable(
                                value = checked,
                                enabled = checked || runtimeStatus.ready,
                                role = Role.Checkbox,
                                onValueChange = { value -> selected = if (value) selected + ref else selected - ref },
                            ),
                            headlineContent = { Text(model.displayName.ifBlank { model.modelId }) },
                            supportingContent = {
                                Text(buildString {
                                    append(provider.name)
                                    append(" · ctx ")
                                    append(model.contextLength)
                                    if (Modality.IMAGE in model.inputModalities) append(" · image")
                                    if (ModelAbility.TOOL in model.abilities) append(" · tool")
                                    if (ModelAbility.REASONING in model.abilities) append(" · reasoning")
                                    if (!runtimeStatus.ready) append(" · ${runtimeStatus.reason}")
                                })
                            },
                            leadingContent = {
                                Checkbox(
                                    checked = checked,
                                    // An unavailable candidate cannot be newly authorized here, while
                                    // an already-selected one remains removable from the frozen policy.
                                    enabled = checked || runtimeStatus.ready,
                                    onCheckedChange = null,
                                )
                            },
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
                    onClick = { onSave(selected.toList()) },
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
