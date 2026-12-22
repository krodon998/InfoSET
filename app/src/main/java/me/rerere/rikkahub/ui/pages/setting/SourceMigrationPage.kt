package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.rikkahub.data.repository.lifeIndex
import me.rerere.rikkahub.data.repository.letterManifest
import me.rerere.rikkahub.data.repository.monthlyUnlock
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.ui.state.ToggleableState
import kotlinx.coroutines.CancellationException
import me.rerere.rikkahub.data.repository.MigrationChoice
import me.rerere.rikkahub.data.repository.MigrationCursor
import me.rerere.rikkahub.data.repository.SelectedMigration
import me.rerere.rikkahub.data.repository.selectPaths
import me.rerere.rikkahub.data.repository.sourceFolder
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
    val folder: String = "",
    val selected: Set<String> = emptySet(),
    val feedback: Map<String, String> = emptyMap(),
    val needsDate: String? = null,
    val draws: Map<String, Boolean> = emptyMap(),
    val operationId: String? = null,
    val completed: Int = 0,
    val total: Int = 0,
    val busy: Boolean = false,
    val busyKey: String? = null,
    val message: String? = null,
)

class SourceMigrationVM internal constructor(
    private val repository: SourceMigrationRepository,
    private val life: LifeRandomRepository,
    private val context: Context,
    db: me.rerere.rikkahub.data.db.AppDatabase,
    settings: me.rerere.rikkahub.data.datastore.SettingsStore,
    history: me.rerere.rikkahub.data.repository.HistoricalImportService,
    reading: me.rerere.rikkahub.data.repository.ReadingRepository,
    scheduler: me.rerere.rikkahub.data.repository.RecoverySchedulerRepository,
) : ViewModel() {
    private val checkpoints = MigrationCheckpoints(context.noBackupFilesDir)
    @Volatile private var pauseRequested = false
    internal val zip = ZipMigration(viewModelScope, context, db, settings, history, reading, scheduler)
    private val _state = MutableStateFlow(SourceMigrationUiState())
    val state: StateFlow<SourceMigrationUiState> = _state.asStateFlow()

    fun consumeNotice(shown: String) {
        _state.update { if (it.message == shown) it.copy(message = null) else it }
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try { reading.recoverSeries() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _state.update { it.copy(message = "书架未能同步，请重新进入书架重试") } }
        }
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
        if (_state.value.busy) return
        _state.update {
            it.copy(
                selectedBindingId = id,
                folder = "", selected = emptySet(), feedback = emptyMap(), operationId = null, completed = 0, total = 0,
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
                localEntries = listOf(preview), targetOverrides = emptyMap(),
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
                localEntries = entries, targetOverrides = emptyMap(),
                message = "已扫描文件夹 · " + entries.size + " 个文件",
            )
        }
    }

    fun importLocal(entry: LocalSourcePreview, chosenDate: Long? = null) = runBusy("local-import:" + entry.uri) {
        val locator = requireNotNull(_state.value.localLocator)
        val bindingId = requireNotNull(_state.value.localBindingId)
        val bytes = withContext(Dispatchers.IO) {
            val uri = Uri.parse(entry.uri)
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("无法读取选中的文件")
        }
        val effectiveDate = letterManifest(entry.relativePath)?.let { sibling ->
            val index = requireNotNull(_state.value.localEntries.singleOrNull { it.relativePath == sibling }) {
                "请连同 manifest.json 一起选择生活信文件夹"
            }
            val data = withContext(Dispatchers.IO) {
                require(index.byteCount == null || index.byteCount <= 262144L)
                checkNotNull(context.contentResolver.openInputStream(Uri.parse(index.uri))).use { stream ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    while (true) {
                        val size = stream.read(buffer)
                        if (size < 0) break
                        require(out.size() + size <= 262144)
                        out.write(buffer, 0, size)
                    }
                    out.toByteArray()
                }
            }
            requireNotNull(monthlyUnlock(entry.relativePath, data)) { "请核对本机生活信清单" }
        } ?: chosenDate
        val routed = try {
            life.importLocalAndRoute(
                sourceLocator = locator,
                sourceBindingId = bindingId,
                relativePath = entry.relativePath,
                bytes = bytes,
                manualTarget = _state.value.targetOverrides[entry.relativePath],
                chosenDate = effectiveDate,
            )
        } catch (_: me.rerere.rikkahub.data.repository.MissingLetterDate) {
            _state.update { it.copy(needsDate = entry.relativePath) }
            return@runBusy
        }
        _state.update {
            it.copy(
                message = "已迁入 " + entry.relativePath + " → " +
                    lifeTargetLabel(routed.target) + " · v" + routed.documentVersion,
            )
        }
    }

    fun scan() = runBusy("scan") { refreshTree() }

    private suspend fun refreshTree() {
        val binding = requireNotNull(_state.value.selectedBindingId)
        val pending = withContext(Dispatchers.IO) { checkpoints.read(binding) }
        val page = repository.browseSources(binding)
        val plan = pending?.first
        val cursor = pending?.second
        val remaining = plan?.items?.drop(cursor?.completed ?: 0)
        _state.update { old ->
            val same = old.revision == page.revision
            old.copy(
                revision = page.revision, tree = page.entries.filterNot { lifeIndex(it.path) }, folder = if (same) old.folder else "",
                selected = remaining?.map { it.path }?.toSet() ?: if (same) old.selected else emptySet(),
                targetOverrides = remaining?.mapNotNull { row -> row.target?.let { row.path to it } }?.toMap()
                    ?: if (same) old.targetOverrides else emptyMap(),
                operationId = plan?.operationId, completed = cursor?.completed ?: 0, total = plan?.items?.size ?: 0,
                feedback = if (same) old.feedback else emptyMap(),
                message = if (plan != null) "有未完成的迁入，可继续或取消剩余项" else "已载入 ${page.entries.size} 个文件",
            )
        }
    }

    fun reconcile() = runBusy("reconcile") {
        val state = _state.value
        check(state.operationId == null)
        val result = repository.reconcileSource(requireNotNull(state.selectedBindingId), state.revision)
        refreshTree()
        _state.update { it.copy(message = "核对完成 · 新版 ${result.updates} · 移动 ${result.moved} · 冲突 ${result.conflicts}") }
    }

    fun enter(folder: String) = _state.update { it.copy(folder = folder) }

    fun toggle(paths: List<String>) {
        _state.update { if (it.busy || it.operationId != null) it else it.copy(selected = selectPaths(it.selected, paths)) }
    }

    fun pause() {
        pauseRequested = true
        _state.update { it.copy(message = "当前文件完成后暂停") }
    }

    fun cancelRemaining() = runBusy("cancel") {
        val binding = requireNotNull(_state.value.selectedBindingId)
        withContext(Dispatchers.IO) { checkpoints.finish(binding) }
        _state.update { it.copy(selected = emptySet(), operationId = null, completed = 0, total = 0,
            message = "已取消剩余项，已迁入的文件保留") }
    }

    fun importSelected() = migrate(null)
    fun importEntry(entry: SourceTreeEntry) = migrate(entry.path)

    fun chooseDate(path: String, date: Long) {
        if (_state.value.needsDate != path) return
        dismissDate()
        val local = _state.value.localEntries
        if (local.isEmpty()) migrate(null, path to date)
        else local.singleOrNull { it.relativePath == path }?.let { importLocal(it, date) }
    }

    fun dismissDate() { _state.update { it.copy(needsDate = null) } }

    fun refreshPools() = runBusy("pools") {
        val pools = life.drawStates()
        _state.update { it.copy(draws = pools) }
    }

    fun togglePool(id: String, enable: Boolean) = runBusy("pool") {
        life.setDrawEnabled(id, enable)
        val pools = life.drawStates()
        _state.update { it.copy(draws = pools) }
    }

    private fun migrate(only: String?, choice: Pair<String, Long>? = null) = runBusy("batch") {
        pauseRequested = false
        val state = _state.value
        val binding = repository.sourceBindings().single { it.id == state.selectedBindingId }
        check(state.bindings.single { it.id == binding.id } == binding) { "来源范围已变化，请重新打开搬家中心" }
        val saved = withContext(Dispatchers.IO) { checkpoints.read(binding.id) }
        val plan = saved?.first ?: run {
            val paths = only?.let { setOf(it) } ?: state.selected
            val rows = state.tree.filter { it.path in paths }
            check(rows.size == paths.size && rows.none { it.state == SourceObjectStates.CONFLICT })
            SelectedMigration(java.util.UUID.randomUUID().toString(), binding.id, binding.label, binding.pathPrefix,
                requireNotNull(state.revision), rows.map { MigrationChoice(it.path, it.blobSha, state.targetOverrides[it.path]) })
        }
        if (saved != null) {
            check(state.operationId == plan.operationId && only == null)
            plan.validate(binding, repository.browseSources(binding.id).entries)
        } else withContext(Dispatchers.IO) { checkpoints.start(plan) }
        var cursor = saved?.second ?: MigrationCursor(plan.operationId)
        _state.update { it.copy(operationId = plan.operationId, total = plan.items.size, completed = cursor.completed) }
        for (index in cursor.completed until plan.items.size) {
            if (pauseRequested) {
                _state.update { it.copy(message = "已暂停 · 可从下一个文件继续") }
                return@runBusy
            }
            val item = plan.items[index]
            val path = item.path
            _state.update { it.copy(message = "迁入 ${index + 1}/${plan.items.size} · ${path.substringAfterLast('/')}",
                feedback = it.feedback + (path to "迁入中…")) }
            try {
                val result = life.importAndRoute(binding.id, path, plan.revision, item.blob, item.target, choice?.takeIf { it.first == path }?.second)
                check(repository.verifyStoredSnapshot(result.objectId, result.documentVersion)) { "原文读回失败" }
                val classified = result.target != LifeMigrationTargets.DOCUMENT
                cursor = cursor.advance(plan, index)
                withContext(Dispatchers.IO) { checkpoints.advance(plan, cursor) }
                _state.update { it.copy(completed = cursor.completed, selected = it.selected - path,
                    feedback = it.feedback + (path to if (classified) "已核验 · ${lifeTargetLabel(result.target)} · v${result.documentVersion}" else "未完成 · 请在失败页改分类")) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val needsDate = e is me.rerere.rikkahub.data.repository.MissingLetterDate
                val reason = when {
                    needsDate -> "请选择开启日期"
                    e.message?.startsWith("一年延时盒") == true -> e.message.orEmpty() + " · 请核对年份、月日目录和原信，保留封印"
                    e.message?.startsWith("信件只能") == true -> "延时信只能迁入信箱，原定日期前保持封存"
                    e.message?.startsWith("作品只能") == true -> "作品只能迁入书架"
                    e.message?.contains("开启时间") == true -> "请核对信件开启时间"
                    else -> "请核对来源权限和落点"
                }
                _state.update { it.copy(needsDate = path.takeIf { needsDate },
                    feedback = it.feedback + (path to "未完成 · $reason")) }
                throw IllegalStateException("已暂停 · ${path.substringAfterLast('/')} · $reason。可继续或取消剩余项。", e)
            }
        }
        withContext(Dispatchers.IO) { checkpoints.finish(binding.id) }
        _state.update { it.copy(operationId = null, message = "已处理 ${plan.items.size} 项 · 未分类项请到失败页处理") }
    }

    fun selectTarget(path: String, target: String) {
        if (_state.value.busy || _state.value.operationId != null) return
        require(target in LifeMigrationTargets.selectable)
        _state.update { state ->
            state.copy(targetOverrides = state.targetOverrides + (path to target))
        }
    }

    fun assign(row: SourceObjectEntity, target: String) = runBusy("route") {
        life.assignSnapshot(row.objectId, target)
        val current = life.drawStates()
        _state.update { it.copy(message = "已迁入" + lifeTargetLabel(target), draws = current,
            feedback = it.feedback - row.currentPath) }
    }

    fun delete(row: SourceObjectEntity) = runBusy("delete") {
        life.deleteSnapshot(row.objectId)
        _state.update { s -> s.copy(message = if (row.targetKind == "reading") "已同步移到书架「已移除」" else "已删除本机迁入项", feedback = s.feedback - row.currentPath,
            tree = s.tree.map { if (it.objectId == row.objectId) it.copy(objectId = null, state = null, targetKind = null) else it }) }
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
                    if (error is CancellationException) throw error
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
    val toaster = me.rerere.rikkahub.ui.context.LocalToaster.current
    // Keep the progress bar and individual retry records. Deliver the result
    // once across all tabs, without a toast for every file in a batch.
    val notice = state.message?.takeIf { !state.busy || it == "当前文件完成后暂停" }
    androidx.compose.runtime.LaunchedEffect(notice) {
        if (!notice.isNullOrBlank()) {
            toaster.show(notice)
            vm.consumeNotice(notice)
        }
    }
    var privateMove by remember { mutableStateOf(false) }
    if (privateMove) me.rerere.rikkahub.data.vault.VaultMovePanel { privateMove = false }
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
    val browsing = state.localEntries.isEmpty()
    val canEdit = !state.busy && state.operationId == null
    val tree = remember(state.tree, selectedRegistry, browsing) {
        val registered = selectedRegistry.associateBy { it.currentPath }
        if (!browsing) emptyList() else state.tree.map { entry ->
            val row = registered[entry.path]
            if (row == null || entry.state == SourceObjectStates.CONFLICT) entry
            else entry.copy(objectId = row.objectId, targetKind = row.targetKind,
                state = if (row.documentVersion > 0 && row.blobSha != entry.blobSha)
                    SourceObjectStates.UPDATE_AVAILABLE else row.state)
        }
    }
    val directory = remember(tree, state.folder) { sourceFolder(tree, state.folder) }
    val pendingCount = if (browsing) tree.count { it.objectId == null || it.state == SourceObjectStates.REGISTERED }
        else state.localEntries.count { entry -> !lifeIndex(entry.relativePath) && selectedRegistry.none { it.currentPath == entry.relativePath && it.documentVersion > 0 } }
    val importedRows = selectedRegistry.filter {
        it.documentVersion > 0 && it.state != SourceObjectStates.CONFLICT &&
            it.targetKind != "removed_reading" && !lifeIndex(it.currentPath)
    }
    val (failedRows, syncedRows) = importedRows.partition {
        it.targetKind !in LifeMigrationTargets.selectable || it.targetKind == LifeMigrationTargets.DOCUMENT || it.targetRef.isNullOrBlank()
    }
    val stopped = state.feedback.filter { (path, value) ->
        value.startsWith("未完成") && failedRows.none { it.currentPath == path }
    }
    val failureCount = failedRows.size + stopped.size
    val syncedCount = syncedRows.size
    val changedCount = selectedRegistry.count {
        it.state == SourceObjectStates.UPDATE_AVAILABLE ||
            it.state == SourceObjectStates.MOVED ||
            it.state == SourceObjectStates.SOURCE_UNAVAILABLE
    }
    val conflictCount = selectedRegistry.count { it.state == SourceObjectStates.CONFLICT }
    val host = androidx.compose.ui.platform.LocalContext.current
    state.needsDate?.let { path ->
        androidx.compose.runtime.DisposableEffect(path) {
            val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
            val picker = android.app.DatePickerDialog(host, { _, y, m, d ->
                vm.chooseDate(path, java.time.LocalDate.of(y, m + 1, d)
                    .atStartOfDay(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli())
            }, today.year, today.monthValue - 1, today.dayOfMonth)
            picker.setTitle("选择开启日 · 上海零点 · " + path.substringAfterLast('/'))
            picker.setOnCancelListener { vm.dismissDate() }
            picker.show()
            onDispose { picker.dismiss() }
        }
    }
    var synced by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    if (synced || failed) {
        val rows = if (failed) failedRows else syncedRows
        var deleting by remember { mutableStateOf<SourceObjectEntity?>(null) }
        var changing by remember { mutableStateOf<String?>(null) }
        val close = { synced = false; failed = false }
        androidx.activity.compose.BackHandler { close() }
        Scaffold(topBar = {
            Column {
            TopAppBar(title = { Text(if (failed) "迁入失败 · $failureCount" else "已同步 · $syncedCount") },
                navigationIcon = { androidx.compose.material3.IconButton(onClick = close) {
                    androidx.compose.material3.Icon(HugeIcons.ArrowLeft01, "返回搬家中心")
                } })
            }
        }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (rows.isEmpty() && (!failed || stopped.isEmpty())) item { Text(if (failed) "暂无失败项" else "暂无已同步项目") }
                if (failed) items(stopped.keys.toList()) { path ->
                    Column {
                        Text(path, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(stopped.getValue(path), color = MaterialTheme.colorScheme.error)
                        TextButton(enabled = !state.busy, onClick = {
                            if (state.operationId != null) vm.importSelected()
                            else tree.find { it.path == path }?.let(vm::importEntry)
                        }) { Text("重试") }
                    }
                }
                items(rows, key = { it.objectId }) { row ->
                    androidx.compose.material3.Surface(shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(row.currentPath.substringAfterLast('/'), style = MaterialTheme.typography.titleMedium)
                            Text(row.currentPath.substringBeforeLast('/', "根目录"), maxLines = 2,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (failed) "未分类" else lifeTargetLabel(row.targetKind),
                                    Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                                if (failed) Box {
                                    TextButton(enabled = canEdit, onClick = { changing = row.objectId }) { Text("改分类") }
                                    DropdownMenu(expanded = changing == row.objectId, onDismissRequest = { changing = null }) {
                                        LifeMigrationTargets.selectable.filterNot { it == LifeMigrationTargets.DOCUMENT }.forEach { target ->
                                            DropdownMenuItem(text = { Text(lifeTargetLabel(target)) }, enabled = canEdit,
                                                onClick = { changing = null; vm.assign(row, target) })
                                        }
                                    }
                                }
                                state.draws[row.objectId]?.let { enabled ->
                                    TextButton(enabled = canEdit, onClick = { vm.togglePool(row.objectId, !enabled) }) {
                                        Text(if (enabled) "暂停抽取" else "恢复抽取")
                                    }
                                }
                                TextButton(enabled = canEdit, onClick = { deleting = row }) {
                                    Text("删除", color = MaterialTheme.colorScheme.error)
                                }
                            }

                        }
                    }
                }
            }
        }
        deleting?.let { row ->
            me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog(onDismissRequest = { deleting = null },
                title = { Text("删除本机迁入项？") },
                text = { Text(row.currentPath.substringAfterLast('/') + " 的本机迁入记录会删除。关联的书或章节移到书架「已移除」，重新迁入可恢复。来源文件保留。") },
                confirmButton = { TextButton(onClick = { vm.delete(row); deleting = null }) { Text("删除") } },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } })
        }
        return
    }
    var zipOpen by rememberSaveable { mutableStateOf(false) }
    if (zipOpen) {
        LifeZipDialog(vm.zip) { zipOpen = false }
        return
    }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = { Text("搬家中心") }, navigationIcon = { BackButton() }, actions = {
                    androidx.compose.material3.TextButton(onClick = { privateMove = true }, enabled = !state.busy) { Text("私密库") }
                    androidx.compose.material3.IconButton(onClick = { zipOpen = true }, enabled = !state.busy) {
                        androidx.compose.material3.Icon(HugeIcons.FileImport,
                            contentDescription = "导入 ZIP")
                    }
                })
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    listOf("待迁" to pendingCount, "已同步" to syncedCount, "失败" to failureCount,
                        "变化" to changedCount, "冲突" to conflictCount).forEachIndexed { index, (title, count) ->
                        val active = index == 1 || index == 2
                        val ink = when {
                            index == 2 && failureCount > 0 -> MaterialTheme.colorScheme.error
                            active -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Column(Modifier.weight(1f).then(if (active) Modifier.clickable(enabled = !state.busy) {
                            if (index == 1) { synced = true; vm.refreshPools() } else failed = true
                        } else Modifier).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(title, color = ink, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            Text(count.toString(), color = ink, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
                if (state.operationId != null && state.total > 0 && browsing) {
                    androidx.compose.material3.LinearProgressIndicator(
                        progress = { state.completed.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
                } else if (state.busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        bottomBar = {
            if (state.selectedBindingId != null && state.localEntries.isEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = .96f)) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (state.operationId != null) {
                            Text("${state.completed} / ${state.total}", style = MaterialTheme.typography.labelLarge)
                            if (state.busy) TextButton(onClick = vm::pause) { Text("暂停") }
                            else {
                                TextButton(onClick = vm::cancelRemaining) { Text("取消剩余") }
                                Button(onClick = vm::importSelected) { Text("继续") }
                            }
                        } else {
                            TextButton(onClick = vm::scan, enabled = canEdit) { Text("刷新") }
                            TextButton(onClick = vm::reconcile, enabled = canEdit && state.revision != null) { Text("核对移动") }
                            Button(onClick = vm::importSelected, enabled = canEdit && state.selected.isNotEmpty()) {
                                Text("迁入所选 · ${state.selected.size}")
                            }
                        }
                    }
                }
            }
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
                        Text(
                            "点文件夹逐层浏览。勾选文件夹会包含子目录中的文件，冲突项除外。只迁入所选文件。",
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
                        onClick = { if (canEdit) filePicker.launch(arrayOf("*/*")) },
                        headlineContent = { Text("选择文件") },
                        supportingContent = { Text("先预览，再按原始字节迁入") },
                    )
                    item(
                        onClick = { if (canEdit) folderPicker.launch(null) },
                        headlineContent = { Text("选择文件夹") },
                        supportingContent = { Text("先扫描，再选择要迁入的文件") },
                    )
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
                items(state.localEntries.filterNot { lifeIndex(it.relativePath) }, key = { "local:" + it.uri }) { entry ->
                    val row = selectedRegistry.firstOrNull { it.currentPath == entry.relativePath }
                    val target = state.targetOverrides[entry.relativePath]
                        ?: suggestLifeTarget(row?.targetKind, entry.relativePath)
                    LocalSourceCard(
                        entry = entry,
                        row = row,
                        target = target,
                        busy = !canEdit,
                        onTarget = { vm.selectTarget(entry.relativePath, it) },
                        onImport = { vm.importLocal(entry) },
                    )
                }
            }

            if (tree.isNotEmpty()) {
                item("directory") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.folder.isNotEmpty()) TextButton(onClick = {
                            vm.enter(state.folder.substringBeforeLast('/', ""))
                        }) { Text("‹ 上一级") }
                        Text(state.folder.ifEmpty { "全部文件" }, Modifier.weight(1f), maxLines = 2,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text("${tree.size} 个文件", style = MaterialTheme.typography.labelMedium)
                    }
                }
                items(directory.folders, key = { "folder:$it" }) { folder ->
                    val contents = directory.descendants.getValue(folder)
                    val choices = remember(contents) { contents.filter { it.state != SourceObjectStates.CONFLICT }.map { it.path } }
                    val count = choices.count { it in state.selected }
                    Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 1.dp) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            TriStateCheckbox(
                                state = when (count) {
                                    0 -> ToggleableState.Off
                                    choices.size -> ToggleableState.On
                                    else -> ToggleableState.Indeterminate
                                },
                                enabled = canEdit && choices.isNotEmpty(), onClick = { vm.toggle(choices) },
                            )
                            Row(Modifier.weight(1f).clickable { vm.enter(folder) }.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(folder.substringAfterLast('/'), Modifier.weight(1f), maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                Text("$count / ${contents.size}  ›", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                items(directory.files, key = { "file:" + it.path }) { entry ->
                    val target = state.targetOverrides[entry.path] ?: suggestLifeTarget(entry.targetKind, entry.path)
                    SourceTreeCard(
                        entry = entry, target = target, advanced = showAdvanced, busy = !canEdit,
                        selected = entry.path in state.selected, feedback = state.feedback[entry.path],
                        onToggle = { vm.toggle(listOf(entry.path)) },
                        onTarget = { vm.selectTarget(entry.path, it) }, onImport = { vm.importEntry(entry) },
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
                        busy = !canEdit,
                        onRollback = { vm.rollbackLatest(row.objectId) },
                        onResolve = { path -> vm.resolveConflict(row.objectId, path) },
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
    onTarget: (String) -> Unit,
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
                MigrationTargetMenu(target, !busy, onTarget)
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
    selected: Boolean,
    feedback: String?,
    onToggle: () -> Unit,
    onTarget: (String) -> Unit,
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(selected, { onToggle() }, enabled = !busy && entry.state != SourceObjectStates.CONFLICT)
                Text(if (advanced) entry.path else entry.path.substringAfterLast('/'),
                    Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                MigrationTargetMenu(target, !busy, onTarget)
            }
            if (feedback != null) Text(feedback, color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelMedium)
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
    val root = runCatching {
        inspectLocalFile(context, DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)).relativePath
    }.getOrNull()
    val prefix = root?.takeIf { it.endsWith("十二封生活信") || it in me.rerere.rikkahub.data.repository.knownVolumes }.orEmpty()
    pending.add(Pending(rootId, prefix))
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


@Composable
private fun MigrationTargetMenu(target: String, enabled: Boolean, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = target != LifeMigrationTargets.DOCUMENT,
            enabled = enabled,
            onClick = { open = true },
            label = { Text(lifeTargetLabel(target) + " ▾") },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            LifeMigrationTargets.selectable.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(lifeTargetLabel(choice) + if (choice == target) "  ✓" else "") },
                    onClick = { open = false; select(choice) },
                )
            }
        }
    }
}
