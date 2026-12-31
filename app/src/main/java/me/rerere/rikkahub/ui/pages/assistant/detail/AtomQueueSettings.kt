package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Pause
import me.rerere.hugeicons.stroke.Play
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.Cancel01
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import me.rerere.rikkahub.ui.components.ui.SetGlassSwitch
import androidx.compose.animation.core.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import me.rerere.rikkahub.ui.pages.software.localPageTravel
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.ai.tools.*
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.effectiveModelPool
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.datastore.enabledModelCandidates
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.narrationMain
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject
import java.util.UUID
import kotlin.math.roundToInt

/** Selection of a displayed interpretation is the same human-review path as
 * explicitly confirming the edit dialog; no model suggestion becomes automatically verified. */
internal fun confirmedCandidateSelection(original: AtomCandidate, draft: AtomCandidate?): AtomCandidate? {
    val current = draft ?: original
    if (!current.needsInterpretation) return current
    val suggestion = original.suggestedInterpretation?.takeIf { it.isNotBlank() } ?: return null
    val supported = if (original.stamp != null) semanticTextClean(suggestion)
        else supportedInterpretation(suggestion, original.statement, original.context.map { it.quote }, original.speaker ?: "隐")
    return supported?.let {
        if (original.stamp != null) current.withLocalInterpretation(it, "confirmed_user")
        else current.copy(interpretation = it, needsInterpretation = false, semanticAuthority = null, semanticProof = null)
    }
}

internal fun retainedCandidateOriginal(candidate: AtomCandidate) = candidate.copy(interpretation = null,
    needsInterpretation = false, semanticAuthority = null, semanticProof = null)

@Composable
internal fun AtomQueueSettings(
    actor: Assistant,
    section: String,
    navigate: () -> Unit,
    settings: Settings,
    update: (Assistant) -> Unit,
) {
    val extractModels = remember(settings) {
        val op = ModelOperation.MEMORY_EXTRACT
        val order = settings.effectiveModelPool(op)?.priority.orEmpty()
        settings.enabledModelCandidates(op).sortedBy { order.indexOf(it.ref).takeIf { n -> n >= 0 } ?: Int.MAX_VALUE }
    }
    val context = LocalContext.current.applicationContext
    val archive = koinInject<ConversationRepository>()
    val liveSettings = koinInject<me.rerere.rikkahub.data.datastore.SettingsStore>()
    val mainWindow by produceState<kotlin.uuid.Uuid?>(null, actor.id, archive) {
        value = null
        archive.observeBranchMetadata(actor.id).collect { rows ->
            val trusted = context.readStringPreference("infoset.primaryConversationIdV2.${actor.id}")
                ?.let { runCatching { kotlin.uuid.Uuid.parse(it) }.getOrNull() }
            value = narrationMain(actor.id, trusted, rows)
        }
    }
    val service = koinInject<AtomMergeService>()
    val db = koinInject<me.rerere.rikkahub.data.db.AppDatabase>()
    val atomStore = koinInject<AtomicMemoryRepository>()
    val scope = rememberCoroutineScope()
    val tab = if (section == "grants") "工具授权与记录" else "窗口与审阅"
    var history by rememberSaveable(actor.id, actor.memoryId, section) { mutableStateOf(false) }
    val listScroll = rememberScrollState()
    var page by rememberSaveable(actor.id, actor.memoryId, section) { mutableIntStateOf(0) }
    var selected by rememberSaveable(actor.id, actor.memoryId, tab) { mutableStateOf<String?>(null) }
    var pendingOnly by rememberSaveable(actor.id, actor.memoryId, tab) { mutableStateOf(false) }
    var digestOpen by remember(selected) { mutableStateOf(false) }
    val reviewScroll = key(selected) { rememberScrollState() }
    val historyScroll = key(selected) { rememberScrollState() }
    var retry by remember { mutableIntStateOf(0) }
    var loadFailed by remember(page, actor.id, actor.memoryId) { mutableStateOf(false) }
    var note by remember(tab, selected) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val revision by AtomQueue.revision.collectAsState()
    val work by remember(context) {
        WorkManager.getInstance(context).getWorkInfosByTagFlow("infoset.atom.progress")
    }.collectAsState(initial = emptyList())
    val running = remember(work) { work.filter { it.state == WorkInfo.State.RUNNING }.flatMap { it.tags }.toSet() }
    val queued = remember(work) { work.filterNot { it.state.isFinished }.flatMap { it.tags }.toSet() }
    fun runAction(action: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                note = withContext(Dispatchers.IO) { action() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                note = "操作未完成，请核对来源和最新版本后再试。"
            } finally {
                busy = false
            }
        }
    }
    @Composable
    fun IdleDream(id: String) {
        val linked = dreamLinked(actor, id)
        val missing = remember(settings, actor) { dreamMissingRequirements(settings, actor) }
        val ready = missing.isEmpty()
        fun changeDream(on: Boolean) = runAction {
            var previous: String? = null
            if (on) {
                val trusted = context.readStringPreference("infoset.primaryConversationIdV2.${actor.id}")
                    ?.let { runCatching { kotlin.uuid.Uuid.parse(it) }.getOrNull() }
                val liveMain = narrationMain(actor.id, trusted, archive.observeBranchMetadata(actor.id).first())
                check(liveMain?.toString() == id)
            }
            liveSettings.update { currentSettings ->
                val current = requireNotNull(currentSettings.getAssistantById(actor.id))
                check(current.memoryId == actor.memoryId)
                if (on) check(dreamMissingRequirements(currentSettings, current).isEmpty())
                else check(dreamLinked(current, id))
                previous = current.atomizationWindow
                currentSettings.copy(assistants = currentSettings.assistants.map {
                    if (it.id == actor.id) it.withDreamWindow(id, on) else it
                })
            }
            previous?.takeIf { !on || it != id }?.let {
                WorkManager.getInstance(context).cancelUniqueWork("idle-atoms/$it")
            }
            if (on) {
                val saved = liveSettings.awaitLoaded().getAssistantById(actor.id)
                check(saved != null && dreamLinked(saved, id) &&
                    dreamMissingRequirements(liveSettings.awaitLoaded(), saved).isEmpty())
                AtomQueue.enqueue(context, kotlin.uuid.Uuid.parse(id), true, "idle_main")
                "已设置做梦时段，实际请求仍需通过运行时权限和预算检查。"
            } else "已取消做梦设置，原文和断点保留。"
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("主时间线 · 每晚一次做梦", style = MaterialTheme.typography.titleSmall)
                Text("有新增才开始；回到应用后不开始下一步。保留断点，分批提取、整理、决策与同步。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SetGlassSwitch(linked && ready, { on -> changeDream(on) }, enabled = ready && !busy)
        }
        if (!ready) {
            Text(if (linked) "已配置，但做梦未就绪" else "做梦未启用：请先完成以下设置",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            missing.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (linked) TextButton(onClick = { changeDream(false) }, enabled = !busy) { Text("取消已设做梦") }
        }
        if (linked && ready) {
            var range by remember(id) { mutableStateOf(NightDreamSchedule.window(context, id)) }
            var choosing by remember(id) { mutableStateOf(false) }
            var start by remember(id) { mutableStateOf(range.start.toString()) }
            var end by remember(id) { mutableStateOf(range.end.toString()) }
            TextButton(onClick = {
                start = range.start.toString(); end = range.end.toString(); choosing = true
            }) { Text("做梦时段 ${range.start} – ${range.end}") }
            if (choosing) {
                val first = runCatching { java.time.LocalTime.parse(start) }.getOrNull()
                    ?.takeIf { it.second == 0 && it.nano == 0 }
                val last = runCatching { java.time.LocalTime.parse(end) }.getOrNull()
                    ?.takeIf { it.second == 0 && it.nano == 0 }
                val selectedRange = if (first != null && last != null && first != last)
                    NightDreamSchedule.Window(first, last) else null
                SoftwareAlertDialog(
                    onDismissRequest = { choosing = false },
                    title = { Text("做梦时段（本地时间）") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextField(start, { start = it }, label = { Text("开始 HH:mm") }, singleLine = true)
                            TextField(end, { end = it }, label = { Text("结束 HH:mm") }, singleLine = true)
                            Text("结束早于开始表示跨午夜。同一时段保留原有检查点。")
                        }
                    },
                    confirmButton = { TextButton(enabled = selectedRange != null, onClick = {
                        if (selectedRange != null) {
                            try {
                                NightDreamSchedule.setWindow(context, id, selectedRange)
                                range = selectedRange
                                val latest = liveSettings.settingsFlow.value
                                val current = latest.getAssistantById(actor.id)
                                if (current != null && dreamLinked(current, id) &&
                                    dreamMissingRequirements(latest, current).isEmpty())
                                    AtomQueue.enqueue(context, kotlin.uuid.Uuid.parse(id), true, "idle_main")
                            } catch (_: Exception) {
                                note = "时段保存失败，未替换原设置。"
                            }
                        }
                        choosing = false
                    }) { Text("保存") } },
                    dismissButton = { TextButton(onClick = { choosing = false }) { Text("取消") } },
                )
            }
            Text("Android 已排队的检查不会被强制取消，下一次检查按新时段执行；未完成原文与断点保留。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (section == "dream") {
        Surface(Modifier.fillMaxSize().testTag("memory.dream.settings")) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ navigate() }) { Icon(HugeIcons.ArrowLeft01, "返回") }
                    Text("做梦设置", style = MaterialTheme.typography.titleLarge)
                }
                mainWindow?.let { IdleDream(it.toString()) } ?: Text("暂无主时间线")
                DreamReceipts(actor.memoryId, actor, emptyList(), showHistory = false)
                MemoryNotice(note) { note = "" }
            }
        }
        return
    }
    fun back() {
        when {
            history -> history = false
            selected != null && pendingOnly -> pendingOnly = false
            selected != null -> selected = null
            else -> navigate()
        }
    }
    androidx.activity.compose.BackHandler(enabled = history || selected != null) { back() }
    val localDepth = when {
        history -> if (pendingOnly) 3 else 2
        selected != null && pendingOnly -> 2
        selected != null -> 1
        else -> 0
    }
    val localDestination = Triple(selected, pendingOnly, history)
    Surface(Modifier.fillMaxSize().localPageTravel(localDestination, localDepth).testTag("memory.$section")) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ back() }) { Icon(HugeIcons.ArrowLeft01, "返回") }
                Text(when {
                    history -> "提交记录"
                    selected != null && pendingOnly -> "待审原子"
                    selected != null -> "原子记忆工厂"
                    section == "windows" -> "最近窗口"
                    else -> tab
                }, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                if (selected != null && !history) {
                    IconButton({ digestOpen = true }) {
                        val ink = LocalContentColor.current
                        androidx.compose.foundation.Canvas(Modifier.size(22.dp).semantics { contentDescription = "前情摘要" }) {
                            drawRoundRect(ink, Offset(size.width * .09f, size.height * .04f),
                                size = androidx.compose.ui.geometry.Size(size.width * .82f, size.height * .92f),
                                cornerRadius = CornerRadius(4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                            repeat(3) { n ->
                                val y = (.29f + .20f * n) * size.height
                                drawLine(ink, Offset(size.width * .26f, y),
                                    Offset(size.width * (if (n == 2) .54f else .74f), y), 1.4.dp.toPx())
                            }
                        }
                    }
                    IconButton({ history = true }) { Icon(HugeIcons.Clock01, "提交记录") }
                }
            }
            val scroll = when {
                history -> historyScroll
                selected != null -> reviewScroll
                else -> listScroll
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val reviewing = selected != null && !history
            Column(Modifier.fillMaxWidth().weight(1f).then(if (reviewing) Modifier else Modifier.verticalScroll(scroll)),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MemoryNotice(note) { note = "" }
                if (tab == "工具授权与记录") {
                    val ledger = remember(context) { ToolGrants.ledger(context) }
                    val changes by ledger.revision.collectAsState()
                    var readFailed by remember(ledger, changes, retry) { mutableStateOf(false) }
                    val book by produceState<GrantBook?>(null, changes, retry) {
                        value = try {
                            withContext(Dispatchers.IO) { ledger.read() }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            readFailed = true
                            null
                        }
                    }
                    val grants = book?.keys.orEmpty().filter { it.actor == actor.id.toString() }
                    when {
                        readFailed -> TextButton(onClick = { retry++ }) { Text("授权记录暂不可用，点此重试") }
                        book == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        grants.isEmpty() -> Text("这个助手还没有可撤销的工具授权。")
                    }
                    grants.forEach { grant ->
                        val target = grant.target
                        Text(
                            "${target.tool} · ${target.action}\n${target.label}\n" +
                                "项目 · ${grant.project ?: "无项目"}\n记忆库 · ${grant.library}" +
                                (grant.session?.let { "\n会话 · $it" } ?: "")
                        )
                        TextButton({
                            runAction {
                                ledger.recordAll(listOf(grant to "撤销"))
                                "已撤销"
                            }
                        }, enabled = !busy) {
                            Text(if (grant.session == null) "撤销始终允许" else "撤销会话授权")
                        }
                    }
                    HorizontalDivider()
                    Text("最近的授权与使用", style = MaterialTheme.typography.titleSmall)
                    book?.audit.orEmpty().filter {
                        it.startsWith(
                            "${actor.id}|"
                        )
                    }.forEach { Text(it.substringAfter('|'), style = MaterialTheme.typography.bodySmall) }
                } else {
                    key(page, actor.id, actor.memoryId) {
                    val result by produceState<Pair<ConversationPageResult, Map<String, AtomCursor>>?>(
                        null,
                        page,
                        revision, retry
                    ) {
                        loadFailed = false
                        try {
                            value = withContext(Dispatchers.IO) {
                                val list = archive.atomizationWindows(actor.id, page)
                                list to list.items.associate {
                                    it.id.toString() to AtomQueue.read(context, actor, it.id.toString())
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            value = null
                            loadFailed = true
                        }
                    }
                    if (loadFailed) {
                        TextButton({ retry++ }) { Text("窗口读取失败，点击重试") }
                    } else if (result == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    val modelOn = actor.atomizationEnabled && actor.atomizationModelEnabled
                    val enabled = !busy && actor.enableMemory && actor.atomizationEnabled
                    val canExtract = enabled && modelOn && extractModels.isNotEmpty()
                    if (!actor.enableMemory) Text("请先开启记忆")
                    else if (selected == null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("模型处理", style = MaterialTheme.typography.titleSmall)
                            Text(if (extractModels.isEmpty()) "请在忆脉处理里选择可用的提取模型"
                                else "提取 · " + extractModels.joinToString("、") { it.model.displayName },
                                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        SetGlassSwitch(modelOn, { on ->
                            if (!on) actor.atomizationWindow?.let {
                                WorkManager.getInstance(context).cancelUniqueWork("idle-atoms/$it")
                            }
                            update(actor.copy(atomizationEnabled = true, atomizationModelEnabled = on,
                                atomizationTrigger = "manual", atomizationWindow = null))
                        }, enabled = !busy)
                    }
                    if (selected != null && !history && !pendingOnly && actor.enableMemory && (!modelOn || extractModels.isEmpty())) {
                        Text(if (!modelOn) "返回窗口列表开启模型处理" else "请在忆脉处理里选择可用的提取模型")
                    }
                    result?.let { (list, cursors) ->
                        val ids = list.items.map { it.id.toString() }
                        val totals by remember(ids) { archive.atomizationSizes(ids) }.collectAsState(initial = emptyMap())
                        fun progress(id: String, cursor: AtomCursor): String {
                            val key = "atomize/$id"
                            val range = work.firstOrNull { key in it.tags && it.state == WorkInfo.State.RUNNING }
                                ?.progress?.getString("reading")
                            return when {
                                range != null && key in running -> range
                                cursor.extractionDispatch != null && key !in running -> if (cursor.semanticReceipt != null) "首次提取已保存，可继续" else "上次请求结果未确认，需核对"
                                cursor.paused -> cursor.status
                                key in running -> range ?: "进行中"
                                key in queued && cursor.status.contains("重试") -> "等待自动重试"
                                key in queued -> "等待开始"
                                cursor.status == "已排队" || cursor.status == "提取中" -> "等待继续"
                                else -> cursor.status
                            }
                        }
                        fun count(id: String, cursor: AtomCursor): String {
                            val n = totals[id] ?: 0
                            return if (cursor.position > n) "原文已变 · $n 条" else "${cursor.position}/$n 条"
                        }
                        if (selected == null) {
                            list.items.forEachIndexed { number, window ->
                                val id = window.id.toString()
                                val cursor = cursors.getValue(id)
                                val shape = RoundedCornerShape(20.dp)
                                Surface(
                                    onClick = { selected = id; pendingOnly = false },
                                    color = MaterialTheme.colorScheme.surfaceContainer, shape = shape,
                                    modifier = Modifier.fillMaxWidth().testTag("memory.atom.window/$id").runningLight(!cursor.paused && "atomize/$id" in running)
                                ) {
                                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                        Text((page + number + 1).toString().padStart(2, '0') + "    " + (if (window.id == mainWindow) "主时间线" else window.title.ifBlank { actor.name.ifBlank { "Aire" } }),
                                            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall)
                                        Text("${progress(id, cursor)}   ·   待审 ${cursor.pending.size}   ·   已读 ${count(id, cursor)}",
                                            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            if (page > 0 || list.nextOffset != null) Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                            TextButton({ page = (page - 10).coerceAtLeast(0); scope.launch { listScroll.scrollTo(0) } }, enabled = page > 0) { Text("上一页") }
                            TextButton(
                                { list.nextOffset?.let { page = it; scope.launch { listScroll.scrollTo(0) } } },
                                enabled = list.nextOffset != null
                            ) { Text("下一页") }
                            }
                        }
                        if (selected != null && list.items.none { it.id.toString() == selected }) Text("窗口列表有变化，请返回重选。")
                        list.items.filter { it.id.toString() == selected }.forEach { window ->
                            val id = window.id.toString()
                            val cursor = cursors.getValue(id)
                            fun change(block: suspend (AtomCursor) -> AtomCursor) = runAction {
                                AtomQueue.lock.withLock {
                                    check(AtomQueue.read(context, actor, id) == cursor)
                                    AtomQueue.save(context, actor, id, block(cursor))
                                }
                                "已更新"
                            }
                            val colors = MaterialTheme.colorScheme
                            val still = systemReducedMotion()
                            Surface(
                                modifier = Modifier.fillMaxWidth().runningLight(!cursor.paused && "atomize/$id" in running), shape = RoundedCornerShape(22.dp),
                                color = colors.surfaceContainerHigh.copy(alpha = .76f),
                                border = BorderStroke(1.dp, Brush.linearGradient(listOf(
                                    Color.White.copy(alpha = .38f), colors.outlineVariant.copy(alpha = .42f),
                                    colors.primary.copy(alpha = .16f),
                                ))),
                            ) {
                                Column(Modifier.background(Brush.horizontalGradient(listOf(
                                    colors.primary.copy(alpha = .07f), colors.surface.copy(alpha = .05f)
                                ))).padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text((if (window.id == mainWindow) "主时间线" else window.title.ifBlank { actor.name.ifBlank { "Aire" } }),
                                            Modifier.weight(1f).padding(end = 10.dp), maxLines = 1,
                                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                                        if (!history && cursor.pending.isNotEmpty()) TextButton({ pendingOnly = !pendingOnly }) {
                                            Text(if (pendingOnly) "窗口进度" else "待审 " + cursor.pending.size + "  ›")
                                        }
                                    }
                                    MemoryWorkStatusLabel(
                                        (if (cursor.pauseRequested) "本批完成后暂停" else progress(id, cursor)) +
                                            " · 已读 ${count(id, cursor)} · 跳过 ${cursor.skipped}",
                                        owner = actor.id.toString(), library = actor.memoryId,
                                        taskKeys = setOf("atomize/$id"), active = "atomize/$id" in running,
                                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                                    )
                                    Text(buildString {
                                        append(if (cursor.deferredExtractionPages > 0) "已走完 ${cursor.batchNumber} 批"
                                            else "已完成 ${cursor.batchNumber} 批")
                                        if (cursor.deferredExtractionPages > 0) append(" · ${cursor.deferredExtractionPages} 页待复核")
                                        if (cursor.batchEnd > cursor.position) append(" · 本批至第 ${cursor.batchEnd} 条")
                                        if (cursor.offset > 0) append(" · 长消息已读 ${cursor.offset} 字")
                                    }, style = MaterialTheme.typography.labelMedium, color = colors.primary)
                                }
                            }
                            LaunchedEffect(id, cursor.pending.size) {
                                if (cursor.pending.isEmpty()) pendingOnly = false
                            }
                            var approved by remember(id) { mutableStateOf(emptySet<AtomCandidate>()) }
                            var candidateDrafts by remember(id) { mutableStateOf<Map<AtomCandidate, AtomCandidate>>(emptyMap()) }
                            // Unchanged choices survive progress updates; stale source/versions lose their draft.
                            LaunchedEffect(id, cursor.pending) {
                                approved = approved.intersect(cursor.pending.toSet())
                                candidateDrafts = candidateDrafts.filterKeys { it in cursor.pending }
                            }
                            if (!history) {
                            if (digestOpen) SoftwareAlertDialog(onDismissRequest = { digestOpen = false },
                                title = { Text("前情摘要 · 已读 ${cursor.position} 条") },
                                text = {
                                    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        if (cursor.localPasses > 0) Text("其中 ${cursor.localPasses} 批有片段改用本机提取",
                                            style = MaterialTheme.typography.labelSmall)
                                        Text(cursor.digest.ifBlank { "还没有生成摘要" })
                                    }
                                },
                                confirmButton = { TextButton({ digestOpen = false }) { Text("完成") } })
                            if (!pendingOnly) {
                            var batchOpen by rememberSaveable(id) { mutableStateOf(false) }
                            if (batchOpen) {
                                var raw by rememberSaveable(id) { mutableStateOf(cursor.windowLimit.toString()) }
                                val limit = raw.toIntOrNull()?.takeIf { it in 1..300 }
                                SoftwareAlertDialog(onDismissRequest = { batchOpen = false },
                                    title = { Text("每批原文条数") },
                                    text = {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(value = raw, onValueChange = { value ->
                                                if (value.length <= 3 && value.all { it in '0'..'9' }) raw = value
                                            }, singleLine = true, label = { Text("1 至 300 条") },
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                                isError = limit == null, modifier = Modifier.fillMaxWidth().testTag("memory.batch.input"))
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                                listOf(50, 100, 300).forEach { n ->
                                                    FilterChip(limit == n, { raw = n.toString() }, { Text("$n") })
                                                }
                                            }
                                            Text("仅应用于这个窗口的下一批，已读进度保留。",
                                                style = MaterialTheme.typography.bodySmall)
                                        }
                                    },
                                    confirmButton = {
                                        TextButton({
                                            if (limit != null) {
                                                batchOpen = false
                                                change { it.copy(windowLimit = limit) }
                                            }
                                        }, enabled = limit != null && !busy && "atomize/$id" !in queued) { Text("保存") }
                                    }, dismissButton = { TextButton({ batchOpen = false }) { Text("取消") } })
                            }
                            var reset by remember(id) { mutableStateOf(false) }
                            var deferredPicker by remember(id) { mutableStateOf(false) }
                            var deferredChoice by remember(id) { mutableStateOf<String?>(null) }
                            if (cursor.deferredPages.isNotEmpty() && cursor.deferredReplay == null) {
                                TextButton(onClick = { deferredPicker = true },
                                    enabled = cursor.paused && cursor.extractionDispatch == null && canExtract && !busy) {
                                    Text("查看待复核页（" + cursor.deferredPages.size + "）")
                                }
                            }
                            if (cursor.deferredReplay?.prepared == false && cursor.paused && cursor.extractionDispatch == null)
                                TextButton(onClick = { runAction {
                                    AtomQueue.leaveDeferredPage(context, actor, id, cursor)
                                    "已返回原进度，所选页仍待复核"
                                } }) { Text("保留这页，返回原进度") }
                            if (deferredPicker) SoftwareAlertDialog(onDismissRequest = { deferredPicker = false },
                                title = { Text("待复核的提取页") }, text = {
                                    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                                        for (page in cursor.deferredPages) TextButton(onClick = {
                                            deferredPicker = false; deferredChoice = page.id
                                        }) { Text("第 " + (page.from + 1) + " 至 " + page.until + " 条" +
                                            if (page.start.offset > 0) " · 长消息续页" else "") }
                                    }
                                }, confirmButton = { TextButton({ deferredPicker = false }) { Text("关闭") } })
                            cursor.deferredPages.firstOrNull { it.id == deferredChoice }?.let { selected ->
                                SoftwareAlertDialog(onDismissRequest = { deferredChoice = null },
                                    title = { Text("仅重新提取所选页？") }, text = {
                                        Text(selected.reason.ifBlank { "原请求是否计费未知。" } +
                                            "只重发这页，可能再次计费；其他完成页不会重跑。")
                                    }, confirmButton = { TextButton({
                                        deferredChoice = null
                                        runAction {
                                            AtomQueue.reopenDeferredPage(context, actor, id, cursor, selected.id, archive)
                                            "已排入所选页"
                                        }
                                    }) { Text("确认仅重发这页") } },
                                    dismissButton = { TextButton({ deferredChoice = null }) { Text("取消") } })
                            }
                            var resolveDispatch by remember(id) { mutableStateOf(false) }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically) {
                                TextButton({ batchOpen = true }, modifier = Modifier.testTag("memory.batch.size"),
                                    enabled = !busy && cursor.extractionDispatch == null && "atomize/$id" !in queued) { Text("每批 ${cursor.windowLimit} 条") }
                                val active = "atomize/$id" in queued && (!cursor.paused || "atomize/$id" in running)
                                FilledTonalIconButton({
                                    if (!active && cursor.extractionDispatch != null) resolveDispatch = true
                                    else runAction {
                                        AtomQueue.lock.withLock {
                                            val latest = AtomQueue.read(context, actor, id)
                                            if (latest.pauseRequested) {
                                                AtomQueue.save(context, actor, id, latest.copy(pauseRequested = false, status = "继续当前批"))
                                            } else if (active && "atomize/$id" in running) {
                                                // Paid in-flight batch finishes and commits before pause.
                                                AtomQueue.save(context, actor, id, latest.copy(pauseRequested = true))
                                            } else if (active) {
                                                WorkManager.getInstance(context).cancelUniqueWork("atomize/$id")
                                                WorkManager.getInstance(context).cancelUniqueWork("idle-atoms/$id")
                                                AtomQueue.save(context, actor, id, latest.copy(paused = true, pauseRequested = false, status = "已暂停"))
                                            } else {
                                                check(latest.extractionDispatch == null) { "上次请求结果需单独确认" }
                                                AtomQueue.save(context, actor, id, latest.copy(paused = false, pauseRequested = false, status = "等待开始"))
                                                AtomQueue.enqueue(context, window.id, true,
                                                    latest.deferredReplay?.let { "deferred/" + it.pageId }.orEmpty())
                                            }
                                        }
                                        ""
                                    }
                                }, enabled = !busy && (active || canExtract)) {
                                    Icon(if (active && !cursor.pauseRequested) HugeIcons.Pause else HugeIcons.Play,
                                        if (cursor.pauseRequested) "取消待暂停" else if (active) "暂停" else if (cursor.extractionDispatch != null) "核对中断" else if (cursor.position == 0) "开始整理" else "继续整理", Modifier.size(20.dp))
                                }
                                IconButton({ reset = true }, enabled = canExtract && !active && "atomize/$id" !in queued &&
                                    cursor.extractionDispatch == null && cursor.writing.isEmpty() && (cursor.position > 0 || cursor.offset > 0 || cursor.pending.isNotEmpty())) {
                                    Icon(HugeIcons.Refresh01, "从头重读", Modifier.size(21.dp))
                                }
                            }
                            if (resolveDispatch && cursor.extractionDispatch != null) {
                                fun resolve(retry: Boolean) {
                                    resolveDispatch = false
                                    runAction {
                                        AtomQueue.resolveUncertainExtraction(context, actor, id, cursor, retry, archive)
                                        if (cursor.semanticReceipt != null) "恢复已保存的提取结果" else if (retry) "已确认重发" else "本页待复核，其他内容继续"
                                    }
                                }
                                SoftwareAlertDialog(onDismissRequest = { resolveDispatch = false },
                                    title = { Text("核对上次中断") }, text = {
                                        Column {
                                            if (cursor.semanticReceipt != null) {
                                                Text("首次提取结果已保存。恢复时不会重复发送；未确认的解释仍可逐条核对。")
                                            } else {
                                                Text(cursor.extractionDispatch.reason.ifBlank { "上次提取可能已发送或计费，但结果未保存。" } + "确认重发可能再次计费；也可保留本页待复核。")
                                                TextButton(onClick = { resolve(false) }) { Text("本页待复核，继续其他内容") }
                                            }
                                        }
                                    }, confirmButton = { TextButton(onClick = { resolve(true) }) { Text(if (cursor.semanticReceipt != null) "恢复已有结果" else "确认重发") } },
                                    dismissButton = { TextButton({ resolveDispatch = false }) { Text("取消") } })
                            }
                            if (cursor.writing.isEmpty() && "atomize/$id" !in queued) {
                                if (reset && cursor.extractionDispatch == null) SoftwareAlertDialog(onDismissRequest = { reset = false },
                                    title = { Text("重新整理这个窗口？") },
                                    text = { Text("将清空本窗待审候选，保留已保存的记忆和撤销记录。") },
                                    confirmButton = { TextButton(onClick = {
                                        reset = false
                                        runAction {
                                            AtomQueue.lock.withLock {
                                                check(cursor.extractionDispatch == null && AtomQueue.read(context, actor, id) == cursor)
                                                AtomQueue.save(context, actor, id, AtomCursor(windowLimit = cursor.windowLimit, receipts = cursor.receipts,
                                                    inputEpoch = UUID.randomUUID().toString()))
                                            }
                                            AtomQueue.enqueue(context, window.id, true)
                                            "已重新排队"
                                        }
                                    }) { Text("重读") } },
                                    dismissButton = { TextButton({ reset = false }) { Text("取消") } })
                            }
                            if (cursor.status == "处理失败") cursor.failures.lastOrNull()?.let {
                                Text("上次提取失败 · " + it.substringAfterLast('·').trim(), color = MaterialTheme.colorScheme.error)
                            }
                            }
                            if (cursor.writing.isNotEmpty()) {
                                FilledTonalButton({
                                    change { state ->
                                        check(state.batchKey != null)
                                        AtomQueue.finish(context, actor, id, state, archive, service, liveSettings)
                                    }
                                }, enabled = enabled) {
                                    Text("继续回填 ${cursor.writing.size} 条")
                                }
                            } else if (cursor.pending.isNotEmpty()) {
                                var reviewPage by rememberSaveable(id) { mutableIntStateOf(0) }
                                val lastPage = (cursor.pending.size - 1) / ATOM_REVIEW_PAGE_SIZE
                                val visiblePage = reviewPage.coerceIn(0, lastPage)
                                LaunchedEffect(visiblePage, reviewPage) { reviewPage = visiblePage }
                                val visibleRows = atomReviewPage(cursor.pending, visiblePage)
                                val choices by key(id, visiblePage, visibleRows, actor.id, actor.memoryId, actor.enableMemory) {
                                    produceState<List<AtomCandidate>>(emptyList(), actor, settings) {
                                    value = emptyList()
                                    db.invalidationTracker.createFlow("message_node", "conversationentity").collect {
                                        value = emptyList()
                                        value = withContext(Dispatchers.IO) {
                                            AtomQueue.verifiedCandidateRows(liveSettings, archive, actor, id, visibleRows)
                                        }
                                    }
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    TextButton({ reviewPage-- }, enabled = visiblePage > 0 && !busy) { Text("上一页") }
                                    Text("待审 ${cursor.pending.size} · ${visiblePage + 1}/${lastPage + 1}", style = MaterialTheme.typography.titleSmall)
                                    TextButton({ reviewPage++ }, enabled = visiblePage < lastPage && !busy) { Text("下一页") }
                                }
                                if (choices.size < visibleRows.size) Text("本页来源待核验或已失效的候选不会显示，也不会提交。")
                                // Every visible verified candidate can be selected. For an
                                // unreviewed interpretation, selecting explicitly means preserve
                                // the original wording, never accept the model suggestion.
                                val selectable = choices.mapNotNull { item -> confirmedCandidateSelection(item, candidateDrafts[item])?.let { item to it } }.toMap()
                                val selectedRows = choices.filter { it in approved && it in selectable }
                                val editedRows = selectedRows.map { selectable.getValue(it) }
                                val updates = editedRows.filter { it.action == "update" }.map { it.target }
                                val unique = updates.all { target -> editedRows.count { it.target == target } == 1 }
                                if (!unique) Text("同一条记忆有多个更新，请只选择一个版本。")
                                Text("勾选即人工确认当前可见候选总结；保留原话请点专用按钮。", style = MaterialTheme.typography.bodySmall)
                                var selectAllOpen by remember(id, visiblePage) { mutableStateOf(false) }
                                val unresolved = choices.filterNot { it in selectable }
                                if (unresolved.isNotEmpty()) Text("另有 ${unresolved.size} 条须编辑或明确保留原话。", style = MaterialTheme.typography.bodySmall)
                                val allSelected = choices.isNotEmpty() && selectedRows.size == choices.size
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    TextButton({
                                        if (allSelected) approved -= choices.toSet()
                                        else if (unresolved.isNotEmpty()) selectAllOpen = true
                                        else {
                                            candidateDrafts += selectable
                                            approved += choices
                                        }
                                    }, enabled = !busy && choices.isNotEmpty(), modifier = Modifier.testTag("memory.candidate.select-all")) {
                                        Text(if (allSelected) "取消全选" else "全选")
                                    }
                                    Button({
                                        // Approve the complete selected set; write each related group at its
                                        // own durable checkpoint. No unselected source becomes editable.
                                        val selected = selectedRows.zip(editedRows)
                                        runAction {
                                            var submitted = 0
                                            var failures = 0
                                            var uncertain = false
                                            val groups = selected.groupBy { (_, edited) ->
                                                edited.target?.let { "target:$it" } ?: "fact:${edited.fact}"
                                            }.values.flatMap { it.chunked(200) }
                                            for (group in groups) {
                                                if (uncertain) break
                                                currentCoroutineContext().ensureActive()
                                                AtomQueue.lock.withLock {
                                                    val live = AtomQueue.read(context, actor, id)
                                                    val originals = group.map { it.first }
                                                    val writing = group.map { it.second }
                                                    if (live.writing.isNotEmpty() || !live.pending.containsAll(originals)) {
                                                        failures += group.size
                                                        return@withLock
                                                    }
                                                    if (AtomQueue.verifiedCandidateRows(liveSettings, archive, actor, id, originals).size != originals.size) {
                                                        failures += group.size
                                                        return@withLock
                                                    }
                                                    val fingerprint = atomDigest(kotlinx.serialization.json.Json.encodeToString(writing))
                                                    val key = "review/$id/$fingerprint"
                                                    val ready = live.copy(writing = writing, batchKey = key,
                                                        pending = live.pending - originals.toSet())
                                                    withContext(NonCancellable) {
                                                        AtomQueue.save(context, actor, id, ready)
                                                        try {
                                                            AtomQueue.finish(context, actor, id, ready, archive, service, liveSettings)
                                                            submitted += group.size
                                                        } catch (e: Exception) {
                                                            val operation = UUID.nameUUIDFromBytes("candidate/${actor.memoryId}/$key".toByteArray()).toString()
                                                            val receipt = runCatching {
                                                                db.daddyHomeDao().atomOperationReceipt(actor.memoryId, DADDY_ACTOR_ID, operation)
                                                            }
                                                            if (receipt.isSuccess && receipt.getOrNull() != null) {
                                                                try {
                                                                    AtomQueue.finish(context, actor, id, ready, archive, service, liveSettings)
                                                                    submitted += group.size
                                                                } catch (_: Exception) { uncertain = true }
                                                            } else if (receipt.isSuccess && (e is IllegalArgumentException || e is IllegalStateException)) {
                                                                // The transaction rolled back and no receipt exists. Restore
                                                                // the exact original candidates; the local drafts stay local.
                                                                AtomQueue.save(context, actor, id, live)
                                                                failures += group.size
                                                            } else {
                                                                // Keep writing checkpoint+key for idempotent manual recovery.
                                                                uncertain = true
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            "已提交 $submitted 条" + (if (failures > 0) "；$failures 条未提交，保留后可重试" else "") +
                                                (if (uncertain) "；有一批回执待核对，可继续回填，未再提交其余候选。" else "")
                                        }
                                    }, enabled = enabled && unique && selectedRows.isNotEmpty(), modifier = Modifier.testTag("memory.candidate.submit")) {
                                        Text("提交本页 ${selectedRows.size} 条")
                                    }
                                }
                                if (selectAllOpen) SoftwareAlertDialog(onDismissRequest = { selectAllOpen = false },
                                    title = { Text("确认本页候选") },
                                    text = { Text("可人工确认的 ${selectable.size} 条采用当前候选；其余 ${unresolved.size} 条需要编辑或明确保留原话。全选时是否保留这些条目的原话？") },
                                    confirmButton = { TextButton({
                                        candidateDrafts += selectable + unresolved.associateWith { retainedCandidateOriginal(candidateDrafts[it] ?: it) }
                                        approved += choices
                                        selectAllOpen = false
                                    }) { Text("确认全选（其余保留原话）") } },
                                    dismissButton = { TextButton({
                                        candidateDrafts += selectable
                                        approved += selectable.keys
                                        selectAllOpen = false
                                    }) { Text("仅选择可确认总结") } })
                                val appeared = remember(id) { mutableSetOf<AtomCandidate>() }
                                androidx.compose.foundation.lazy.LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    state = key(id, visiblePage) { androidx.compose.foundation.lazy.rememberLazyListState() },
                                ) {
                                    items(choices.size) { index ->
                                        val item = choices[index]
                                        val draft = candidateDrafts[item] ?: item
                                        val appear = remember(id, item, still) {
                                            androidx.compose.animation.core.MutableTransitionState(
                                                still || item in appeared || index > 7
                                            ).apply { targetState = true }
                                        }
                                        SideEffect { if (index <= 7) appeared.add(item) }
                                        androidx.compose.animation.AnimatedVisibility(
                                            visibleState = appear,
                                            enter = androidx.compose.animation.fadeIn(
                                                androidx.compose.animation.core.tween(220, index.coerceAtMost(7) * 28)
                                            ) + androidx.compose.animation.slideInVertically(
                                                androidx.compose.animation.core.tween(260, index.coerceAtMost(7) * 28)
                                            ) { it / 6 },
                                        ) {
                                            Column {
                                                val action = when (item.action) {
                                                    "create" -> "新增"
                                                    "update" -> "更新"
                                                    else -> "合并来源"
                                                }
                                                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .48f))
                                                var interpretationOpen by remember(item) { mutableStateOf(false) }
                                                var interpretation by remember(item) { mutableStateOf("") }
                                                Row(Modifier.fillMaxWidth().background(
                                                    if (item in approved) colors.primary.copy(alpha = .065f) else Color.Transparent,
                                                    RoundedCornerShape(16.dp),
                                                ).testTag("memory.candidate.select/$index").clickable(enabled = !busy) {
                                                    if (item in approved) approved -= item
                                                    else {
                                                        val picked = confirmedCandidateSelection(item, candidateDrafts[item])
                                                        if (picked == null) {
                                                            interpretation = draft.interpretation ?: item.suggestedInterpretation.orEmpty()
                                                            interpretationOpen = true
                                                        } else {
                                                            candidateDrafts += item to picked
                                                            approved += item
                                                        }
                                                    }
                                                }, verticalAlignment = Alignment.CenterVertically) {
                                                    Checkbox(item in approved, onCheckedChange = null, enabled = !busy)
                                                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                                        item.ledgerId?.let { ledgerId ->
                                                            val reference by produceState<String?>(null, actor.memoryId, ledgerId) {
                                                                val old = atomStore.getAtom(actor.memoryId, ledgerId)
                                                                value = if (old?.sourceRef == AIRE_LEDGER_LOCAL &&
                                                                    old.state == me.rerere.rikkahub.data.model.MemoryAtomState.ACTIVE) {
                                                                    "账本 · " + old.topic.orEmpty() + "\n" + old.statement
                                                                } else "账本已更新，请跳过这条并重新核对"
                                                            }
                                                            Text(reference ?: "读取账本…", color = colors.onSurfaceVariant,
                                                                style = MaterialTheme.typography.bodySmall)
                                                        }
                                                        val label = if (item.ledgerId != null) {
                                                            val day = item.evidenceAt?.let {
                                                                java.text.SimpleDateFormat("yyyy.MM.dd", java.util.Locale.ROOT)
                                                                    .format(java.util.Date(it)) + " · "
                                                            }.orEmpty()
                                                            day + "另存原话，保留账本"
                                                        } else if (item.needsInterpretation && !draft.needsInterpretation) if (draft.interpretation == null) "已人工选择 · 保留原话" else "已人工确认候选总结"
                                                        else if (item.needsInterpretation) "未提炼 · 原话待核" else if (item.conflict) "冲突 · $action" else action
                                                        Text(label,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            color = if (item.conflict) colors.error else colors.primary)
                                                        Text(draft.fact, style = MaterialTheme.typography.bodyMedium)
                                                        item.suggestedInterpretation?.takeIf { draft.needsInterpretation }?.let { suggestion ->
                                                            Text("模型建议 · 尚未核验", color = colors.error, style = MaterialTheme.typography.labelSmall)
                                                            Text(suggestion, modifier = Modifier.testTag("memory.candidate.suggestion"),
                                                                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                                        }
                                                        item.sourceExcerpt?.takeIf { it.isNotBlank() && it !in item.fact }?.let { evidence ->
                                                            Text("原话 · ${item.evidence.size} 段", Modifier.padding(top = 6.dp),
                                                                style = MaterialTheme.typography.labelSmall, color = colors.primary)
                                                            Text(evidence, Modifier.testTag("memory.candidate.evidence"),
                                                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                                                        }
                                                    }
                                                }
                                                var editing by remember(item) { mutableStateOf(false) }
                                                if (editing) {
                                                    InlineAtomTags(draft.tags, cancel = { editing = false }) { tags ->
                                                        candidateDrafts = candidateDrafts + (item to draft.copy(tags = tags))
                                                        editing = false
                                                    }
                                                } else TextButton({ editing = true }, enabled = !busy) {
                                                    Text(draft.tags.joinToString("  ") { "#$it" }.ifBlank { "添加标签" } + "  ›")
                                                }
                                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                    TextButton({
                                                        candidateDrafts = candidateDrafts + (item to retainedCandidateOriginal(draft))
                                                        approved = approved + item
                                                    }, enabled = !busy, modifier = Modifier.weight(1f).testTag("memory.candidate.keep-raw/$index"),
                                                        contentPadding = PaddingValues(horizontal = 2.dp)) {
                                                        Text("保留原话", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                    TextButton({ interpretation = draft.interpretation ?: item.suggestedInterpretation.orEmpty(); interpretationOpen = true },
                                                        enabled = !busy, modifier = Modifier.weight(1.3f).testTag("memory.candidate.edit/$index"),
                                                        contentPadding = PaddingValues(horizontal = 2.dp)) {
                                                        Text("编辑候选总结", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                    IconButton({ change { current -> current.copy(pending = current.pending - item,
                                                        skipped = current.skipped + 1) } }, enabled = !busy,
                                                        modifier = Modifier.testTag("memory.candidate.reject/$index")) {
                                                        Icon(HugeIcons.Cancel01, contentDescription = "拒绝此候选（保留原始消息）", tint = colors.error)
                                                    }
                                                }
                                                if (interpretationOpen) {
                                                    val supported = if (item.stamp != null) semanticTextClean(interpretation)
                                                        else supportedInterpretation(interpretation, item.statement, item.context.map { it.quote }, item.speaker ?: "隐")
                                                    SoftwareAlertDialog(onDismissRequest = { interpretationOpen = false },
                                                        title = { Text("编辑候选总结") },
                                                        text = {
                                                            Column {
                                                                Text("模型建议不是已核验事实。原话不变；可编辑为证据支持的总结，或清空后明确保留原话。")
                                                                OutlinedTextField(interpretation, { if (it.length <= 180) interpretation = it },
                                                                    label = { Text("候选总结") }, modifier = Modifier.fillMaxWidth(),
                                                                    isError = interpretation.isNotBlank() && supported == null)
                                                            }
                                                        },
                                                        confirmButton = {
                                                            TextButton(enabled = interpretation.isBlank() || supported != null, onClick = {
                                                                val corrected = if (supported != null && item.stamp != null)
                                                                    draft.withLocalInterpretation(supported, "confirmed_user")
                                                                else draft.copy(interpretation = supported, needsInterpretation = false,
                                                                    semanticAuthority = null, semanticProof = null)
                                                                candidateDrafts = candidateDrafts + (item to corrected)
                                                                approved = approved + item
                                                                interpretationOpen = false
                                                            }) { Text("保留编辑") }
                                                        }, dismissButton = { TextButton({ interpretationOpen = false }) { Text("取消") } })
                                                }
                                                item.target?.let { Text("对应记忆 · $it", style = MaterialTheme.typography.labelSmall) }
                                            }
                                        }
                                    }
                                }
                            }
                            } else {
                            if (cursor.receipts.isEmpty()) Text("还没有提交记录")
                            var rollback by remember(id) { mutableStateOf<String?>(null) }
                            cursor.receipts.asReversed().forEachIndexed { index, receipt ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("批次 ${cursor.receipts.size - index}   ·   ${receipt.take(8)}",
                                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    TextButton({ rollback = receipt }, enabled = !busy) { Text("回滚") }
                                }
                            }
                            rollback?.takeIf { it in cursor.receipts }?.let { receipt ->
                                SoftwareAlertDialog(
                                    onDismissRequest = { rollback = null },
                                    title = { Text("回滚这次提交？") },
                                    text = { Text("将还原批次 ${receipt.take(8)} 对记忆的修改。窗口原话仍会保留。") },
                                    dismissButton = { TextButton({ rollback = null }) { Text("取消") } },
                                    confirmButton = {
                                        TextButton({
                                            rollback = null
                                            change {
                                                service.undo(actor.memoryId, receipt, "memory_atom_batch")
                                                it.copy(receipts = it.receipts - receipt, status = "已回滚")
                                            }
                                        }, enabled = !busy) { Text("确认回滚") }
                                    },
                                )
                            }
                            }
                        }
                    }
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.runningLight(active: Boolean): Modifier {
    if (!active) return this
    val ink = MaterialTheme.colorScheme.primary
    val phase = if (systemReducedMotion()) null else rememberInfiniteTransition(label = "reading").animateFloat(
        -.35f, 1.35f, infiniteRepeatable(tween(1900, easing = LinearEasing)), label = "light")
    return drawWithContent {
        drawContent()
        val x = (phase?.value ?: .5f) * size.width
        val glow = Brush.linearGradient(
            listOf(ink.copy(alpha = .26f), ink, Color.White.copy(alpha = .95f), ink, ink.copy(alpha = .26f)),
            Offset(x - size.width * .30f, 0f), Offset(x + size.width * .30f, size.height))
        val inset = 1.3.dp.toPx()
        drawRoundRect(glow, topLeft = Offset(inset, inset),
            size = androidx.compose.ui.geometry.Size((size.width - 2 * inset).coerceAtLeast(0f),
                (size.height - 2 * inset).coerceAtLeast(0f)),
            cornerRadius = CornerRadius(20.dp.toPx()), style = Stroke(inset * 1.7f))
    }
}
