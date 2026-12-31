package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.FileImport
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.ai.tools.*
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.*

internal class ZipMigration(
    private val scope: CoroutineScope, private val context: Context, private val db: AppDatabase,
    private val settings: SettingsStore, private val history: HistoricalImportService,
    private val reading: ReadingRepository, private val scheduler: RecoverySchedulerRepository,
) {
    private val receipts = context.getSharedPreferences("life-zip-receipts", Context.MODE_PRIVATE)
    private var uri: Uri? = null
    private var fingerprint: String? = null
    var index by mutableStateOf<LifeZipIndex?>(null)
        private set
    var completed by mutableStateOf(emptySet<String>())
        private set
    var selected by mutableStateOf(emptySet<String>())
        private set
    var routes by mutableStateOf(emptyMap<String, String>())
        private set
    var preview by mutableStateOf(emptyMap<String, ZipDestination>())
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    var operations by mutableStateOf(emptyList<String>())
        private set
    var owner by mutableStateOf("")
        private set

    fun consumeNotice(shown: String) {
        if (message == shown) message = ""
    }

    private fun saved(actor: String) = receipts.getString(actor, null)?.split(',').orEmpty()

    private fun runJob(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (issue: LifeZipIssue) {
                message = issue.message.orEmpty()
            } catch (_: java.io.IOException) {
                message = "读取失败，请检查授权、文件完整性与可用空间"
            } catch (_: Exception) {
                message = "未能核验，请检查格式、重复来源或后续使用记录。已有回执可再次核验"
            } finally {
                busy = false
            }
        }
    }

    init {
        runJob {
            val actor = settings.awaitLoaded().getCurrentAssistant()
            owner = actor.name
            operations = saved(actor.id.toString())
        }
    }

    fun open(source: Uri) = runJob {
        // Never leave the last package actionable after a failed replacement.
        uri = null
        index = null
        completed = emptySet()
        select(emptySet(), emptyMap())
        val result = withContext(Dispatchers.IO) {
            readLifeZip(context.cacheDir, checkNotNull(context.contentResolver.openInputStream(source))) { i, _ -> i }
        }
        uri = source
        index = result
        message = if (result.sizes.isEmpty()) "未找到 Markdown、文本或历史 JSON" else ""
    }

    fun select(paths: Set<String>, overrides: Map<String, String> = routes) {
        if (paths.isNotEmpty() && paths.sumOf { index?.sizes?.get(it) ?: 0L } > 16777216L) {
            message = "选中内容超过 16 MiB，请分批迁入"
            return
        }
        if (paths.size > 512) {
            message = "每批最多 512 项，请缩小搜索范围"
            return
        }
        message = ""
        selected = paths
        routes = overrides.filterKeys { it in paths }
        preview = emptyMap()
        fingerprint = null
    }

    fun pick(paths: Collection<String>) {
        val candidates = paths.toSet() - completed - selected
        val picked = index?.pickBatch(selected, candidates) ?: return
        val added = picked.size - selected.size
        if (added > 0) select(picked)
        if (added < candidates.size || added == 0) {
            message = if (candidates.isEmpty()) "本组已选或本次已迁入，可单独勾选复查"
                else "已加 $added 项 · 余 ${candidates.size - added} 项未选，单批 512 项 / 16 MiB，空文件跳过"
        }
    }

    fun scan(commit: Boolean) = runJob {
        val snapshot = checkNotNull(index)
        val source = checkNotNull(uri)
        val actor = settings.awaitLoaded().getCurrentAssistant()
        val id = actor.id.toString()
        val paths = selected
        val overrides = routes
        val expected = fingerprint
        owner = actor.name
        val plan = withContext(Dispatchers.IO) {
            val metadata = paths.mapNotNull(::letterManifest).filter { it in snapshot.sizes }.toSet()
            val all = readLifeZip(context.cacheDir, checkNotNull(context.contentResolver.openInputStream(source)),
                snapshot.revision, paths + metadata) { _, content -> content }
            val data = all.filterKeys { it in paths }
            val dao = db.sourceMigrationDao()
            val previous = dao.allObjects().filter {
                it.documentVersion > 0 && it.sourceRepo == "local/${snapshot.binding}" &&
                    (it.sourceBindingId == snapshot.binding || it.sourceBindingId.startsWith("${snapshot.binding}:copy:"))
            }
            val overlap = ZipOverlap(data)
            for (old in previous) {
                ensureActive()
                val bytes = dao.getVersion(old.objectId, old.documentVersion)?.bytes ?: continue
                if (!overlap.compare(old.currentPath, bytes)) break
            }
            planLifeZip(snapshot, data, actor, overrides, previous, overlap, all.filterKeys { it in metadata })
        }
        val rows = plan.destinations.associateBy { it.path }
        if (commit) {
            if (expected != plan.fingerprint || rows != preview || rows.values.any { it.target == UNCLASSIFIED }) {
                select(paths)
                throw LifeZipIssue("选择、归属或落点有变化，请重新预检")
            }
            val receipt = withContext(Dispatchers.IO) {
                check(settings.awaitLoaded().getCurrentAssistant().id == actor.id)
                val result = applyLifeFiles(id, plan.files, plan.tree, plan.fingerprint, db, reading, history)
                val operation = result.getValue("operationId").jsonPrimitive.content
                receipts.edit().putString(id, (listOf(operation) + saved(id)).distinct().take(32).joinToString(",")).commit()
                result.withSchedule(scheduler)
            }
            operations = saved(id)
            completed = completed + paths
            select(emptySet(), emptyMap())
            message = "已核验 ${paths.size} 个文件 · 新增 ${receipt["inserted"]} 项" +
                if ("schedulePending" in receipt) " · 提醒待恢复" else ""
        } else {
            if (settings.awaitLoaded().getCurrentAssistant().id != actor.id) {
                select(paths)
                throw LifeZipIssue("当前助手已切换，请重新预检归属")
            }
            preview = rows
            fingerprint = plan.fingerprint
            message = if (rows.values.any { it.target == UNCLASSIFIED }) "请更正或取消待确认项，再预检" else "已预检 · 尚未写入"
        }
    }

    fun inspect(operation: String, undo: Boolean) = runJob {
        val id = settings.awaitLoaded().getCurrentAssistant().id.toString()
        check(operation in saved(id))
        val receipt = withContext(Dispatchers.IO) {
            val result = history.verifyLife(id, operation)
            if (undo) {
                history.rollback(id, operation)
                history.verifyLife(id, operation).withSchedule(scheduler)
            } else result
        }
        if (undo) completed = emptySet()
        message = if (receipt["status"]?.jsonPrimitive?.content == "rolled_back") "该批次已撤销"
            else "已核验 ${receipt["files"]} 个文件 · 新增 ${receipt["inserted"]} 项"
    }
}

private fun zipLabel(target: String) = when (target) {
    DELAYED -> "延时盒"
    HISTORY_JSON -> "历史数据"
    UNCLASSIFIED -> "待确认"
    else -> lifeTargetLabel(target)
}

private fun suggestedZipPath(path: String): Boolean {
    val stem = path.substringAfterLast('/').substringBeforeLast('.')
    return !stem.equals("readme", true) && !stem.equals("manifest", true) &&
        ("待迁入生活内容" in path || "延时盒" in path || "月份信" in path ||
            stem == "礼物" || suggestLifeTarget(null, path) != LifeMigrationTargets.DOCUMENT)
}

@Composable
internal fun LifeZipDialog(zip: ZipMigration, close: () -> Unit) {
    val toaster = me.rerere.rikkahub.ui.context.LocalToaster.current
    val notice = zip.message.takeUnless { zip.busy }
    LaunchedEffect(notice) {
        if (!notice.isNullOrBlank()) {
            toaster.show(notice)
            zip.consumeNotice(notice)
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(zip::open)
    }
    var directory by remember(zip.index) { mutableStateOf("") }
    var search by remember(zip.index) { mutableStateOf("") }
    var selectedOnly by remember(zip.index) { mutableStateOf(false) }
    var choose by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<String?>(null) }
    var receipts by remember { mutableStateOf(false) }
    val index = zip.index
    val zipTargets = listOf("") + LifeMigrationTargets.selectable.filter { it != LifeMigrationTargets.DOCUMENT } + DELAYED
    val selected = zip.selected
    val preview = zip.preview
    val ready = preview.isNotEmpty() && preview.values.none { it.target == UNCLASSIFIED }
    val entries = remember(index) { index?.sizes?.keys.orEmpty().filterNot(::lifeIndex).map { SourceTreeEntry(it, "") } }
    val folder = remember(entries, directory) { sourceFolder(entries, directory) }
    val browsing = !selectedOnly && search.isBlank()
    val paths = remember(index, search, selectedOnly, selected, preview, directory) {
        index?.sizes?.keys.orEmpty().filterNot(::lifeIndex).filter {
            (!browsing || directory.isEmpty() || it.startsWith("$directory/")) &&
                it.contains(search.trim(), true) && (!selectedOnly || it in selected)
        }.sortedBy { if (preview[it]?.target == UNCLASSIFIED) 0 else if (preview[it]?.warning != null) 1 else 2 }
    }
    val visible = if (browsing) folder.files.map { it.path } else paths
    val likely = remember(paths, selected, zip.completed) {
        paths.filter { it !in selected && it !in zip.completed && suggestedZipPath(it) }
    }
    androidx.activity.compose.BackHandler { if (!zip.busy) close() }
    Box(Modifier.fillMaxSize()) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("离线迁入", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(enabled = !zip.busy && zip.operations.isNotEmpty(), onClick = { receipts = !receipts }) {
                        Text(if (receipts) "返回" else "回执")
                    }
                    TextButton(enabled = !zip.busy, onClick = close) { Text("关闭") }
                }
                if (!receipts && index != null) {
                    Text("${index.sizes.size} 个候选 · 略过 ${index.skipped} 项 · ${index.revision.take(8)}",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (zip.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (receipts) {
                    LazyColumn(Modifier.weight(1f)) {
                        items(zip.operations, key = { it }) { op ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(op, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                                TextButton(enabled = !zip.busy, onClick = { zip.inspect(op, false) }) { Text("核验") }
                                TextButton(enabled = !zip.busy, onClick = { undo = op }) { Text("撤销") }
                            }
                        }
                    }
                } else {
                    if (index != null) {
                        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("搜索目录或文件名") })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            TextButton(enabled = !zip.busy, onClick = {
                                zip.pick(likely.ifEmpty { paths })
                            }) { Text(if (likely.isNotEmpty()) "智能选取" else "选下一批") }
                            TextButton(enabled = !zip.busy && paths.isNotEmpty(), onClick = {
                                if (paths.any { it in selected }) zip.select(selected - paths.toSet())
                                else zip.pick(paths)
                            }) { Text(if (paths.any { it in selected }) "取消本组" else "选本组") }
                            TextButton(enabled = !zip.busy && paths.any { it in selected }, onClick = {
                                choose = paths.intersect(selected)
                            }) { Text("改分类") }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(selectedOnly, { selectedOnly = it })
                            Text("只看已选 ${selected.size}", Modifier.weight(1f))
                            if (browsing && directory.isNotEmpty()) TextButton(onClick = {
                                directory = directory.substringBeforeLast('/', "")
                            }) { Text("上一级") }
                            TextButton(enabled = !zip.busy && selected.isNotEmpty(), onClick = {
                                zip.select(emptySet())
                                selectedOnly = false
                            }) { Text("清空选择") }
                        }
                    }
                    LazyColumn(Modifier.weight(1f)) {
                        if (index == null) item {
                            Surface(Modifier.fillMaxWidth().padding(top = 28.dp),
                                shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Surface(shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                                        Icon(HugeIcons.FileImport, null, Modifier.padding(16.dp).size(36.dp))
                                    }
                                    Text("从压缩包迁入", style = MaterialTheme.typography.titleLarge)
                                    Text("Markdown  ·  TXT  ·  历史 JSON", style = MaterialTheme.typography.bodyMedium)
                                    Text("选择文件    ›    预检分类    ›    确认迁入", style = MaterialTheme.typography.labelLarge)
                                    Text("ZIP ≤ 128 MiB  ·  每批 ≤ 512 项 / 16 MiB", style = MaterialTheme.typography.bodySmall)
                                    Button(enabled = !zip.busy, onClick = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }) {
                                        Text("选择 ZIP")
                                    }
                                }
                            }
                        }
                        if (browsing && index != null) {
                            item {
                                Text("${directory.ifEmpty { "根目录" }} · ${paths.size} 项 · 本包已处理 ${zip.completed.size}",
                                    style = MaterialTheme.typography.labelMedium)
                            }
                            items(folder.folders, key = { "folder:$it" }) { name ->
                                val group = folder.descendants.getValue(name).map { it.path }
                                val count = group.count { it in selected }
                                Row(Modifier.fillMaxWidth().clickable { directory = name },
                                    verticalAlignment = Alignment.CenterVertically) {
                                    TriStateCheckbox(when (count) {
                                        0 -> ToggleableState.Off
                                        group.size -> ToggleableState.On
                                        else -> ToggleableState.Indeterminate
                                    }, onClick = {
                                        if (count == group.size) zip.select(selected - group.toSet())
                                        else zip.pick(group)
                                    }, enabled = !zip.busy)
                                    Text(name.substringAfterLast('/'), Modifier.weight(1f), maxLines = 2,
                                        overflow = TextOverflow.Ellipsis)
                                    Text("$count / ${group.size}  ›", style = MaterialTheme.typography.labelMedium)
                                }
                                HorizontalDivider()
                            }
                        }
                        items(visible, key = { it }) { path ->
                            val row = preview[path]
                            val checked = path in selected
                            Row(Modifier.fillMaxWidth().clickable(enabled = !zip.busy) {
                                zip.select(if (checked) selected - path else selected + path)
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked, null, Modifier.padding(8.dp))
                                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                    Text(path.substringAfterLast('/'), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(path.substringBeforeLast('/', "根目录"), maxLines = 2,
                                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                    if (path in zip.completed) Text("本次已处理", style = MaterialTheme.typography.labelSmall)
                                    row?.warning?.let { Text(it, color = MaterialTheme.colorScheme.tertiary,
                                        style = MaterialTheme.typography.labelMedium) }
                                    if (!row?.detail.isNullOrBlank()) Text(row?.detail.orEmpty(),
                                        color = if (row?.target == UNCLASSIFIED) MaterialTheme.colorScheme.error
                                            else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                                }
                                if (checked) Box {
                                    var expanded by remember(path) { mutableStateOf(false) }
                                    TextButton(enabled = !zip.busy && !path.endsWith(".json", true),
                                        onClick = { expanded = true }) {
                                        Text((row?.target ?: zip.routes[path])?.let(::zipLabel) ?: "自动 ▾")
                                    }
                                    DropdownMenu(expanded, { expanded = false }) {
                                        for (target in zipTargets) {
                                            DropdownMenuItem(text = {
                                                Text(if (target.isBlank()) "自动识别" else zipLabel(target))
                                            }, onClick = {
                                                expanded = false
                                                zip.select(selected, if (target.isBlank()) zip.routes - path
                                                    else zip.routes + (path to target))
                                            })
                                        }
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                        if (index != null) OutlinedButton(enabled = !zip.busy, onClick = {
                            picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                        }) { Text(if (index == null) "选择 ZIP" else "换包") }
                        if (index != null) Button(enabled = !zip.busy && selected.isNotEmpty(), onClick = {
                            if (ready) confirm = true else {
                                search = ""
                                selectedOnly = true
                                zip.scan(false)
                            }
                        }) { Text(if (ready) "迁入 ${selected.size} 项" else "预检 ${selected.size} 项") }
                    }
                }
            }
        }
    }
    if (choose.isNotEmpty()) {
        val targets = zipTargets
        SoftwareAlertDialog(onDismissRequest = { choose = emptySet() }, title = { Text("更改本组分类") }, text = {
            LazyColumn {
                items(targets) { target ->
                    TextButton(onClick = {
                        val changed = choose.filterNot { it.endsWith(".json", true) }.toSet()
                        zip.select(selected, if (target.isBlank()) zip.routes - changed else zip.routes + changed.associateWith { target })
                        choose = emptySet()
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (target.isBlank()) "自动识别" else zipLabel(target)) }
                }
            }
        }, confirmButton = { TextButton({ choose = emptySet() }) { Text("取消") } })
    }
    if (confirm || undo != null) {
        SoftwareAlertDialog(onDismissRequest = { confirm = false; undo = null },
            title = { Text(if (confirm) "确认迁入 · ${zip.owner}" else "撤销此批次？") },
            text = {
                Text(if (confirm) preview.values.groupingBy { zipLabel(it.target) }.eachCount()
                    .entries.joinToString(" · ") { "${it.key} ${it.value}" } + "\n\n含 ${preview.values.count { it.warning != null }} 项旧来源提示。合并或拆分内容单独保留。将写入全部已选项，包括搜索隐藏的项目。"
                else "仅撤销此回执对应的新增和改动。已被使用的内容会阻止撤销。")
            },
            confirmButton = { TextButton(onClick = {
                if (confirm) {
                    selectedOnly = false
                    zip.scan(true)
                } else undo?.let { zip.inspect(it, true) }
                confirm = false
                undo = null
            }) { Text(if (confirm) "确认写入" else "确认撤销") } },
            dismissButton = { TextButton({ confirm = false; undo = null }) { Text("取消") } })
    }
}
