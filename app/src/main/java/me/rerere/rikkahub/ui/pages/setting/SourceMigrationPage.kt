package me.rerere.rikkahub.ui.pages.setting

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.db.entity.SourceObjectEntity
import me.rerere.rikkahub.data.db.entity.SourceObjectStates
import me.rerere.rikkahub.data.repository.LifeMigrationTargets
import me.rerere.rikkahub.data.repository.LifeRandomRepository
import me.rerere.rikkahub.data.repository.SourceBinding
import me.rerere.rikkahub.data.repository.SourceMigrationRepository
import me.rerere.rikkahub.data.repository.SourceTreeEntry
import me.rerere.rikkahub.data.repository.isLivingMigrationCandidate
import me.rerere.rikkahub.data.repository.lifeTargetLabel
import me.rerere.rikkahub.data.repository.localSourceBindingId
import me.rerere.rikkahub.data.repository.suggestLifeTarget
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.utils.JsonInstant
import org.koin.androidx.compose.koinViewModel

data class LocalSourcePreview(
    val uri: String,
    val relativePath: String,
    val byteCount: Long? = null,
)

data class SourceMigrationUiState(
    val bindings: List<SourceBinding> = emptyList(),
    val selectedBindingId: String? = null,
    val revision: String? = null,
    val tree: List<SourceTreeEntry> = emptyList(),
    val registry: List<SourceObjectEntity> = emptyList(),
    val localLocator: String? = null,
    val localBindingId: String? = null,
    val localEntries: List<LocalSourcePreview> = emptyList(),
    val targetOverrides: Map<String, String> = emptyMap(),
    val busy: Boolean = false,
    val busyKey: String? = null,
    val message: String? = null,
)

class SourceMigrationVM(
    private val repository: SourceMigrationRepository,
    private val life: LifeRandomRepository,
    private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(SourceMigrationUiState())
    val state: StateFlow<SourceMigrationUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            repository.observeObjects().collect { rows ->
                _state.update { it.copy(registry = rows) }
            }
        }
        viewModelScope.launch {
            runCatching { repository.sourceBindings() }
                .onSuccess { bindings ->
                    _state.update {
                        it.copy(
                            bindings = bindings,
                            selectedBindingId = it.selectedBindingId ?: bindings.firstOrNull()?.id,
                            message = null,
                        )
                    }
                    if (bindings.isNotEmpty()) scan()
                }
                .onFailure { error ->
                    _state.update { it.copy(message = error.message?.takeUnless { reason -> reason == "Failed requirement." || reason.isBlank() }
                        ?: "无法核对来源。请检查所选仓库、分支和绑定目录，再刷新来源。") }
                }
        }
    }

    fun selectBinding(id: String) {
        _state.update {
            it.copy(
                selectedBindingId = id,
                revision = null,
                tree = emptyList(),
                localLocator = null,
                localBindingId = null,
                localEntries = emptyList(),
                targetOverrides = emptyMap(),
                message = null,
            )
        }
        scan()
    }

    fun selectLocalFile(uri: Uri) = runBusy("local-scan") {
        persistReadPermission(uri)
        val preview = withContext(Dispatchers.IO) { inspectLocalFile(context, uri) }
        val locator = uri.toString()
        _state.update {
            it.copy(
                localLocator = locator,
                localBindingId = localSourceBindingId(locator),
                localEntries = listOf(preview),
                message = "已读取本机文件，可预览后迁入",
            )
        }
    }

    fun selectLocalTree(uri: Uri) = runBusy("local-scan") {
        persistReadPermission(uri)
        val entries = withContext(Dispatchers.IO) { scanLocalTree(context, uri) }
        val locator = uri.toString()
        _state.update {
            it.copy(
                localLocator = locator,
                localBindingId = localSourceBindingId(locator),
                localEntries = entries,
                message = "已扫描文件夹 · " + entries.size + " 个文件",
            )
        }
    }

    fun importLocal(entry: LocalSourcePreview) = runBusy("local-import:" + entry.uri) {
        val locator = requireNotNull(_state.value.localLocator)
        val bindingId = requireNotNull(_state.value.localBindingId)
        val bytes = withContext(Dispatchers.IO) {
            val uri = Uri.parse(entry.uri)
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("无法读取选中的文件")
        }
        val routed = life.importLocalAndRoute(
            sourceLocator = locator,
            sourceBindingId = bindingId,
            relativePath = entry.relativePath,
            bytes = bytes,
            manualTarget = _state.value.targetOverrides[entry.relativePath],
        )
        _state.update {
            it.copy(
                message = "已迁入 " + entry.relativePath + " → " +
                    lifeTargetLabel(routed.target) + " · v" + routed.documentVersion,
            )
        }
    }

    fun scan() = runBusy("scan") {
        val binding = requireNotNull(_state.value.selectedBindingId)
        val page = repository.listSourceTree(binding, limit = 300)
        _state.update { it.copy(revision = page.revision, tree = page.entries, message = "来源已刷新") }
    }

    fun reconcile() = runBusy("reconcile") {
        val binding = requireNotNull(_state.value.selectedBindingId)
        val result = repository.reconcileSource(binding, _state.value.revision)
        val living = life.syncLivingSources(binding, result.revision)
        val page = repository.listSourceTree(binding, result.revision, limit = 300)
        _state.update {
            it.copy(
                revision = result.revision,
                tree = page.entries,
                message = "同步完成 · 路由 " + living.routed + "/" + living.scanned +
                    " · 新版 " + result.updates + " · 移动 " + result.moved +
                    " · 冲突 " + result.conflicts +
                    (if (living.failed > 0) " · 失败 " + living.failed else ""),
            )
        }
    }

    fun importEntry(entry: SourceTreeEntry) = runBusy("import:" + entry.path) {
        val binding = requireNotNull(_state.value.selectedBindingId)
        val routed = life.importAndRoute(
            bindingId = binding,
            path = entry.path,
            revisionOrBranch = _state.value.revision,
            expectedBlobSha = entry.blobSha,
            manualTarget = _state.value.targetOverrides[entry.path],
        )
        val page = repository.listSourceTree(binding, _state.value.revision, limit = 300)
        _state.update {
            it.copy(
                tree = page.entries,
                message = "已迁入 → " + lifeTargetLabel(routed.target) + " · v" + routed.documentVersion,
            )
        }
    }

    fun selectTarget(path: String, target: String) {
        require(target in LifeMigrationTargets.selectable)
        _state.update { state ->
            state.copy(targetOverrides = state.targetOverrides + (path to target))
        }
    }

    fun rollbackLatest(objectId: String) = runBusy("rollback:" + objectId) {
        repository.rollbackLatest(objectId)
        _state.update { it.copy(message = "最近一次迁入已回滚") }
    }

    fun resolveConflict(objectId: String, path: String) = runBusy("resolve:" + objectId) {
        val binding = requireNotNull(_state.value.selectedBindingId)
        repository.resolveConflict(binding, objectId, path, _state.value.revision)
        _state.update { it.copy(message = "冲突路径已重新核对") }
    }

    private fun persistReadPermission(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }

    private fun runBusy(key: String, block: suspend () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, busyKey = key, message = null) }
            runCatching { block() }
                .onFailure { error ->
                    _state.update { it.copy(message = error.message?.takeUnless { reason -> reason == "Failed requirement." || reason.isBlank() }
                        ?: "无法核对来源。请检查所选仓库、分支和绑定目录，再刷新来源。") }
                }
            _state.update { it.copy(busy = false, busyKey = null) }
        }
    }
}

@Composable
fun SourceMigrationPage(
    vm: SourceMigrationVM = koinViewModel(),
) {
    val state by vm.state.collectAsState()
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::selectLocalFile)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(vm::selectLocalTree)
    }
    val activeRegistryBinding = state.localBindingId.takeIf { state.localEntries.isNotEmpty() }
        ?: state.selectedBindingId
    val selectedRegistry = remember(state.registry, activeRegistryBinding) {
        state.registry.filter { it.sourceBindingId == activeRegistryBinding }
    }
    val livingEntries = remember(state.tree, state.targetOverrides) {
        state.tree.filter { entry ->
            val target = state.targetOverrides[entry.path] ?: suggestLifeTarget(entry.targetKind, entry.path)
            isLivingMigrationCandidate(target, entry.path)
        }
    }
    val pendingCount = selectedRegistry.count { it.state == SourceObjectStates.REGISTERED } +
        livingEntries.count { it.objectId == null }
    val syncedCount = selectedRegistry.count {
        it.state == SourceObjectStates.IMPORTED || it.state == SourceObjectStates.MOVED
    }
    val changedCount = selectedRegistry.count {
        it.state == SourceObjectStates.UPDATE_AVAILABLE ||
            it.state == SourceObjectStates.MOVED ||
            it.state == SourceObjectStates.SOURCE_UNAVAILABLE
    }
    val conflictCount = selectedRegistry.count { it.state == SourceObjectStates.CONFLICT }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("搬家中心") },
                navigationIcon = { BackButton() },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("intro") {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    tonalElevation = 1.dp,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("先选来源，再核对内容", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "选择已绑定的仓库，点「刷新来源」检查待迁入和冲突项，再点「同步生活内容」。本机文件可在下方选择。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item("summary") {
                Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 1.dp) {
                    Column(
                        Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("搬家进度", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "待迁 $pendingCount · 已同步 $syncedCount",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            "变化 $changedCount · 冲突 $conflictCount",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item("bindings") {
                CardGroup(title = { Text("来源") }) {
                    if (state.bindings.isEmpty()) {
                        item(
                            headlineContent = { Text("还没有可用的 GitHub 来源") },
                            supportingContent = { Text("先在 GitHub 仓库绑定中添加一个可读来源。") },
                        )
                    } else {
                        state.bindings.forEach { source ->
                            item(
                                onClick = { vm.selectBinding(source.id) },
                                headlineContent = { Text(source.label) },
                                supportingContent = {
                                    Text(
                                        listOfNotNull(
                                            source.defaultBranch,
                                            source.pathPrefix?.let { "范围 " + it },
                                        ).joinToString(" · ")
                                    )
                                },
                                trailingContent = {
                                    FilterChip(
                                        selected = source.id == state.selectedBindingId,
                                        onClick = { vm.selectBinding(source.id) },
                                        label = { Text(if (source.id == state.selectedBindingId) "当前" else "选择") },
                                    )
                                },
                            )
                        }
                    }
                }
            }

            item("localPicker") {
                CardGroup(title = { Text("本机来源") }) {
                    item(
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        headlineContent = { Text("选择文件") },
                        supportingContent = { Text("先预览，再按原始字节迁入") },
                    )
                    item(
                        onClick = { folderPicker.launch(null) },
                        headlineContent = { Text("选择文件夹") },
                        supportingContent = { Text("扫描文件树，不写死目录结构") },
                    )
                }
            }

            if (state.selectedBindingId != null && state.localEntries.isEmpty()) {
                item("actions") {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = vm::scan,
                            enabled = !state.busy,
                            modifier = Modifier.weight(1f),
                        ) { Text("刷新来源") }
                        Button(
                            onClick = vm::reconcile,
                            enabled = !state.busy && state.revision != null,
                            modifier = Modifier.weight(1f),
                        ) { Text("同步生活内容") }
                    }
                }
            }

            if (state.localEntries.isNotEmpty()) {
                item("localPreviewTitle") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HorizontalDivider()
                        Text("本机预览", style = MaterialTheme.typography.titleMedium)
                        Text(
                            state.localLocator.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                items(state.localEntries, key = { "local:" + it.uri }) { entry ->
                    val row = selectedRegistry.firstOrNull { it.currentPath == entry.relativePath }
                    val target = state.targetOverrides[entry.relativePath]
                        ?: suggestLifeTarget(row?.targetKind, entry.relativePath)
                    LocalSourceCard(
                        entry = entry,
                        row = row,
                        target = target,
                        busy = state.busyKey == "local-import:" + entry.uri,
                        onTarget = { vm.selectTarget(entry.relativePath, nextLifeTarget(target)) },
                        onImport = { vm.importLocal(entry) },
                    )
                }
            }

            state.message?.let { message ->
                item("message:" + message) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(message, Modifier.fillMaxWidth().padding(12.dp))
                    }
                }
            }

            if (state.busy) {
                item("progress") {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) { CircularProgressIndicator() }
                }
            }

            if (livingEntries.isNotEmpty()) {
                item("livingTitle") {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("准备搬进家的内容", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "点目标标签可以改落点；同步会按稳定身份更新。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(livingEntries, key = { "living:" + it.path }) { entry ->
                    val target = state.targetOverrides[entry.path]
                        ?: suggestLifeTarget(entry.targetKind, entry.path)
                    SourceTreeCard(
                        entry = entry,
                        target = target,
                        advanced = false,
                        busy = state.busyKey == "import:" + entry.path,
                        onTarget = { vm.selectTarget(entry.path, nextLifeTarget(target)) },
                        onImport = { vm.importEntry(entry) },
                    )
                }
            }

            if (selectedRegistry.isNotEmpty() || state.tree.isNotEmpty()) {
                item("advancedToggle") {
                    TextButton(
                        onClick = { showAdvanced = !showAdvanced },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (showAdvanced) "收起高级来源信息" else "高级来源 / hash / revision")
                    }
                }
            }

            if (showAdvanced && selectedRegistry.isNotEmpty()) {
                item("registeredTitle") {
                    Text("已登记对象", style = MaterialTheme.typography.titleMedium)
                }
                items(selectedRegistry, key = { "registry:" + it.objectId }) { row ->
                    SourceRegistryCard(
                        row = row,
                        busy = state.busyKey?.endsWith(row.objectId) == true,
                        onRollback = { vm.rollbackLatest(row.objectId) },
                        onResolve = { path -> vm.resolveConflict(row.objectId, path) },
                    )
                }
            }

            if (showAdvanced && state.tree.isNotEmpty()) {
                item("treeTitle") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        HorizontalDivider()
                        Text("来源树", style = MaterialTheme.typography.titleMedium)
                        state.revision?.let {
                            Text(
                                "固定 revision · " + it.take(12),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                items(state.tree, key = { "tree:" + it.path }) { entry ->
                    val target = state.targetOverrides[entry.path]
                        ?: suggestLifeTarget(entry.targetKind, entry.path)
                    SourceTreeCard(
                        entry = entry,
                        target = target,
                        advanced = true,
                        busy = state.busyKey == "import:" + entry.path,
                        onTarget = { vm.selectTarget(entry.path, nextLifeTarget(target)) },
                        onImport = { vm.importEntry(entry) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalSourceCard(
    entry: LocalSourcePreview,
    row: SourceObjectEntity?,
    target: String,
    busy: Boolean,
    onTarget: () -> Unit,
    onImport: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = 1.dp,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    entry.relativePath,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    sourceStateLabel(row?.state),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                entry.byteCount?.let {
                    Text(
                        formatByteCount(it),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilterChip(
                    selected = target != LifeMigrationTargets.DOCUMENT,
                    onClick = onTarget,
                    label = { Text("→ " + lifeTargetLabel(target)) },
                )
            }
            TextButton(
                onClick = onImport,
                enabled = !busy && row?.state != SourceObjectStates.CONFLICT,
            ) {
                Text(if (row?.state == SourceObjectStates.UPDATE_AVAILABLE) "迁入新版" else "迁入")
            }
        }
    }
}

@Composable
private fun SourceTreeCard(
    entry: SourceTreeEntry,
    target: String,
    advanced: Boolean,
    busy: Boolean,
    onTarget: () -> Unit,
    onImport: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = 1.dp,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (advanced) entry.path else entry.path.substringAfterLast('/'),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FilterChip(
                selected = target != LifeMigrationTargets.DOCUMENT,
                onClick = onTarget,
                label = { Text("→ " + lifeTargetLabel(target)) },
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        sourceStateLabel(entry.state),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (advanced) {
                        Text(
                            entry.blobSha.take(12),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(onClick = onImport, enabled = !busy && entry.state != SourceObjectStates.CONFLICT) {
                    Text(
                        when (entry.state) {
                            SourceObjectStates.IMPORTED -> "校验"
                            SourceObjectStates.UPDATE_AVAILABLE -> "迁入新版"
                            else -> "迁入"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SourceRegistryCard(
    row: SourceObjectEntity,
    busy: Boolean,
    onRollback: () -> Unit,
    onResolve: (String) -> Unit,
) {
    val conflictPaths = remember(row.conflictState) { conflictPaths(row.conflictState) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = 1.dp,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        row.currentPath,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        sourceStateLabel(row.state),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                CardGroupValue("v" + row.documentVersion)
            }
            Text(
                "objectId · " + row.objectId,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                row.targetKind + " · " + row.sourceKind + " · " + row.identityKind.lowercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (row.state == SourceObjectStates.CONFLICT && conflictPaths.isNotEmpty()) {
                Text("选择保留的真实来源：", style = MaterialTheme.typography.labelLarge)
                conflictPaths.forEach { path ->
                    TextButton(
                        onClick = { onResolve(path) },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(path, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (row.documentVersion > 0) {
                TextButton(onClick = onRollback, enabled = !busy) {
                    Text("回滚最近迁入")
                }
            }
        }
    }
}

private fun sourceStateLabel(state: String?): String = when (state) {
    null -> "未迁入"
    SourceObjectStates.REGISTERED -> "未迁入"
    SourceObjectStates.IMPORTED -> "已迁入"
    SourceObjectStates.UPDATE_AVAILABLE -> "有新版"
    SourceObjectStates.MOVED -> "已移动"
    SourceObjectStates.SOURCE_UNAVAILABLE -> "源丢失 · 已迁入快照仍保留"
    SourceObjectStates.CONFLICT -> "冲突"
    else -> state
}

private fun conflictPaths(json: String?): List<String> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        JsonInstant.parseToJsonElement(json).jsonObject["paths"]
            ?.jsonArray
            ?.map { it.jsonPrimitive.content }
            .orEmpty()
    }.getOrDefault(emptyList())
}


private fun inspectLocalFile(context: Context, uri: Uri): LocalSourcePreview {
    val resolver = context.contentResolver
    var name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "document" } ?: "document"
    var size: Long? = null
    resolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
        null,
        null,
        null,
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = cursor.getString(nameIndex)
            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
        }
    }
    return LocalSourcePreview(uri.toString(), name, size)
}

private fun scanLocalTree(context: Context, treeUri: Uri): List<LocalSourcePreview> {
    val resolver = context.contentResolver
    val rootId = DocumentsContract.getTreeDocumentId(treeUri)
    data class Pending(val documentId: String, val relativePath: String)
    val pending = ArrayDeque<Pending>()
    pending.add(Pending(rootId, ""))
    val output = mutableListOf<LocalSourcePreview>()
    val projection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
    )
    while (pending.isNotEmpty()) {
        val current = pending.removeFirst()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, current.documentId)
        resolver.query(children, projection, null, null, null)?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeIndex = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                val id = cursor.getString(idIndex)
                val name = cursor.getString(nameIndex).ifBlank { id.substringAfterLast('/') }
                val mime = cursor.getString(mimeIndex)
                val path = listOf(current.relativePath, name)
                    .filter(String::isNotBlank)
                    .joinToString("/")
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    pending.add(Pending(id, path))
                } else {
                    val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                    val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else null
                    output += LocalSourcePreview(documentUri.toString(), path, size)
                }
            }
        }
    }
    return output.sortedBy { it.relativePath }
}

private fun formatByteCount(bytes: Long): String = when {
    bytes < 1024 -> bytes.toString() + " B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    else -> "%.1f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
}


private fun nextLifeTarget(current: String): String {
    val targets = LifeMigrationTargets.selectable
    val index = targets.indexOf(current)
    return targets[(if (index < 0) 0 else index + 1) % targets.size]
}
