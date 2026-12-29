package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.CrossGalaxyDecisionPlanner
import me.rerere.rikkahub.data.repository.CrossGalaxyDecisionPlan
import me.rerere.rikkahub.data.repository.CrossGalaxyDecisionApplyService
import me.rerere.rikkahub.data.repository.CrossGalaxyMergeHistory
import me.rerere.rikkahub.data.repository.GalaxyReviews
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject

internal data class CrossGalaxyDecisionAction(val busy: Boolean, val click: () -> Unit,
    val historyAvailable: Boolean, val openHistory: () -> Unit)

internal fun canProceedWithoutCrossCandidates(plan: CrossGalaxyDecisionPlan): Boolean =
    plan.valid && plan.unavailableReports == 0 && plan.incompleteGalaxies == 0 &&
        plan.excludedAtoms == 0 && plan.groups.isEmpty() && plan.candidatePairs == 0

/** A distinct local-only interstitial before manual decision publication. A candidate
 * scan is neither a merge nor authorization for model calls or a whole-library run. */
@Composable
internal fun rememberCrossGalaxyDecisionAction(actor: Uuid, library: String, enabled: Boolean,
    onDecision: () -> Unit, onOpenAtom: (String) -> Unit): CrossGalaxyDecisionAction {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val planner = remember(context, actor, library) { CrossGalaxyDecisionPlanner(context, actor, library) }
    val service = koinInject<CrossGalaxyDecisionApplyService>()
    val db = koinInject<AppDatabase>()
    val store = koinInject<SettingsStore>()
    val canProceed by rememberUpdatedState(enabled)
    val currentScope by rememberUpdatedState(actor to library)
    fun stillSameScope() = currentScope == (actor to library)
    val decide by rememberUpdatedState(onDecision)
    val openAtom by rememberUpdatedState(onOpenAtom)
    var busy by remember(actor, library) { mutableStateOf(false) }
    var shown by remember(actor, library) { mutableStateOf(false) }
    var plan by remember(actor, library) { mutableStateOf<CrossGalaxyDecisionPlan?>(null) }
    var checked by remember(actor, library) { mutableStateOf<Map<String, List<MemoryAtom>>>(emptyMap()) }
    var evidenceEpoch by remember(actor, library) { mutableIntStateOf(0) }
    var selected by remember(actor, library) { mutableStateOf<Set<String>>(emptySet()) }
    var status by remember(actor, library) { mutableStateOf("") }
    var confirmation by remember(actor, library) { mutableStateOf<Set<String>?>(null) }
    var historyOpen by remember(actor, library) { mutableStateOf(false) }
    var history by remember(actor, library) { mutableStateOf<List<CrossGalaxyMergeHistory>>(emptyList()) }
    var undoId by remember(actor, library) { mutableStateOf<String?>(null) }
    suspend fun refreshHistory() { history = withContext(Dispatchers.IO) { service.history(library, actor) } }
    LaunchedEffect(actor, library) {
        try { refreshHistory() } catch (e: CancellationException) { throw e } catch (_: Exception) { history = emptyList() }
    }
    // Do not retain disconnected original text or allow a stale selected group to
    // be committed after a source, membership, lock, or permission changes.
    LaunchedEffect(shown, actor, library) {
        if (!shown) return@LaunchedEffect
        db.invalidationTracker.createFlow("memory_atom", "object_reference_edge", "memory_galaxy",
            "memory_galaxy_membership", "message_node", "ConversationEntity", "actor_capability_grant")
            .drop(1).collect {
                evidenceEpoch++
                if (checked.isNotEmpty() || selected.isNotEmpty()) {
                    checked = emptyMap(); selected = emptySet(); confirmation = null
                    status = "原话、归属或权限有变化，请重新核对候选。"
                }
            }
    }
    LaunchedEffect(shown, actor, library) {
        if (!shown) return@LaunchedEffect
        store.settingsFlow.drop(1).collect {
            evidenceEpoch++
            checked = emptyMap(); selected = emptySet(); confirmation = null
        }
    }
    // Encrypted report changes are not Room invalidations. Clear the affected
    // checked shells even when only report notes/run changed.
    LaunchedEffect(shown, actor, library, plan?.basis) {
        if (!shown) return@LaunchedEffect
        val shownGroups = plan?.groups.orEmpty()
        shownGroups.flatMap { it.galaxyIds }.toSet().forEach { source ->
            launch {
                GalaxyReviews(context, actor, library, source).updates.drop(1).collect {
                    evidenceEpoch++
                    val affected = shownGroups.filter { source in it.galaxyIds }.mapTo(hashSetOf()) { it.id }
                    if (checked.keys.any(affected::contains) || selected.any(affected::contains)) {
                        checked = checked - affected
                        selected = selected - affected
                        confirmation = null
                        status = "复核报告有变化，请重新核对受影响的候选。"
                    }
                }
            }
        }
    }
    fun scan(continueWhenEmpty: Boolean) {
        if (busy || !canProceed) return
        busy = true; status = ""; checked = emptyMap(); selected = emptySet(); confirmation = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { planner.scan() }
                plan = result
                if (result.incompleteGalaxies > 0) status = "仍有 ${result.incompleteGalaxies} 个星系未完成全量复核。可继续等待，或明确选择独立更新决策。"
                else if (!result.valid || result.unavailableReports > 0) status = "有复核报告未能完整核对，没有自动统合。可保留原条并单独更新决策。"
                if (continueWhenEmpty && canProceedWithoutCrossCandidates(result) && canProceed && stillSameScope()) {
                    shown = false
                    decide()
                } else shown = true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { plan = null; shown = true; status = "本机候选扫描未完成，没有修改记忆。" }
            finally { busy = false }
        }
    }
    fun inspectGroups(groupIds: Set<String>) {
        val current = plan ?: return
        if (busy || !canProceed || groupIds.isEmpty()) return
        busy = true; status = ""
        val requestedEpoch = evidenceEpoch
        scope.launch {
            try {
                val verified = withContext(Dispatchers.IO) { planner.verify(current, groupIds) }
                if (!canProceed || !stillSameScope() || requestedEpoch != evidenceEpoch) {
                    checked = checked - groupIds; selected = selected - groupIds
                    status = "候选已变化，未展示旧原话。请重新核对。"
                } else {
                    val rows = verified?.groups.orEmpty().associate { group ->
                        group.id to group.memberIds.map { verified!!.rows.getValue(it) }
                    }
                    checked = (checked - groupIds) + rows
                    selected = selected - (groupIds - rows.keys)
                    if (rows.size != groupIds.size) status = "已核对 ${rows.size} 组 · ${groupIds.size - rows.size} 组已变化，未展示。"
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { checked = checked - groupIds; selected = selected - groupIds; status = "候选原话暂不可核对。" }
            finally { busy = false }
        }
    }
    fun inspect(groupId: String) = inspectGroups(setOf(groupId))
    fun openCheckedAtom(groupId: String, atomId: String) {
        val current = plan ?: return
        if (busy || !canProceed) return
        busy = true
        val requestedEpoch = evidenceEpoch
        scope.launch {
            try {
                val live = withContext(Dispatchers.IO) { planner.verify(current, setOf(groupId)) }
                if (live != null && atomId in live.memberIds && canProceed && stillSameScope() && requestedEpoch == evidenceEpoch) {
                    shown = false; checked = emptyMap(); selected = emptySet(); openAtom(atomId)
                } else status = "原子来源已变化，未打开旧证据。"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "无法核对原子来源。" }
            finally { busy = false }
        }
    }
    fun retainSelected() {
        val current = plan ?: return
        val groups = selected.toSet()
        if (busy || groups.isEmpty() || !canProceed || !stillSameScope()) return
        busy = true
        scope.launch {
            try {
                val retained = withContext(Dispatchers.IO) { service.retain(library, actor, current, groups) }
                checked = emptyMap(); selected = emptySet()
                plan = withContext(Dispatchers.IO) { planner.scan() }
                status = if (retained > 0) "已保留 $retained 组原条，继续显示未处理候选。"
                    else "候选已变化，请重新核对。"
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "保留未确认，未改动记忆。请重新扫描。" }
            finally { busy = false }
        }
    }
    if (shown) CrossGalaxyCandidateDialog(plan, checked, selected, busy, canProceed, status,
        inspect = ::inspect, choose = { groupId, chosen ->
            selected = if (chosen) selected + groupId else selected - groupId
        }, openAtom = ::openCheckedAtom, rescan = { scan(false) }, apply = { confirmation = plan?.groups.orEmpty().filter { !it.hintOnly && it.id in selected }.mapTo(linkedSetOf()) { it.id } },
        proceed = { if (stillSameScope() && canProceed) { shown = false; checked = emptyMap(); selected = emptySet(); decide() } },
        dismiss = { shown = false; checked = emptyMap(); selected = emptySet() }, retain = ::retainSelected,
        inspectPage = { inspectGroups(plan?.groups.orEmpty().mapTo(linkedSetOf()) { it.id }) })
    confirmation?.let { groups ->
        SoftwareAlertDialog(onDismissRequest = { confirmation = null }, title = { Text("确认跨系统合 ${groups.size} 组？") },
            text = { Text("仅核验你勾选的组，本机再次判断原话、说话人、授权和归属；重复事实会合为一条；同主题并列保留两条完整正文与来源。仅相关的线索不写入，不调用模型。原星系归属保留，全家唯一原子数减少，不代表每个星系都减少；独立、待核与受保护的记忆不会为凑数量而删减。") },
            confirmButton = { TextButton(onClick = {
                val current = plan ?: return@TextButton
                confirmation = null; busy = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) { service.apply(library, actor, current, groups) }
                        status = "已统合 ${result.applied} 组 · ${result.skipped} 组未执行；可在统合记录中撤回。"
                        checked = emptyMap(); selected = emptySet()
                        try { refreshHistory() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                        plan = withContext(Dispatchers.IO) { planner.scan() }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { checked = emptyMap(); selected = emptySet(); status = "统合未完全确认，请先查看统合记录，勿重复提交。" }
                    finally { busy = false }
                }
            }, enabled = !busy && canProceed && groups.isNotEmpty() && groups.all(checked::containsKey)) { Text("确认统合") } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("保留原条") } })
    }
    if (historyOpen) SoftwareAlertDialog(onDismissRequest = { if (!busy) historyOpen = false }, title = { Text("跨系统合记录") },
        text = { Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
            if (history.isEmpty()) Text("没有已核实的本机统合记录。")
            history.forEach { record -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${record.memberCount} 颗原子 · ${if (record.undone) "已撤回" else "已统合"}")
                    Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(record.occurredAt)), style = MaterialTheme.typography.labelSmall)
                }
                if (!record.undone) TextButton(onClick = { undoId = record.id }, enabled = !busy) { Text("撤回") }
            } }
            if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
        } }, confirmButton = { TextButton(onClick = { historyOpen = false }, enabled = !busy) { Text("关闭") } })
    undoId?.let { receipt ->
        SoftwareAlertDialog(onDismissRequest = { undoId = null }, title = { Text("撤回这组统合？") },
            text = { Text("仅恢复该回执记录的原子与归属。若来源、权限或记忆已变化，将保持现状并提示。") },
            confirmButton = { TextButton(onClick = {
                undoId = null; busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { service.undo(library, actor, receipt) }
                        refreshHistory(); status = "已撤回这一组统合。"
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { status = "当前无法安全撤回，未确认改动，请核对记录。" }
                    finally { busy = false }
                }
            }, enabled = !busy) { Text("确认撤回") } }, dismissButton = { TextButton(onClick = { undoId = null }) { Text("取消") } })
    }
    return CrossGalaxyDecisionAction(busy, { scan(true) }, history.isNotEmpty(), {
        if (!busy) { status = ""; historyOpen = true; scope.launch {
            try { refreshHistory() } catch (e: CancellationException) { throw e } catch (_: Exception) { status = "读取统合记录失败。" }
        } }
    })
}

/** Stateless candidate modal: tests can exercise choice semantics without any network,
 * grant, repository, or model provider. Production supplies only freshly verified rows. */
@Composable
internal fun CrossGalaxyCandidateDialog(plan: CrossGalaxyDecisionPlan?, checked: Map<String, List<MemoryAtom>>,
    selected: Set<String>, busy: Boolean, enabled: Boolean, status: String, inspect: (String) -> Unit,
    choose: (String, Boolean) -> Unit, openAtom: (String, String) -> Unit, rescan: () -> Unit,
    apply: () -> Unit, proceed: () -> Unit, dismiss: () -> Unit, retain: () -> Unit = {}, inspectPage: (() -> Unit)? = null) {
    SoftwareAlertDialog(
        onDismissRequest = { if (!busy) dismiss() }, title = { Text("跨星系候选") },
        text = { Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("只核对已经完成的单星系全量复核。扫描与候选核对只在本机进行，不调用模型、不改记忆。",
                style = MaterialTheme.typography.bodySmall)
            plan?.let { report ->
                Text("${report.completedGalaxies} 个已完成星系 · ${report.eligibleAtoms} 颗可核对原子 · ${report.groups.size} 组候选")
                if (report.incompleteGalaxies > 0) Text("${report.incompleteGalaxies} 个未完成全量复核；可等待，不会自动发起总决策。")
                if (report.excludedAtoms > 0 || report.retainedPairs > 0)
                    Text("保留原条：${report.excludedAtoms} 颗不满足严格处置条件 · ${report.retainedPairs} 组已选择分别保留",
                        style = MaterialTheme.typography.bodySmall)
                if (report.groups.isEmpty()) Text(if (report.candidatePairs > 0) "线索不足以形成安全候选组，保留原条。" else "没有可单独确认的跨系组，保留原条。")
                if (report.groups.size > 1 && inspectPage != null)
                    TextButton(onClick = inspectPage, enabled = !busy && enabled) { Text("核对本页（不勾选）") }
                report.groups.forEach { group ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = group.id in selected,
                            enabled = !busy && group.id in checked && enabled,
                            onCheckedChange = { chosen -> choose(group.id, chosen) },
                            modifier = Modifier.testTag("memory.crossGalaxy.check/${group.id}"))
                        Column(Modifier.weight(1f)) {
                            Text((if (group.hintOnly) "相关线索 · " else if (group.complementary) "同主题并列 · " else "重复事实 · ") + group.label, style = MaterialTheme.typography.titleSmall)
                            Text("${group.memberCount} 颗 · ${group.galaxyIds.size} 个星系", style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(onClick = { inspect(group.id) }, enabled = !busy && enabled,
                            modifier = Modifier.testTag("memory.crossGalaxy.inspect/${group.id}")) { Text("核对") }
                    }
                    if (group.hintOnly && group.id in checked) Text("两条释义可能相关；可看原话或保留这组，不会自动统合。", style = MaterialTheme.typography.bodySmall)
                    if (group.complementary && group.id in checked) Text("确认后，两条完整事实并列保留；保留各自来源和原星系。", style = MaterialTheme.typography.bodySmall)
                    checked[group.id]?.forEachIndexed { n, atom ->
                        Column(Modifier.fillMaxWidth()) {
                            Text("${n + 1}. ${atom.statement}", style = MaterialTheme.typography.bodyMedium)
                            atom.sourceExcerpt?.takeIf(String::isNotBlank)?.let { quote ->
                                Text(quote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { openAtom(group.id, atom.id) }, enabled = !busy && enabled) { Text("原子档案") }
                        }
                    }
                }
            }
            if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = rescan, enabled = !busy && enabled) { Text("重新扫描") }
            val writable = plan?.groups.orEmpty().filter { !it.hintOnly && it.id in selected }
            if (writable.isNotEmpty()) TextButton(onClick = apply,
                enabled = !busy && enabled && writable.all { it.id in checked }, modifier = Modifier.testTag("memory.crossGalaxy.apply")) {
                Text("仅统合已核对的 ${writable.size} 组 · 本机不调用模型")
            }
            if (selected.isNotEmpty()) TextButton(onClick = retain,
                enabled = !busy && enabled && selected.all(checked::containsKey)) { Text("保留所选，扫描下一组") }
            Text("继续更新决策将按原流程使用已配置模型，可能产生费用。", style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { TextButton(onClick = proceed, enabled = !busy && enabled,
            modifier = Modifier.testTag("memory.crossGalaxy.keepAndDecide")) { Text("保留原条并更新决策") } },
        dismissButton = { TextButton(onClick = dismiss, enabled = !busy) { Text("取消") } })
}
