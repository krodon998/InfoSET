package me.rerere.rikkahub.ui.pages.assistant.detail

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.vector.ImageVector
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.hugeicons.stroke.FolderLinks
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.Connect
import me.rerere.hugeicons.stroke.Favourite
import me.rerere.rikkahub.ui.pages.chat.WindowAction
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import me.rerere.rikkahub.ui.pages.software.localPageTravel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.MemoryAtomEditDraft
import me.rerere.rikkahub.data.memory.MemoryAtomEditResult
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.GalaxyRemovalService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.ai.MemoryConsolidationStatus
import me.rerere.rikkahub.data.ai.MemoryWorkLane
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
import me.rerere.rikkahub.ui.components.ui.SetGlassAction
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.hugeicons.stroke.View
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Clock01
import me.rerere.hugeicons.stroke.InformationCircle
import me.rerere.rikkahub.data.repository.AtomMergeService
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.DADDY_ACTOR_ID
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.groupSynthesisText
import me.rerere.rikkahub.data.repository.extractiveSynthesisVerified
import me.rerere.rikkahub.data.repository.AuthorizedReviewCandidates
import me.rerere.rikkahub.data.repository.authorizedFullReviewCandidates
import me.rerere.rikkahub.data.repository.ReviewClaimAttribution
import me.rerere.rikkahub.data.repository.sameVerifiedAuthor
import me.rerere.rikkahub.data.repository.reviewAtomEdit
import me.rerere.rikkahub.data.repository.reviewCompoundEdit
import me.rerere.rikkahub.data.repository.isCompoundEdit
import me.rerere.rikkahub.data.repository.recordReviewCompound
import me.rerere.rikkahub.data.repository.note
import me.rerere.rikkahub.data.repository.reviewAtomEditProof
import me.rerere.rikkahub.data.repository.recordReviewAtomEdit
import me.rerere.rikkahub.data.repository.undoReviewedAtomEdit
import me.rerere.rikkahub.data.repository.afterOwnMutation
import me.rerere.rikkahub.data.repository.afterSynthesis
import me.rerere.rikkahub.data.repository.StarReview
import me.rerere.rikkahub.data.repository.GalaxyReviews
import me.rerere.rikkahub.data.repository.commitVerifiedSplit
import me.rerere.rikkahub.data.repository.recordVerifiedSplit
import me.rerere.rikkahub.data.repository.ReviewedSplitReceipt
import me.rerere.rikkahub.data.repository.reviewHistoryProofs
import me.rerere.rikkahub.data.repository.bindHistoryProofs
import me.rerere.rikkahub.data.repository.undoReviewedMergeOrMove
import me.rerere.rikkahub.data.repository.ReviewHistoryUndoUnavailable
import me.rerere.rikkahub.data.repository.ReviewChange
import me.rerere.rikkahub.data.repository.ReviewProgress
import me.rerere.rikkahub.data.repository.deletePendingMemory
import me.rerere.rikkahub.data.repository.allowsLocalPendingAction
import me.rerere.rikkahub.data.repository.reviewable
import me.rerere.rikkahub.data.repository.reviewText
import me.rerere.rikkahub.data.repository.restore
import androidx.compose.ui.platform.LocalContext
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import org.koin.compose.koinInject

@Composable
private fun MemoryTile(title: String, detail: String, selected: Boolean, tag: String,
    click: () -> Unit, hold: () -> Unit, ledger: (() -> Unit)? = null) {
    val p = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    val ink = if (selected) p.primary else p.onSurfaceVariant
    Row(Modifier.fillMaxWidth().testTag(tag).semantics { this.selected = selected }.clip(shape)
        .background(Brush.linearGradient(listOf(
            if (selected) p.primaryContainer else p.surfaceContainerHigh, p.surfaceContainer)))
        .border(1.dp, ink.copy(alpha = if (selected) .54f else .14f), shape)
        .combinedClickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
            indication = me.rerere.rikkahub.ui.pages.software.visual.GlassPress(
                me.rerere.rikkahub.ui.pages.software.systemReducedMotion(), ink),
            onClick = click,
            onLongClickLabel = if (tag.startsWith("memory.atom.")) "选择原子" else "管理星系",
            onLongClick = hold,
        )
        .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(18.dp).border(1.dp, ink, CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Icon(HugeIcons.Tick01, "已选中", Modifier.size(16.dp), tint = ink)
            else Box(Modifier.size(5.dp).background(ink, CircleShape))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = p.onSurface,
                maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.labelSmall, color = ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (ledger != null) IconButton(onClick = ledger) {
            Icon(HugeIcons.View, "查看$title 的星系账本", tint = ink, modifier = Modifier.size(20.dp))
        }
    }
}

// The list only needs counters and the checkpoint tag, never the whole decrypted review.
internal data class ReviewReport(
    val tag: String, val label: String, val summary: String, val pending: Int,
    val done: Boolean, val paused: Boolean, val failed: Boolean,
    val incomplete: Boolean = false,
    val stale: Int = 0, val waiting: Int = 0,
)

private fun GalaxyReviews.report(p: ReviewProgress) = ReviewReport(
    tag(p), p.label, p.summary, p.notes.size, p.done, p.paused, p.failure.isNotBlank(),
    incomplete = p.outputDeferredIds.isNotEmpty() || p.historyInvalidatedIds.isNotEmpty(),
)

internal enum class ReviewQueue { CHECKING, MISSING, WAITING, RETRYING, RUNNING }

internal data class ReviewSignal(val title: String, val active: Boolean = false, val checking: Boolean = false)

internal fun ReviewReport.signal(phase: String?, queue: ReviewQueue): ReviewSignal = when {
    done -> ReviewSignal(label)
    paused -> ReviewSignal(if (failed) "$label · 可重试" else label)
    !phase.isNullOrBlank() -> ReviewSignal("$label · $phase", active = true)
    queue == ReviewQueue.RUNNING -> ReviewSignal("$label · 运行中", active = true)
    queue == ReviewQueue.RETRYING -> ReviewSignal("$label · 等待自动重试", active = true)
    queue == ReviewQueue.WAITING -> ReviewSignal("$label · 排队中", active = true)
    queue == ReviewQueue.CHECKING -> ReviewSignal("$label · 核对进度中", checking = true)
    else -> ReviewSignal("$label · 已中断，可继续")
}

@Composable
private fun reviewSignal(session: GalaxyReviews, report: ReviewReport): ReviewSignal {
    if (report.done || report.paused) return report.signal(null, ReviewQueue.MISSING)
    val app = LocalContext.current.applicationContext
    val activity = GalaxyReviews.activity.collectAsState()
    val phase by remember(report.tag) { derivedStateOf { activity.value[report.tag] } }
    // A finished predecessor and its queued successor can coexist. Match the exact checkpoint.
    val jobs by remember(session) {
        WorkManager.getInstance(app).getWorkInfosByTagFlow(session.name)
            .map { rows -> rows.filterNot { it.state.isFinished } }.distinctUntilChanged()
    }.collectAsState(initial = null)
    val current = jobs?.filter { session.matches(report.tag, it) }
    return report.signal(phase, when {
        current == null -> ReviewQueue.CHECKING
        // The checkpoint is saved just before the successor is enqueued. A matching job or
        // phase cancels this one-shot grace period, without polling or restarting the task.
        current.isEmpty() && phase.isNullOrBlank() -> key(report.tag) {
            produceState(ReviewQueue.CHECKING) {
                delay(1_000)
                value = ReviewQueue.MISSING
            }.value
        }
        current.any { it.state == WorkInfo.State.RUNNING } -> ReviewQueue.RUNNING
        current.any { it.runAttemptCount > 0 } -> ReviewQueue.RETRYING
        else -> ReviewQueue.WAITING
    })
}

@Composable
private fun reviewReport(session: GalaxyReviews, recover: Boolean = true, resolveCandidates: Boolean = false): ReviewReport? {
    val db = koinInject<AppDatabase>()
    val atoms = koinInject<AtomicMemoryRepository>()
    val store = koinInject<SettingsStore>()
    val archive = koinInject<me.rerere.rikkahub.data.repository.ConversationRepository>()
    val galaxies = koinInject<MemoryGalaxyRepository>()
    val report by produceState<ReviewReport?>(null, session, resolveCandidates) {
        var opening = true
        val updates = if (!resolveCandidates) session.updates else session.updates.combine(
            db.invalidationTracker.createFlow("memory_atom", "object_reference_edge", "memory_galaxy", "memory_galaxy_membership",
                "message_node", "ConversationEntity", "actor_capability_grant").combine(store.settingsFlow) { _, _ -> Unit }
        ) { version, _ -> version }
        updates.collect {
            try {
                val snapshot = withContext(Dispatchers.IO) { session.read() }
                value = snapshot?.let { p ->
                    if (!resolveCandidates || p.notes.isEmpty()) session.report(p)
                    else withContext(Dispatchers.IO) {
                        val catalog = galaxies.observeAll(session.library).first().associateBy { it.id }
                        val authorized = if (p.fullReview) authorizedFullReviewCandidates(
                            session, p, session.library, session.actor, store, db, atoms, archive) else null
                        val ids = p.notes.flatMapTo(hashSetOf()) { it.allIds }
                        val byId = (authorized?.rows ?: atoms.visibleAtomsById(session.library, ids)).associateBy { it.id }
                        val valid = p.notes.filter { !p.fullReview || it.id in requireNotNull(authorized).noteIds }
                            .filter { it.restore(byId, catalog) != null }
                        val pending = valid.count { p.allowsLocalPendingAction(it.allIds.toSet()) }
                        session.report(p).copy(pending = pending, stale = p.notes.size - valid.size, waiting = valid.size - pending)
                    }
                }
                if (recover && opening && snapshot != null && !snapshot.done && !snapshot.paused) {
                    withContext(Dispatchers.IO) { session.recoverIfIdle(snapshot) }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Keep the last readable report and the manual resume action. */ }
            finally { opening = false }
        }
    }
    return report
}

/** Observation from the sky must never enqueue work (including automatic recovery). */
@Composable
internal fun skyReview(actor: kotlin.uuid.Uuid, library: String, id: String): ReviewSignal? {
    val app = LocalContext.current.applicationContext
    return key(actor, library, id) {
        val session = remember { GalaxyReviews(app, actor, library, id) }
        val report = reviewReport(session, recover = false)
        if (report == null || report.done) null else reviewSignal(session, report)
    }
}

@Composable
internal fun observedMemoryFile(library: String, path: String): MemoryFile? = key(library, path) {
    val database = koinInject<AppDatabase>()
    remember(database, library, path) {
        database.memoryDao().observeFile(library, path).map { row ->
            row?.let { MemoryFile(it.path, it.content, it.updatedAt) }
        }
    }.collectAsStateWithLifecycle(initialValue = null).value
}

/** Management ledger cards use only current validated facts. The record/lyrics
 * observer still reads the original selection metadata and verifies it separately. */
@Composable
internal fun observedVerifiedMemoryFile(library: String, path: String): MemoryFile? = key(library, path) {
    val context = LocalContext.current.applicationContext
    val db = koinInject<AppDatabase>()
    val repository = koinInject<AtomicMemoryRepository>()
    val settings = koinInject<SettingsStore>()
    val archive = koinInject<me.rerere.rikkahub.data.repository.ConversationRepository>()
    remember(db, repository, settings, archive, library, path, context) {
        val owners = settings.settingsFlow.map { state ->
            if (state.init) emptyList() else state.assistants.filter { it.memoryId == library }.map { it.id }
        }.distinctUntilChanged()
        kotlinx.coroutines.flow.combine(owners, db.invalidationTracker.createFlow(
            "memory_file", "memory_atom", "memory_galaxy", "memory_galaxy_membership", "object_reference_edge",
            "ConversationEntity"
        )) { ids, _ -> ids }.map { ids ->
            if (ids.isEmpty()) return@map null
            val archived = ids.flatMap { id -> archive.observeBranchMetadata(id).first().mapNotNull { row ->
                row.join?.archiveId?.toString()
            } }.toSet()
            db.withTransaction {
                val row = db.memoryDao().getFile(library, path) ?: return@withTransaction null
                val file = MemoryFile(row.path, row.content, row.updatedAt)
                val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archived)
                val scopedGalaxy = path.startsWith(me.rerere.rikkahub.data.ai.GALAXY_LEDGER_DIR)
                val groups = db.memoryGalaxyDao().getGalaxies(library).filter {
                    it.status == "ACTIVE" && !guard.sensitive(it.name) &&
                        (!scopedGalaxy || galaxyLedgerPath(it.id) == path)
                }
                val members = groups.flatMap { db.memoryGalaxyDao().getMembershipsForGalaxy(it.id) }.mapTo(hashSetOf()) { it.atomId }
                val total = if (path != me.rerere.rikkahub.data.ai.MEMORY_DECISION_PATH) null else
                    db.memoryDao().getFile(library, me.rerere.rikkahub.data.ai.MEMORY_TOTAL_PATH)?.let {
                        MemoryFile(it.path, it.content, it.updatedAt)
                    }
                me.rerere.rikkahub.data.ai.verifiedLedgerPresentation(file, library, repository, guard,
                    members, includeCanonical = !scopedGalaxy, total = total, context = context,
                    actor = settings.awaitLoaded().let { state ->
                        state.assistants.firstOrNull { it.id == state.assistantId && it.memoryId == library }
                            ?: state.assistants.singleOrNull { it.memoryId == library && it.enableMemory && !it.isSecretary }
                    })
            }
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = null).value
}

/** One Room projection for both list and detail. Null means loading; an absent row after emission is zero. */
@Composable
private fun currentGalaxySizes(db: AppDatabase, library: String): Map<String, Int>? = key(db, library) {
    remember(db, library) {
        db.memoryGalaxyDao().observeVisibleMembershipCounts(library).map { counts ->
            counts.associate { it.galaxyId to it.atomCount }
        }
    }.collectAsStateWithLifecycle(initialValue = null).value
}

/**
 * The workbench's actual galaxy list row, shared by the seven-galaxy route
 * and its layout journey. Progress never competes with the name for width.
 */
@Composable
internal fun GalaxyWorkspaceRow(
    name: String,
    countLabel: String,
    detail: String,
    tag: String,
    onOpen: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale
    Column(
        Modifier.fillMaxWidth()
            .testTag(tag)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onOpen, onLongClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val availableWidth = maxWidth
            // At accessibility font scales or on a narrow pane, the count may
            // flow beneath the name rather than squash either into a sliver.
            if (availableWidth < 220.dp * fontScale) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, Modifier.testTag("$tag/name"), style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                    Text(countLabel, Modifier.testTag("$tag/count"),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(name, Modifier.weight(1f).alignByBaseline().testTag("$tag/name"),
                        style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
                    // Preserve at least half the usable row for an arbitrary
                    // galaxy name, even with a very large membership count.
                    Text(countLabel, Modifier.widthIn(max = availableWidth * .45f).alignByBaseline().testTag("$tag/count"),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
            }
        }
        Text(detail, Modifier.fillMaxWidth().testTag("$tag/status"),
            style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}

/** The same Room/authorized candidate projection drives real galaxy list rows and details. */
@Composable
internal fun ObservedGalaxyWorkspaceRow(assistant: Assistant, library: String, galaxy: MemoryGalaxy,
    visibleCount: Int?, open: (String, String) -> Unit) {
    val app = LocalContext.current.applicationContext
    key(assistant.id, library, galaxy.id) {
        val session = remember { GalaxyReviews(app, assistant.id, library, galaxy.id) }
        val report = reviewReport(session, resolveCandidates = true)
        val signal = report?.let { reviewSignal(session, it) }
        val detail = when {
            report == null -> "未整理"
            !report.done && !report.paused -> signal?.title ?: report.label
            report.pending > 0 -> "待审 ${report.pending}"
            report.stale > 0 -> "待复核 ${report.stale}"
            report.waiting > 0 -> "等待核对 ${report.waiting}"
            report.done && report.incomplete -> report.label
            report.failed -> "可重试"
            report.done -> "上轮完成"
            report.paused -> "已暂停"
            else -> report.label
        }
        GalaxyWorkspaceRow(name = galaxy.name,
            countLabel = visibleCount?.let { "当前 $it 颗星" } ?: "读取星数",
            detail = detail, tag = "memory.galaxy.workspace.row/${galaxy.id}",
            onOpen = { open(galaxy.id, "review") })
    }
}

@Composable
internal fun GalaxyWorkspace(header: ArchiveActions, library: String, rows: List<MemoryGalaxy>, assistant: Assistant,
    running: Boolean = false, open: (String, String) -> Unit) {
    val service = koinInject<MemoryGalaxyService>()
    val deletion = koinInject<GalaxyRemovalService>()
    val scope = rememberCoroutineScope()
    val active = rows.filter { it.status == "ACTIVE" }
    var create by remember(library) { mutableStateOf(false) }
    var showRemoved by remember(library) { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    ArchiveBindings(header, !busy, { showRemoved = true }, { input = ""; create = true })
    MemoryNotice(note) { note = "" }
    val db = koinInject<AppDatabase>()
    val visibleCounts = currentGalaxySizes(db, library)
    active.forEach { galaxy ->
        ObservedGalaxyWorkspaceRow(assistant, library, galaxy, visibleCounts?.let { it[galaxy.id] ?: 0 }, open)
    }
    if (active.isEmpty()) Text("暂无星系")
    if (create) SoftwareAlertDialog(
        onDismissRequest = { if (!busy) create = false },
        title = { Text("新建星系") },
        text = { OutlinedTextField(input, { input = it }, singleLine = true, label = { Text("名称") }) },
        confirmButton = { TextButton(onClick = {
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { service.create(library, UniverseActor.User, input.trim()) }
                    create = false
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { note = "未保存，请核对名称。" }
                finally { busy = false }
            }
        }, enabled = !busy && input.isNotBlank() && active.none { it.name.equals(input.trim(), true) }) { Text("新建") } },
        dismissButton = { TextButton({ create = false }, enabled = !busy) { Text("取消") } })
    if (showRemoved) {
        val receipts by remember(deletion, library) { deletion.removed(library) }.collectAsStateWithLifecycle(initialValue = emptyList())
        var selected by remember { mutableStateOf(emptySet<String>()) }
        var confirmFinal by remember { mutableStateOf(false) }
        val chosen = receipts.filter { it.id in selected }
        SoftwareAlertDialog(
            onDismissRequest = { if (!busy) showRemoved = false },
            title = { Text(if (confirmFinal) "永久删除所选星系？" else "最近删除") },
            text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (confirmFinal) Text("永久删除后不能从这里恢复，聊天原文不受影响。")
                else {
                    TextButton({ selected = if (chosen.size == receipts.size) emptySet() else receipts.mapTo(hashSetOf()) { it.id } }) {
                        Text(if (chosen.size == receipts.size) "取消全选" else "全选")
                    }
                    receipts.forEach { receipt ->
                        Row(Modifier.fillMaxWidth().combinedClickable(onClick = {
                            selected = if (receipt.id in selected) selected - receipt.id else selected + receipt.id
                        }).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(receipt.id in selected, onCheckedChange = null)
                            Column { Text(receipt.galaxyName); Text("删除 ${receipt.deletedCount} · 保留 ${receipt.protectedCount} · 解散 ${receipt.dissolvedCount}", style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                    if (receipts.isEmpty()) Text("暂无记录")
                    TextButton({ confirmFinal = true }, enabled = chosen.isNotEmpty() && !busy) { Text("永久删除") }
                }
            } },
            confirmButton = { TextButton(onClick = {
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            chosen.forEach { if (confirmFinal) deletion.finalize(library, it.id, assistant.id.toString()) else deletion.restore(library, it.id, assistant.id.toString()) }
                        }
                        selected = emptySet(); confirmFinal = false
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { note = "操作未完成，请核对是否已有变化。" }
                    finally { busy = false }
                }
            }, enabled = !busy && chosen.isNotEmpty()) { Text(if (confirmFinal) "确认永久删除" else "恢复") } },
            dismissButton = { TextButton({ if (confirmFinal) confirmFinal = false else showRemoved = false }, enabled = !busy) { Text("取消") } })
    }
}

/** Importance and selection for a ledger are separate facts. Never pin merely to mark important. */
internal fun workspaceAtomImportant(atom: MemoryAtom): Boolean = (atom.importance ?: 0.0) >= .7

internal fun workspaceAtomImportanceDraft(atom: MemoryAtom, important: Boolean): MemoryAtomEditDraft =
    MemoryAtomEditDraft.from(atom).copy(importance = if (important) maxOf(atom.importance ?: 0.0, .7) else null)

internal fun workspaceAtomMembershipNames(atomId: String, galaxies: List<MemoryGalaxy>,
    memberships: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity>): List<String> {
    val active = galaxies.filter { it.status == "ACTIVE" && atomId in it.atomIds }
    val anchor = memberships.firstOrNull { it.atomId == atomId && it.role == "ANCHOR" &&
        active.any { galaxy -> galaxy.id == it.galaxyId } }?.galaxyId
    return active.sortedByDescending { it.id == anchor }.map { it.name }
}

internal fun filterWorkspaceAtoms(rows: List<MemoryAtom>, galaxies: List<MemoryGalaxy>, filter: String,
    duplicates: Boolean): List<MemoryAtom> {
    val active = galaxies.filter { it.status == "ACTIVE" }
    val assigned = active.flatMapTo(hashSetOf()) { it.atomIds }
    val ids = active.find { it.id == filter }?.atomIds.orEmpty()
    val matches = rows.filter {
        when (filter) {
            "all" -> true
            "drifting" -> it.id !in assigned
            "placed" -> it.id in assigned
            "important" -> workspaceAtomImportant(it)
            else -> it.id in ids
        }
    }
    if (!duplicates) return matches
    return matches.groupBy { it.statement.trim().lowercase().replace(Regex("\\s+"), " ") }
        .values.filter { it.size > 1 }.flatten()
}

@Composable
internal fun AtomWorkspace(header: ArchiveActions, library: String, atoms: List<MemoryAtom>, galaxies: List<MemoryGalaxy>,
    source: String?, initial: String?, enabled: Boolean, running: Boolean,
    ownerId: String, consolidation: MemoryConsolidationStatus, classify: (Set<String>) -> Unit, openAtom: ((String) -> Unit)? = null, onDecide: () -> Unit) {
    val db = koinInject<AppDatabase>()
    val edit = koinInject<MemoryAtomEditService>()
    val repository = koinInject<AtomicMemoryRepository>()
    val merge = koinInject<AtomMergeService>()
    val service = koinInject<MemoryGalaxyService>()
    val scope = rememberCoroutineScope()
    var filter by remember(library, initial) { mutableStateOf(initial ?: "all") }
    val query = header.searchQuery
    var duplicates by remember(library) { mutableStateOf(false) }
    var selected by remember(library, filter, query, duplicates) { mutableStateOf(emptySet<String>()) }
    var count by remember(filter, query, duplicates) { mutableIntStateOf(12) }
    var action by remember(library) { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<MemoryGalaxy?>(null) }
    var selection by remember(library) { mutableStateOf(emptyList<MemoryAtom>()) }
    var showRemoved by remember(library, ownerId) { mutableStateOf(false) }
    val rows = remember(atoms, galaxies, filter, query, source, duplicates) {
        filterWorkspaceAtoms(editableAtoms(atoms, query, source, includeLedger = true, explicitTagSearchOnly = true), galaxies, filter, duplicates)
    }
    val membershipRows by remember(db, library) { db.memoryGalaxyDao().observeMemberships(library) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val picked = rows.filter { it.id in selected }
    val ledgerPicked = picked.any { it.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE }
    val choices = listOf("all" to "全部", "placed" to "已分类", "drifting" to "漂流星", "important" to "重要") +
        galaxies.filter { it.status == "ACTIVE" }.map { it.id to it.name }
    fun start(op: String, items: List<MemoryAtom> = picked) {
        if (items.isEmpty()) return
        selection = items
        target = null
        input = when (op) {
            "合并" -> items.map { it.statement }.distinct().joinToString("；")
            "标签" -> items.singleOrNull()?.tags.orEmpty().joinToString("，")
            else -> ""
        }
        note = ""
        action = op
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            var open by remember { mutableStateOf(false) }
            TextButton({ open = true }) { Text((choices.find { it.first == filter }?.second ?: "选择星系") + " ▾",
                maxLines = 1, overflow = TextOverflow.Ellipsis) }
            DropdownMenu(open, { open = false }) {
                choices.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) },
                    onClick = { filter = id; open = false }, modifier = Modifier.testTag("memory.atom.filter.$id")) }
            }
        }

        if (picked.isEmpty()) TextButton({ selected = rows.mapTo(hashSetOf()) { it.id } },
            enabled = rows.isNotEmpty() && !busy, modifier = Modifier.testTag("memory.atom.select-all")) { Text("全选") }
    }
    // The same selection lifecycle and floating control surface as All Windows.
    val allSelected = rows.isNotEmpty() && picked.size == rows.size
    val toggleAll by rememberUpdatedState<() -> Unit>({ selected = if (allSelected) emptySet() else rows.mapTo(hashSetOf()) { it.id } })
    val clearSelection by rememberUpdatedState<() -> Unit>({ selected = emptySet() })
    val selectionControls by rememberUpdatedState<@Composable () -> Unit>({
        // The existing shared glass capsule wraps its own children if the
        // pane is too narrow: no hidden horizontally scrolling actions.
        listOf(
            "归属" to HugeIcons.FolderLinks,
            "归类" to HugeIcons.Folder01,
            "合并" to HugeIcons.Connect,
            "重要" to HugeIcons.Favourite,
            "删除" to HugeIcons.Delete01,
        ).forEach { (op, icon) ->
            WindowAction(op, icon, enabled = !busy && when (op) {
                "合并" -> picked.size > 1 && !ledgerPicked
                "删除" -> !ledgerPicked
                "归类" -> enabled && !running
                "归属" -> galaxies.isNotEmpty()
                else -> true
            }, destructive = op == "删除", modifier = Modifier.testTag("memory.atom.action.$op")) {
                start(op)
            }
        }
    })
    SideEffect {
        header.selectedCount = picked.size
        header.allSelected = allSelected
    }
    DisposableEffect(header) {
        header.onToggleAll = { toggleAll() }
        header.onCancelSelection = { clearSelection() }
        header.selectionActions = { selectionControls() }
        onDispose {
            header.selectedCount = 0
            header.allSelected = false
            header.onToggleAll = null
            header.onCancelSelection = null
            header.selectionActions = null
        }
    }
    BackHandler(enabled = picked.isNotEmpty() && action.isEmpty() && !busy) { clearSelection() }
    LaunchedEffect(rows, selected) {
        val actual = selected.intersect(rows.mapTo(hashSetOf()) { it.id })
        if (selected != actual) selected = actual
    }
    if (picked.isNotEmpty() && ledgerPicked) Text("账本星可标记重要和归类。合并或删除原文请到来源账本。", style = MaterialTheme.typography.bodySmall)
    var createManual by remember(library) { mutableStateOf(false) }
    ArchiveBindings(header, enabled && !busy, { showRemoved = true }, { createManual = true })
    if (createManual) {
        var statement by remember(library) { mutableStateOf("") }
        var date by remember(library) { mutableStateOf("") }
        var sourceNote by remember(library) { mutableStateOf("") }
        var home by remember(library) { mutableStateOf<MemoryGalaxy?>(null) }
        var createError by remember(library) { mutableStateOf("") }
        val parsed = remember(date) { if (date.isBlank()) null else runCatching {
            java.time.LocalDate.parse(date.trim()).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull() }
        val invalidDate = date.isNotBlank() && parsed == null
        SoftwareAlertDialog(
            onDismissRequest = { if (!busy) createManual = false },
            title = { Text("手写记忆") },
            text = {
                Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(statement, { statement = it }, label = { Text("记忆正文") }, maxLines = 6,
                        modifier = Modifier.testTag("memory.atom.manual.statement"))
                    OutlinedTextField(date, { date = it }, label = { Text("发生日期（可空）") },
                        supportingText = { Text("YYYY-MM-DD；未知不填，不使用导入日期") }, singleLine = true,
                        isError = invalidDate, modifier = Modifier.testTag("memory.atom.manual.date"))
                    OutlinedTextField(sourceNote, { sourceNote = it }, label = { Text("来源说明（可空）") },
                        maxLines = 4, modifier = Modifier.testTag("memory.atom.manual.source"))
                    Text("归属")
                    FilterChip(home == null, { home = null }, { Text("暂时漂流") })
                    galaxies.filter { it.status == "ACTIVE" }.forEach { galaxy ->
                        FilterChip(home?.id == galaxy.id, { home = galaxy }, { Text(galaxy.name) })
                    }
                    if (createError.isNotBlank()) Text(createError, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = { TextButton(enabled = !busy && statement.isNotBlank() && !invalidDate &&
                statement.trim().length <= 4000 && sourceNote.trim().length <= 4000, onClick = {
                val chosen = home
                busy = true
                scope.launch {
                    try {
                        val created = withContext(Dispatchers.IO) {
                            edit.createManual(library, ownerId, statement, parsed, sourceNote,
                                chosen?.id, chosen?.revision, service)
                        }
                        createManual = false
                        filter = chosen?.id ?: "drifting"
                        header.searchQuery = ""
                        note = "已添加记忆"
                        openAtom?.invoke(created.id)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { createError = "未保存，请核对正文、日期、来源权限与星系最新状态。" }
                    finally { busy = false }
                }
            }, modifier = Modifier.testTag("memory.atom.manual.save")) { Text("保存") } },
            dismissButton = { TextButton({ createManual = false }, enabled = !busy) { Text("取消") } },
        )
    }
    if (showRemoved && enabled) {
        RemovedAtomsDialog(library, ownerId, edit) { showRemoved = false }
    }
    val drift = consolidation.progress(MemoryWorkLane.DRIFT)?.takeIf { it.owner == ownerId }
    val last = consolidation.lastDrift?.takeIf { it.owner == ownerId }
    if (drift != null || last != null) {
        val shown = requireNotNull(drift ?: last)
        MemoryWorkStatusLabel(shown.copy(stopReason = null).label(), ownerId, library, setOfNotNull(drift?.taskKey), active = drift != null)
        if (drift == null) consolidation.lastRun?.takeIf { it.driftOnly }?.let { run ->
            Text("已确认 ${run.reviewedDrifters} 颗 · 实际归类 ${run.placedDrifters} 颗", style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.testTag("memory.drift.confirmed-count"))
        }
        if (drift == null) shown.stopReason?.let { reason ->
            Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("memory.drift.stop-reason"))
        }
    }
    if (drift != null && drift.total > 0)
        LinearProgressIndicator(progress = { drift.completed.toFloat() / drift.total }, modifier = Modifier.fillMaxWidth())
    else if (drift != null || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    MemoryNotice(note) { note = "" }
    if (rows.isEmpty()) Text(if (duplicates) "当前范围没有相同原文" else "当前范围没有可整理的原子")
    rows.take(count).forEach { atom ->
        val memberships = workspaceAtomMembershipNames(atom.id, galaxies, membershipRows)
        MemoryTile(atom.statement, memberships.ifEmpty { listOf("漂流星") }.joinToString(" · "),
            atom.id in selected, "memory.atom." + atom.id, {
                if (selected.isEmpty() && openAtom != null) openAtom(atom.id)
                else selected = if (atom.id in selected) selected - atom.id else selected + atom.id
            }, { selected = if (atom.id in selected) selected - atom.id else selected + atom.id })
    }
    if (rows.size > count) TextButton({ count += 24 }) { Text("显示更多") }

    if (action.isEmpty()) return
    var cap by remember(action) { mutableIntStateOf(80) }
    val group = if (action == "归类") selection.take(cap) else selection
    val clearImportance = group.all(::workspaceAtomImportant)
    val destination = target
    val remove = destination != null && group.all { it.id in destination.atomIds }
    val removesLastHome = remove && group.any { atom ->
        galaxies.none { it.status == "ACTIVE" && it.id != destination?.id && atom.id in it.atomIds }
    }
    SoftwareAlertDialog(
        onDismissRequest = { if (!busy) action = "" },
        title = { Text(action + " · " + group.size + " 颗星", modifier = Modifier.testTag("memory.atom.action.scope")) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (action) {
                    "标签" -> OutlinedTextField(input, { input = it }, label = {
                        Text(if (group.size == 1) "编辑标签，逗号分隔" else "为所选原子追加标签")
                    }, maxLines = 4)
                    "合并" -> {
                        Text("保留第一颗星的身份，合并来源、标签与关联。请核对合并后的原文。")
                        OutlinedTextField(input, { input = it }, maxLines = 8)
                    }
                    "归属" -> {
                        Text("选择一个星系，保留其他归属。")
                        if (removesLastHome) Text("不能移出最后一个星系。请先加入其他星系，或明确解散该星系。",
                            color = MaterialTheme.colorScheme.error)
                        galaxies.filter { it.status == "ACTIVE" }.forEach { g -> FilterChip(g.id == destination?.id,
                            { target = g }, { Text(g.name + " · " + group.count { it.id in g.atomIds }) }) }
                    }
                    "归类" -> {
                        if (selection.size > 16) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            listOf(16, 80, Int.MAX_VALUE).forEach { limit ->
                                FilterChip(cap == limit, { cap = limit }, { Text(if (limit == Int.MAX_VALUE) "全部" else "$limit 颗") },
                                    modifier = Modifier.testTag("memory.drift.scope.$limit"))
                            }
                        }
                        Text("将按所选原子的长度和模型额度分批。确认输出用满时仅自动缩小剩余批次一次；再次中断或其他异常会保留已完成归类并停止。可手动继续，归类不等于合并。")
                    }
                    "删除" -> Text("从记忆库删除所选原子，保留聊天原文。")
                    "重要" -> Text(if (clearImportance) "取消所选原子的重要标记？" else "标记为重要记忆？不会自动将它们设为常驻候选。")
                }
                group.take(4).forEach { Text(it.statement, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall) }
                if (group.size > 4) Text("另有 " + (group.size - 4) + " 条")
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.testTag("memory.atom.confirm-action"), enabled = !busy && when (action) {
                "合并" -> input.isNotBlank()
                "标签" -> group.size == 1 || normalizedAtomTags(input).isNotEmpty()
                "归属" -> destination != null && !removesLastHome
                "归类" -> enabled && !running
                else -> true
            }, onClick = {
                val op = action
                val ids = group.map { it.id }
                val text = input.trim()
                val tags = normalizedAtomTags(text)
                busy = true
                scope.launch {
                    try {
                        if (op == "归类") classify(ids.toSet()) else withContext(Dispatchers.IO) {
                            db.withTransaction {
                                group.forEach { atom ->
                                    check(repository.getAtom(library, atom.id)?.updatedAt == atom.updatedAt)
                                }
                                when (op) {
                                    "合并" -> merge.merge(library, ids.first(), ids.drop(1), text)
                                    "归属" -> {
                                        val g = requireNotNull(destination)
                                        if (remove) service.unassign(library, UniverseActor.User, ids, g.id, g.revision)
                                        else service.assign(library, UniverseActor.User, ids, g.id, expectedRevision = g.revision)
                                    }
                                    else -> group.forEach { atom ->
                                        val result = if (op == "删除") edit.delete(library, atom.id, atom.updatedAt, owner = ownerId)
                                        else {
                                            val draft = MemoryAtomEditDraft.from(atom)
                                            edit.update(library, atom.id, atom.updatedAt, when (op) {
                                                "重要" -> workspaceAtomImportanceDraft(atom, !clearImportance)
                                                else -> draft.copy(tags = if (group.size == 1) tags else (atom.tags + tags).distinct())
                                            })
                                        }
                                        check(result is MemoryAtomEditResult.Success)
                                    }
                                }
                                Unit
                            }
                        }
                        selected = if (op == "归类") selected - ids.toSet() else emptySet()
                        note = if (op == "归类") "已提交所选原子，完成后归属会同步更新" else "已处理 " + ids.size + " 条"
                        action = ""
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { note = "操作未完成，请核对原子范围、关联或最新版本。" }
                    finally { busy = false }
                }
            }) { Text(if (action == "归属" && remove) "移出星系" else "确认" + action) }
        },
        dismissButton = { TextButton({ action = "" }, enabled = !busy) { Text("取消") } },
    )
}

internal enum class GalaxyReviewMode(val label: String, val full: Boolean, val whole: Boolean) {
    INCREMENTAL("增量", false, false),
    FULL_GALAXY("本星系全量", true, false),
    FULL_LIBRARY("整库全量", true, true),
}

// The scheduler's running flag describes the entire library, not this galaxy's
// WorkManager chain. A separate scoped review may be started while it is busy.
internal fun GalaxyReviewMode.canStartWhileLibraryBusy(libraryBusy: Boolean): Boolean =
    !whole || !libraryBusy

internal fun me.rerere.rikkahub.data.repository.ReviewBatchTiming.observedLabel(): String? {
    if (batches <= 0) return null
    fun duration(ms: Long): String = if (ms < 1_000) "<1 秒" else "${ms / 1_000} 秒"
    return "已计时 $batches 批 · 最近准备 ${duration(lastMillis)}" +
        if (batches > 1) " · 平均 ${duration(averageMillis)}" else ""
}

@Composable
internal fun GalaxyReviewScopePicker(mode: GalaxyReviewMode, enabled: Boolean,
    libraryBusy: Boolean = false, select: (GalaxyReviewMode) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).testTag("memory.review.scope.row"),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GalaxyReviewMode.entries.forEach { item ->
            FilterChip(mode == item, { select(item) }, {
                Text(item.label, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }, enabled = enabled && item.canStartWhileLibraryBusy(libraryBusy),
                modifier = Modifier.weight(1f).fillMaxHeight().testTag("memory.review.scope/" + item.name))
        }
    }
    Text(when (mode) {
        GalaxyReviewMode.INCREMENTAL -> "只复核本星系变化的记忆。"
        GalaxyReviewMode.FULL_GALAXY -> "复核本星系合规记忆，可移入其他可整理星系；不读取其他星系的正文。"
        GalaxyReviewMode.FULL_LIBRARY -> "复核当前库所有符合条件的记忆，可能跨星系统合。"
    }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("memory.review.scope.description"))
}

@Composable
internal fun WholeLibraryReviewConfirmation(cancel: () -> Unit, confirm: () -> Unit, enabled: Boolean = true,
    whole: Boolean = true, budget: me.rerere.rikkahub.data.runtime.FullReviewBudget? = null, settings: (() -> Unit)? = null,
    allowDelete: Boolean = false, onDeleteChange: ((Boolean) -> Unit)? = null) {
    SoftwareAlertDialog(onDismissRequest = cancel, title = { Text(if (whole) "整库全量复核？" else "本星系全量复核？") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (whole) "将复核当前记忆库的所有合规记忆，包括其他星系与未分类原子；可跨星系移动或统合。私密、受保护或固定的内容不参与。只授权本轮复核，不开启全局工具权限。"
                else "只复核本星系合规记忆，可移到其他可整理星系，不读取其他星系正文。")
            if (onDeleteChange != null) Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.Checkbox(checked = allowDelete, onCheckedChange = onDeleteChange)
                Text("允许本轮自动移除有证据支持的冗余记忆（不删除聊天原话）")
            }
            budget?.let { Text(it.label, modifier = Modifier.testTag("memory.review.budget.summary")) }
            if (settings != null) TextButton(settings, modifier = Modifier.testTag("memory.review.budget.settings")) { Text("记忆费用设置") }
        } },
        confirmButton = { TextButton(confirm, modifier = Modifier.testTag("memory.review.scope.confirm"),
            enabled = enabled && budget?.canStart != false) { Text(if (whole) "开始整库复核" else "开始本星系复核") } },
        dismissButton = { TextButton(cancel) { Text("取消") } })
}

internal val StarReview.allDonors: List<MemoryAtom> get() = listOfNotNull(merge) + donors
internal fun StarReview.defaultMergeText() = (listOf(atom) + allDonors).map { it.statement }.distinct().joinToString("\n")

@Composable
internal fun GroupReviewEvidence(proposal: StarReview) {
    val records = listOf(proposal.atom) + proposal.allDonors
    Column(Modifier.fillMaxWidth().testTag("memory.review.group.evidence"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text((if (proposal.unverifiedSynthesis) "未能核实，未改记忆 · 候选文本：" else "统合内容：") + proposal.mergeSummary.orEmpty(),
            color = if (proposal.unverifiedSynthesis) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodyMedium)
        Text("保留 ${records.size} 条原文与来源", style = MaterialTheme.typography.labelMedium)
        records.forEachIndexed { index, atom ->
            Text("${index + 1}. ${atom.statement}", style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("memory.review.group.atom/" + atom.id))
            val date = atom.occurredAt?.let {
                java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))
            } ?: "时间未知"
            Text(listOfNotNull(date, atom.sourceSummary).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            atom.sourceExcerpt?.takeIf { it.isNotBlank() && it != atom.statement }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

internal data class ReviewCandidateDraft(val text: String? = null, val move: MemoryGalaxy? = null)

/** Drafts never mutate the submitted source/version, donor, kind, or effect. */
internal fun StarReview.withDraft(draft: ReviewCandidateDraft?): StarReview {
    if (draft == null || donors.isNotEmpty() && !unverifiedSynthesis) return this
    val text = draft.text?.trim()?.takeIf(String::isNotBlank)
    return when {
        move != null -> copy(move = draft.move ?: move)
        retireReason != null -> copy(retireReason = text ?: retireReason)
        rewrite != null -> copy(rewrite = text ?: rewrite)
        mergeSummary != null -> copy(mergeSummary = text ?: mergeSummary)
        merge != null && text != null && text != listOf(atom.statement, merge.statement).distinct().joinToString("\n") ->
            copy(mergeSummary = text, mergeKind = mergeKind ?: "theme")
        merge == null && tags != null && text != null ->
            copy(tags = text.split("、", ",", "\n").map(String::trim).filter(String::isNotBlank).distinct())
        else -> this
    }
}

@Composable
private fun RemovedAtomsDialog(library: String, ownerId: String, service: MemoryAtomEditService, close: () -> Unit) {
    val receipts by remember(service, library, ownerId) { service.removed(library, ownerId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    var selected by remember(library, ownerId) { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    var finalConfirm by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<Pair<String, String>?>(null) }
    val chosen = receipts.filter { it.id in selected }
    SoftwareAlertDialog(onDismissRequest = { if (!busy) close() },
        title = { Text(if (finalConfirm) "永久删除所选记忆？" else "最近删除") },
        text = { Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
            if (finalConfirm) Text("恢复快照将清除。聊天原话仍保留。")
            else {
                if (receipts.isEmpty()) Text("没有可核验的近期删除记录。旧记录缺少来源版本或归属凭据，不能安全地复活。")
                TextButton({ selected = if (chosen.size == receipts.size) emptySet() else receipts.mapTo(hashSetOf()) { it.id } },
                    enabled = receipts.isNotEmpty() && !busy) { Text(if (chosen.isNotEmpty() && chosen.size == receipts.size) "取消全选" else "全选") }
                receipts.forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(row.id in selected, onCheckedChange = { checked ->
                            selected = if (checked) selected + row.id else selected - row.id
                        }, enabled = !busy)
                        Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.occurredAt)),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(enabled = !busy, onClick = {
                            scope.launch {
                                busy = true
                                try { preview = row.id to withContext(Dispatchers.IO) {
                                    service.previewRemoved(library, ownerId, row.id)
                                } } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { preview = null; message = "来源或归属已变化，无法查看旧内容。" }
                                finally { busy = false }
                            }
                        }) { Text("查看") }
                    }
                }
                preview?.takeIf { item -> receipts.any { it.id == item.first } }?.let {
                    Text(it.second, style = MaterialTheme.typography.bodyMedium)
                }
                TextButton({ finalConfirm = true }, enabled = chosen.isNotEmpty() && !busy) { Text("永久删除") }
            }
            if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { TextButton(enabled = chosen.isNotEmpty() && !busy, onClick = {
            scope.launch {
                busy = true
                var done = 0
                val completedIds = mutableSetOf<String>()
                try {
                    chosen.forEach { row ->
                        withContext(Dispatchers.IO) {
                            if (finalConfirm) service.finalizeRemoved(library, ownerId, row.id)
                            else service.restoreRemoved(library, ownerId, row.id)
                        }
                        completedIds += row.id
                        done++
                    }
                    message = "已处理 $done 条"
                    finalConfirm = false
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { message = "已处理 $done 条，余项需核对原文、归属或最新权限。"; finalConfirm = false }
                finally {
                    selected = selected - completedIds
                    if (preview?.first?.let { it in completedIds } == true) preview = null
                    busy = false
                }
            }
        }) { Text(if (finalConfirm) "确认永久删除" else "恢复") } },
        dismissButton = { TextButton({ if (finalConfirm) finalConfirm = false else close() }, enabled = !busy) { Text("取消") } })
}

internal fun ReviewProgress.confirmedNotes(applied: Set<String>, mergeReceipts: Map<String, String>): ReviewProgress {
    // Caller has checked exact live candidate and write receipts under GalaxyReviews.lock.
    // A committed candidate can be acknowledged while the next batch is running.
    val confirmed = notes.filter { it.id in applied }
    check(confirmed.size == applied.size && confirmed.filter { it.merge != null }.map { it.id }.toSet() == mergeReceipts.keys)
    val merges = mergeReceipts.map { (id, receipt) -> ReviewChange(id, "已合并", receipt) }
    return copy(
        notes = notes.filterNot { it.id in applied },
        merged = merged + merges.size,
        receipts = receipts + mergeReceipts.values,
        changes = merges.asReversed() + changes,
    )
}

internal fun ReviewProgress.mergeSummary() =
    "本轮合并 · 成功 $merged · 待确认 ${notes.count { it.merge != null }} · 跳过 $mergeSkipped"

internal val StarReview.differentMentionTimes: Boolean
    get() = allDonors.any { atom.occurredAt != it.occurredAt }

internal fun reviewBulkIds(changes: List<StarReview>): Set<String> =
    changes.filterNot { it.unverifiedSynthesis }.mapTo(linkedSetOf()) { it.atom.id }

/** Pending work is not necessarily an executable suggestion. Surface every affected live
 * atom once, without exposing a stale proposal or treating an unknown write as complete. */
internal fun reviewAttentionAtoms(progress: ReviewProgress?, visibleProposalIds: Set<String>): Map<String, String> {
    if (progress == null) return emptyMap()
    val reasons = linkedMapOf<String, LinkedHashSet<String>>()
    fun add(ids: Collection<String>, reason: String) {
        ids.forEach { id -> reasons.getOrPut(id) { linkedSetOf() }.add(reason) }
    }
    add(progress.notes.filter { it.id !in visibleProposalIds }.flatMap { it.allIds }, "建议已失效")
    add(progress.outputDeferredIds - progress.oversizedIds, "本轮未完成")
    add(progress.oversizedIds, "超出上下文")
    add(progress.uncertainRoomIds, "写入待核")
    add(progress.historyInvalidatedIds, "旧记录待核")
    return reasons.mapValues { (_, labels) -> labels.joinToString(" · ") }
}

internal fun unverifiedSynthesisReady(original: StarReview, edited: StarReview): Boolean {
    if (!original.unverifiedSynthesis) return true
    val text = edited.mergeSummary?.trim()?.takeIf { it.isNotBlank() && it != original.mergeSummary?.trim() } ?: return false
    if (!edited.unverifiedSynthesis || edited.atom != original.atom || edited.allDonors != original.allDonors || edited.mergeKind != original.mergeKind) return false
    return groupSynthesisText(original.atom, original.allDonors, text, original.mergeKind) != null &&
        extractiveSynthesisVerified(listOf(original.atom) + original.allDonors, text)
}

private fun StarReview.mentionTimes(): String {
    val format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.MEDIUM)
    fun time(value: Long?) = value?.let { format.format(java.util.Date(it)) } ?: "时间未知"
    return (listOf(atom) + allDonors).joinToString(" / ") { time(it.occurredAt) }
}

// Only pending source/donor IDs are needed during a running review, not the galaxy body.
// Pending proposals are already committed to the session and can be reviewed independently.
internal fun reviewMemberIds(
    members: Set<String>, loaded: Boolean, progress: ReviewProgress?, history: Boolean,
): Set<String> = when {
    !loaded -> emptySet()
    progress == null -> members
    history -> progress.changes.mapTo(hashSetOf()) { it.atomId }
    else -> buildSet {
        for (note in progress.notes) {
            addAll(note.allIds)
        }
    }
}

@Composable
internal fun GalaxyPageFrame(
    title: String, back: () -> Unit,
    controls: @Composable () -> Unit = {},
    info: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    titleMaxLines: Int = 1,
    content: @Composable ColumnScope.() -> Unit,
) {
    androidx.activity.compose.BackHandler { back() }
    Surface(modifier.fillMaxSize().testTag("memory.review.page")) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back) { Icon(HugeIcons.ArrowLeft01, "返回") }
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    maxLines = titleMaxLines, overflow = TextOverflow.Ellipsis)
                info?.invoke()
            }
            Column(Modifier.fillMaxWidth().weight(1f), content = content)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) { controls() }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GalaxyReviewPage(source: MemoryGalaxy, rows: List<MemoryGalaxy>,
    assistant: Assistant, tab: String, running: Boolean, refresh: () -> Unit, openAtoms: () -> Unit,
    exit: (String) -> Unit, openBudget: (() -> Unit)? = null) {
    val store = koinInject<SettingsStore>()
    val db = koinInject<AppDatabase>()
    val service = koinInject<MemoryGalaxyService>()
    val repository = koinInject<AtomicMemoryRepository>()
    val galaxyRepository = koinInject<MemoryGalaxyRepository>()
    val archive = koinInject<me.rerere.rikkahub.data.repository.ConversationRepository>()
    val edit = koinInject<MemoryAtomEditService>()
    val merge = koinInject<AtomMergeService>()
    val scope = rememberCoroutineScope()
    val library = source.memoryId
    val app = LocalContext.current.applicationContext
    val home = koinInject<me.rerere.rikkahub.data.repository.DaddyHomeRepository>()
    val session = remember(assistant.id, library, source.id) { GalaxyReviews(app, assistant.id, library, source.id) }
    var loaded by remember(session) { mutableStateOf(false) }
    var readFailed by remember(session) { mutableStateOf(false) }
    var status by remember(session) { mutableStateOf("") }
    MemoryNotice(status) { status = "" }
    var retryRead by remember(session) { mutableIntStateOf(0) }
    val state by produceState<ReviewProgress?>(null, session, retryRead) {
        session.updates.collect {
            try {
                value = withContext(Dispatchers.IO) { session.read() }
                readFailed = false
                loaded = true
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { readFailed = true; loaded = false; status = "读取进度失败，原进度已保留" }
        }
    }
    val p = state
    val signal = p?.let { reviewSignal(session, session.report(it)) }
    var allowDelete by androidx.compose.runtime.saveable.rememberSaveable(session.name) { mutableStateOf(false) }
    var reviewMode by remember(session) { mutableStateOf(GalaxyReviewMode.INCREMENTAL) }
    var confirmWhole by remember(session) { mutableStateOf(false) }
    var confirmUncertain by remember(session) { mutableStateOf(false) }
    var pendingOnly by remember(session) { mutableStateOf(false) }
    LaunchedEffect(loaded, state) { if (loaded && state == null) pendingOnly = false }
    var ledger by remember(session) { mutableStateOf(tab == "ledger") }
    var history by remember(session) { mutableStateOf(false) }
    var offset by remember(session) { mutableIntStateOf(0) }
    var portion by remember(session) { mutableIntStateOf(Int.MAX_VALUE) }
    var remainder by remember(session) { mutableStateOf<List<String>?>(null) }
    val fullCandidatePage = p?.fullReview == true && !history && !ledger
    val authorizedPending by produceState<Pair<ReviewProgress, AuthorizedReviewCandidates>?>(null, session, p, fullCandidatePage) {
        value = null
        val progress = p?.takeIf { fullCandidatePage } ?: return@produceState
        if (progress.notes.isEmpty()) {
            value = progress to AuthorizedReviewCandidates()
            return@produceState
        }
        db.invalidationTracker.createFlow("memory_atom", "object_reference_edge", "memory_galaxy", "memory_galaxy_membership",
            "message_node", "ConversationEntity", "actor_capability_grant").combine(store.settingsFlow) { _, _ -> Unit }
            .collectLatest {
                value = null
                try { value = progress to withContext(Dispatchers.IO) {
                    authorizedFullReviewCandidates(session, progress, library, assistant.id, store, db, repository, archive)
                } } catch (e: CancellationException) { throw e } catch (_: Exception) { value = null }
            }
    }
    val required = remember(source.atomIds, loaded, p, history, ledger) {
        // The ledger page renders its own files; it does not need atom bodies.
        if (ledger) emptySet() else reviewMemberIds(source.atomIds, loaded, p, history)
    }
    // Reset the result when switching dialogs. Never offer to dismiss "missing" notes
    // while the first scoped read is still in flight.
    val result = if (fullCandidatePage)
        authorizedPending?.takeIf { it.first == p }?.second?.rows
    else if (required.isEmpty()) emptyList() else key(library, required) {
        remember(db, library, required) {
            db.invalidationTracker.createFlow("memory_atom").map {
                withContext(Dispatchers.IO) {
                    db.withTransaction { repository.visibleAtomsById(library, required) }
                }
            }
        }.collectAsStateWithLifecycle(initialValue = null).value
    }
    val atoms = result.orEmpty()
    val byId = remember(atoms) { atoms.associateBy { it.id } }
    val byGalaxy = remember(rows) { rows.associateBy { it.id } }
    val ordered = if (!loaded || p != null) emptyList() else remember(source.atomIds, rows, atoms, remainder) {
        val fixed = rows.filter { it.lockLevel == "FIXED" }.flatMapTo(hashSetOf()) { it.atomIds }
        val available = atoms.filter { it.id in source.atomIds && it.id !in fixed && it.reviewable() }
        remainder?.let { ids ->
            val eligible = available.associateBy { it.id }
            ids.mapNotNull { eligible[it] }
        } ?: available.sortedWith(compareBy({ it.reviewText().lowercase() }, { it.occurredAt }, { it.id }))
    }
    val page = ordered.drop(offset).take(portion)
    var chosen by remember(session) { mutableStateOf(emptySet<String>()) }
    var busy by remember(session) { mutableStateOf(false) }
    val enabled = assistant.enableMemory && assistant.atomizationModelEnabled && source.status == "ACTIVE" &&
        source.lockLevel != "FIXED"
    val changes = remember(p, byId, byGalaxy, authorizedPending) {
        p?.notes.orEmpty().filter { note -> p?.fullReview != true ||
            authorizedPending?.let { proof -> proof.first == p && note.id in proof.second.noteIds } == true
        }.mapNotNull { it.restore(byId, byGalaxy) }
    }
    val reviewActivity by GalaxyReviews.activity.collectAsState()
    val workerLive = reviewActivity.keys.any { it.startsWith(session.name + "/") }
    // Match the existing submit-side activity check, not merely the paused snapshot.
    fun locallyActionable(proposal: StarReview) =
        !workerLive && p?.allowsLocalPendingAction(proposal.note().allIds.toSet()) == true
    val actionable = changes.filter(::locallyActionable)
    // Selection is only local UI intent. A running worker must not prevent a human
    // from choosing already visible candidates; commit/retain/delete keep their
    // existing transaction and authorization checks.
    val bulk = reviewBulkIds(changes)
    val attention = remember(p, changes, result != null) {
        if (result == null) emptyMap() else reviewAttentionAtoms(p, changes.mapTo(hashSetOf()) { it.atom.id })
    }
    var attentionLimit by remember(session) { mutableIntStateOf(40) }
    val attentionPage = remember(attention, attentionLimit) { attention.keys.take(attentionLimit) }
    val attentionStatements by produceState<Map<String, String>?>(null, session, attentionPage, result != null) {
        value = null
        if (attentionPage.isEmpty()) { value = emptyMap(); return@produceState }
        db.invalidationTracker.createFlow("memory_atom", "object_reference_edge", "message_node", "ConversationEntity")
            .combine(store.settingsFlow) { _, _ -> Unit }.collectLatest {
                value = null
                try {
                    value = withContext(Dispatchers.IO) {
                        db.withTransaction {
                            val ids = attentionPage.toSet()
                            val guard = me.rerere.rikkahub.data.ai.RecallIntent("")
                            val current = repository.visibleAtomsById(library, ids).filter {
                                !guard.personal(it) && !guard.maintenanceRestricted(it)
                            }
                            // Reuse the existing local source verifier, which checks the
                            // owner, scope, archive visibility and live source text.
                            val proof = session.liveSources(current, repository.ledgerSourceEdges(library, ids), requireModelEnabled = false)
                            current.filter { it.id in proof }.associate { it.id to it.statement }
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { value = emptyMap() }
            }
    }
    var drafts by remember(session) { mutableStateOf<Map<StarReview, ReviewCandidateDraft>>(emptyMap()) }
    var editingProposal by remember(session) { mutableStateOf<StarReview?>(null) }
    var editText by remember(session) { mutableStateOf("") }
    var editMove by remember(session) { mutableStateOf<MemoryGalaxy?>(null) }
    var confirmSelection by remember(session) { mutableStateOf<List<Pair<StarReview, StarReview>>?>(null) }
    var pendingDelete by remember(session) { mutableStateOf<StarReview?>(null) }
    var deleteTarget by remember(session) { mutableStateOf<String?>(null) }
    var priorCandidates by remember(session) { mutableStateOf<List<StarReview>>(emptyList()) }
    LaunchedEffect(changes, result != null) {
        // A fresh proof is asynchronous. Its temporary empty projection is not
        // an actual revoked proposal. Keep local selection/draft intent until
        // the newly authorized candidates arrive; never keep an old confirmation
        // open while proof is absent. Actions remain gated by result != null
        // and the current locallyActionable checks.
        if (result == null) {
            editingProposal = null
            pendingDelete = null
            deleteTarget = null
            confirmSelection = null
            return@LaunchedEffect
        }
        // Do not carry edits or selections onto a changed/invalidated source proposal.
        drafts = drafts.filterKeys { it in changes }
        chosen = chosen.intersect(changes.filter { it in priorCandidates }.mapTo(hashSetOf()) { it.atom.id })
        priorCandidates = changes
        editingProposal?.let { if (it !in changes) editingProposal = null }
        pendingDelete?.let { if (it !in changes) { pendingDelete = null; deleteTarget = null } }
        confirmSelection?.let { if (it.any { pair -> pair.first !in changes }) confirmSelection = null }
    }
    fun draftProposal(proposal: StarReview): StarReview = proposal.withDraft(drafts[proposal])
    val pickedOriginals = changes.filter { it.atom.id in chosen }
    val picked = pickedOriginals.map(::draftProposal)
    val submissionReady = pickedOriginals.zip(picked).all { (original, edited) -> unverifiedSynthesisReady(original, edited) } &&
        (pickedOriginals.none { it.unverifiedSynthesis } || pickedOriginals.size == 1)
    editingProposal?.takeIf { it in changes }?.let { proposal ->
        val destinations = rows.filter { it.memoryId == library && (proposal.firstHome || it.id != (proposal.moveFrom?.id ?: source.id)) &&
            p?.allowsTransferTarget(it.id, it.name) != false &&
            it.status == "ACTIVE" && it.lockLevel != "FIXED" }.distinctBy { it.id }
        val validMove = editMove?.let { dest -> destinations.any { it.id == dest.id && it.revision == dest.revision } } == true
        val validMerge = if (proposal.unverifiedSynthesis) unverifiedSynthesisReady(proposal, proposal.copy(mergeSummary = editText.trim()))
        else proposal.merge?.let { donor ->
            val default = listOf(proposal.atom.statement, donor.statement).distinct().joinToString("\n")
            editText.trim() == default && proposal.mergeSummary == null ||
                (if (p?.fullReview == true) groupSynthesisText(proposal.atom, proposal.allDonors,
                    editText, proposal.mergeKind ?: "theme")
                else me.rerere.rikkahub.data.repository.synthesisText(
                    proposal.atom, donor, editText, proposal.mergeKind ?: "theme")) != null
        } ?: true
        SoftwareAlertDialog(onDismissRequest = { editingProposal = null }, title = { Text("编辑待确认候选") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("只修改本次待确认候选；来源、原话和操作类型不会改变。", style = MaterialTheme.typography.bodySmall)
                    if (proposal.unverifiedSynthesis) {
                        Text("未能核实，未改记忆。请逐项对照原话并重新写下可核验摘要，不能直接采用模型旧建议。",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        GroupReviewEvidence(proposal)
                    }
                    if (proposal.move != null) {
                        Text("移到一个实际星系，其他归属保留。")
                        destinations.forEach { destination ->
                            Row(Modifier.fillMaxWidth().combinedClickable(onClick = { editMove = destination }),
                                verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = editMove?.id == destination.id, onClick = { editMove = destination })
                                Text(destination.name)
                            }
                        }
                    } else {
                        if (proposal.retireReason != null) Text("仅编辑删除理由，不会直接删除记忆；提交时还会确认。",
                            style = MaterialTheme.typography.bodySmall)
                        androidx.compose.material3.OutlinedTextField(editText, { if (it.length <= 1200) editText = it },
                            modifier = Modifier.fillMaxWidth(), label = { Text("候选内容") })
                        if (!validMerge) Text("编辑后的统合必须保留双方有效证据，且不得改变数字或时间。",
                            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = if (proposal.move != null) validMove else editText.isNotBlank() && validMerge, onClick = {
                    drafts = drafts + (proposal to ReviewCandidateDraft(
                        text = editText.trim().takeIf { proposal.move == null }, move = editMove.takeIf { proposal.move != null },
                    ))
                    editingProposal = null
                }) { Text("保留编辑") }
            }, dismissButton = { TextButton({ editingProposal = null }) { Text("取消") } })
    }
    val stable = p != null && p.uncertainWork == null && p.scopedLedgerHold == null && (p.done || p.paused)
    val pause = signal?.active == true
    fun launchChange(block: suspend () -> Unit) {
        busy = true
        status = ""
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: ReviewHistoryUndoUnavailable) { status = e.message.orEmpty() }
            catch (_: me.rerere.rikkahub.data.repository.NoReviewableOriginals) { status = "选中的记忆没有仍可核对的授权原话。这次没有改动。" }
            catch (_: Exception) { status = "请检查可整理的记忆与最新版本。已完成的批次会保留。" }
            finally { busy = false }
        }
    }
    fun submitCandidates(selection: List<Pair<StarReview, StarReview>>) {
        val displayed = p ?: return
        if (selection.isEmpty() || selection.any { (original, edited) -> !locallyActionable(original) || !unverifiedSynthesisReady(original, edited) } ||
            selection.any { it.first.unverifiedSynthesis } && selection.size != 1) return
        launchChange {
            val applied = linkedSetOf<String>()
            var failures = 0
            val failureReasons = linkedMapOf<String, Int>()
            var uncertain = false
            withContext(Dispatchers.IO) {
                GalaxyReviews.lock.withLock {
                    // Original UI notes stay immutable; only exact matching live notes may be applied.
                    val originalNotes = displayed.notes.associateBy { it.id }
                    val expected = (listOf(source) + selection.flatMap { listOfNotNull(it.second.move, it.second.moveFrom) })
                        .associate { it.id to it.revision }.toMutableMap()
                    for ((original, proposal) in selection) {
                        if (uncertain) break
                        var committed = false
                        var failureStage = "候选已变化"
                        try {
                            val live = requireNotNull(session.read())
                            check(live.run == displayed.run)
                            val originalNote = requireNotNull(originalNotes[original.atom.id])
                            check(live.notes.singleOrNull { it.id == original.atom.id } == originalNote)
                            failureStage = "本批待核对"
                            check(session.allowsLocalPendingAction(live, originalNote.allIds.toSet()))
                            failureStage = "记忆库已变化"
                            val current = requireNotNull(store.awaitLoaded().getAssistantById(assistant.id))
                            check(current.enableMemory && current.atomizationModelEnabled && current.memoryId == library)
                            val strict = live.fullReview || original.donors.isNotEmpty()
                            val archivedWindows = store.awaitLoaded().assistants.filter { it.memoryId == library }
                                .flatMap { archive.observeBranchMetadata(it.id).first()
                                    .mapNotNull { row -> row.join?.archiveId?.toString() } }.toSet()
                            val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archivedWindows)
                            var receipt: String? = null
                            // Once this exact approved candidate starts writing, finish its
                            // receipt checkpoint even if the screen is dismissed mid-transaction.
                            currentCoroutineContext().ensureActive()
                            withContext(NonCancellable) {
                            val (updated, revisions) = db.withTransaction {
                                failureStage = "候选原话或授权已变化"
                                if (live.fullReview) check(originalNote.id in authorizedFullReviewCandidates(
                                    session, live, library, assistant.id, store, db, repository, archive,
                                    setOf(originalNote.id)).noteIds) { "原话、归属或授权有变化，未提交旧候选" }
                                if (strict && !live.done) check(db.daddyHomeDao().findActiveGrant(
                                    DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name, "GALAXY_REVIEW", live.run,
                                    System.currentTimeMillis()) != null)
                                failureStage = "星系版本已变化"
                                val galaxies = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
                                for (g in listOf(source) + listOfNotNull(proposal.move, proposal.moveFrom)) {
                                    val actual = galaxies.getValue(g.id)
                                    check(actual.revision == expected[g.id] && actual.status == "ACTIVE" &&
                                        actual.lockLevel != "FIXED" && actual.name == g.name)
                                }
                                failureStage = "原子版本或归属已变化"
                                val scopes = repository.recallScopes(library)
                                val archived = repository.excludedSources(library, guard)
                                val inputs = listOf(proposal.atom) + proposal.allDonors
                                check(inputs.map { it.id }.toSet() == originalNote.allIds.toSet() &&
                                    inputs.map { it.id }.distinct().size == inputs.size)
                                suspend fun checkedMember(atom: MemoryAtom): List<String> {
                                    val fresh = requireNotNull(repository.getAtom(library, atom.id))
                                    check(atom.id !in scopes && atom.id !in archived && !guard.maintenanceRestricted(fresh) &&
                                        fresh.updatedAt == atom.updatedAt && fresh.reviewable())
                                    if (strict) check(!fresh.pinned && fresh.state != MemoryAtomState.TOMBSTONED &&
                                        !guard.personal(fresh) && fresh.negativeFeedbackCount <= fresh.positiveFeedbackCount &&
                                        fresh.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE)
                                    val ids = service.memberships(library, atom.id).map { it.galaxyId }
                                    check(live.ownsReviewMember(atom.id, ids) && ids.none {
                                        galaxies[it]?.lockLevel == "FIXED" || strict && galaxies[it]?.status != "ACTIVE"
                                    })
                                    val edges = repository.sourcesOf(library, atom.id).toSet()
                                    if (strict) {
                                        val currentProof = session.liveSources(listOf(fresh), mapOf(fresh.id to edges))[fresh.id]
                                        check(currentProof != null && currentProof == live.originalStamps[fresh.id])
                                    }
                                    val stamp = live.stamps[atom.id]
                                    check((!strict && stamp == null) || stamp == me.rerere.rikkahub.data.repository.reviewIdentity(
                                        fresh, source.id, ids, repository.sourcesOf(library, atom.id).toSet()).stamp)
                                    return ids.filter { galaxies[it]?.status == "ACTIVE" }
                                }
                                val memberships = inputs.associate { atom -> atom.id to checkedMember(atom) }.toMutableMap()
                                if (originalNote.unverifiedSynthesis) {
                                    check(selection.size == 1 && unverifiedSynthesisReady(original, proposal))
                                    val claims = mutableMapOf<String, ReviewClaimAttribution>()
                                    val edges = inputs.associate { it.id to repository.sourcesOf(library, it.id).toSet() }
                                    val originals = session.liveSources(inputs, edges, claimAuthors = claims, requireModelEnabled = false)
                                    check(inputs.all { originals[it.id] != null && originals[it.id] == live.originalStamps[it.id] } &&
                                        sameVerifiedAuthor(inputs, claims))
                                }
                                val atom = proposal.atom
                                val oldSources = if (strict) repository.sourcesOf(library, atom.id).toSet() else emptySet()
                                val compound = proposal.note().isCompoundEdit
                                val split = proposal.splitPieces.isNotEmpty()
                                var splitReceipt: ReviewedSplitReceipt? = null
                                val isSingleEdit = !split && !compound && (proposal.retireReason != null || proposal.rewrite != null ||
                                    (proposal.move == null && proposal.merge == null))
                                val beforeProof = if (isSingleEdit) reviewAtomEditProof(session, live, atom, repository, library) else null
                                var historyProofs = emptyMap<String, String>()
                                failureStage = "记忆修改未完成"
                                when {
                                    split -> {
                                        splitReceipt = live.commitVerifiedSplit(session, proposal, repository, merge, service, db)
                                        receipt = requireNotNull(splitReceipt).receipt
                                    }
                                    compound -> {
                                        historyProofs = reviewHistoryProofs(session, repository, library, listOf(atom))
                                        check(atom.id in historyProofs)
                                        val transfer: (suspend () -> Unit)? = proposal.move?.let { dest ->
                                            val from = proposal.moveFrom ?: source
                                            check(from.id != dest.id && dest.memoryId == library && from.id in memberships.getValue(atom.id))
                                            check((from.id == source.id || live.wholeLibrary && live.transferCatalog?.get(from.id) == from.name) &&
                                                live.allowsTransferTarget(dest.id, dest.name) && !guard.sensitive(from.name) && !guard.sensitive(dest.name))
                                            suspend { service.transferMemberships(library, UniverseActor.User, listOf(atom.id), from.id, dest.id,
                                                expected.getValue(from.id), expected.getValue(dest.id), "已确认的星系组合更新"); Unit }
                                        }
                                        receipt = merge.reviewCompoundEdit(library, atom, edit, proposal.rewrite, proposal.tags, transfer)
                                    }
                                    proposal.retireReason != null -> {
                                        receipt = merge.reviewAtomEdit(library, atom, edit, retire = true)
                                    }
                                    proposal.rewrite != null -> {
                                        receipt = merge.reviewAtomEdit(library, atom, edit, rewrite = proposal.rewrite)
                                    }
                                    proposal.firstHome && proposal.move != null -> {
                                        val dest = proposal.move
                                        check(live.fullReview && live.wholeLibrary && live.frozenMembers[atom.id] == emptySet<String>() &&
                                            memberships.getValue(atom.id).isEmpty() && proposal.moveFrom == null && originalNote.firstHome)
                                        check(live.allowsTransferTarget(dest.id, dest.name) && !guard.sensitive(dest.name))
                                        historyProofs = reviewHistoryProofs(session, repository, library, listOf(atom))
                                        check(atom.id in historyProofs)
                                        receipt = merge.editReviewSelection(library, listOf(atom.id)) {
                                            service.assign(library, UniverseActor.User, listOf(atom.id), dest.id,
                                                expectedRevision = expected.getValue(dest.id), reason = "已确认的首次归类")
                                            check(service.memberships(library, atom.id).any { it.galaxyId == dest.id })
                                        }
                                    }
                                    proposal.move != null -> {
                                        val from = proposal.moveFrom ?: source
                                        val dest = proposal.move
                                        check(from.id != dest.id && dest.memoryId == library && from.id in memberships.getValue(atom.id))
                                        check((from.id == source.id || live.wholeLibrary && live.transferCatalog?.get(from.id) == from.name) &&
                                            live.allowsTransferTarget(dest.id, dest.name) && !guard.sensitive(from.name) && !guard.sensitive(dest.name))
                                        historyProofs = reviewHistoryProofs(session, repository, library, listOf(atom))
                                        receipt = merge.editReviewSelection(library, listOf(atom.id)) {
                                            service.transferMemberships(library, UniverseActor.User, listOf(atom.id), from.id, dest.id,
                                                expected.getValue(from.id), expected.getValue(dest.id), "已确认的星系复核")
                                        }
                                    }
                                    proposal.merge != null -> {
                                        val donorIds = proposal.allDonors.map { it.id }
                                        // A linked row is also modified by AtomMergeService. Never
                                        // allow a hidden out-of-scope relation rewrite with a group.
                                        if (strict) {
                                            repository.getAtoms(library).filter { linked ->
                                                linked.id !in originalNote.allIds &&
                                                    linked.state != MemoryAtomState.TOMBSTONED &&
                                                    linked.relations.any { it in donorIds }
                                            }.forEach { linked -> memberships[linked.id] = checkedMember(linked) }
                                        }
                                        val statement = if (live.fullReview && proposal.mergeSummary != null || proposal.donors.isNotEmpty()) {
                                            checkNotNull(groupSynthesisText(atom, proposal.allDonors,
                                                requireNotNull(proposal.mergeSummary), proposal.mergeKind))
                                        } else proposal.mergeSummary?.let {
                                            checkNotNull(me.rerere.rikkahub.data.repository.synthesisText(
                                                atom, proposal.merge, it, proposal.mergeKind))
                                        } ?: proposal.defaultMergeText()
                                        val linked = repository.getAtoms(library).filter { row ->
                                            row.id !in originalNote.allIds && row.state != MemoryAtomState.TOMBSTONED &&
                                                row.relations.any { it in donorIds }
                                        }
                                        check(session.allowsLocalPendingAction(live,
                                            (inputs + linked).map { it.id }.toSet(), completedOnly = false))
                                        historyProofs = reviewHistoryProofs(session, repository, library, inputs + linked)
                                        receipt = merge.merge(library, atom.id, donorIds, statement, preserveReviewLocks = true)
                                    }
                                    else -> {
                                        receipt = merge.reviewAtomEdit(library, atom, edit, tags = requireNotNull(proposal.tags))
                                    }
                                }
                                // Recognise only changes to galaxies touched by this transaction, never
                                // a new destination/version from an unrelated concurrent operation.
                                val touched = memberships.values.flatten().toSet() + listOfNotNull(proposal.move?.id)
                                val nextVersions = db.memoryGalaxyDao().getGalaxies(library)
                                    .filter { it.id in expected && it.id in touched }.associate { it.id to it.revision }
                                var next = live.confirmedNotes(setOf(atom.id),
                                    receipt?.takeIf { proposal.merge != null }?.let { mapOf(atom.id to it) }.orEmpty()).affectedBy(touched)
                                splitReceipt?.let { next = next.recordVerifiedSplit(it, session, repository, service) }
                                if (compound) next = next.recordReviewCompound(proposal.note(), requireNotNull(receipt), historyProofs[atom.id])
                                    .bindHistoryProofs(requireNotNull(receipt), historyProofs)
                                if (!compound && proposal.move != null && receipt != null) {
                                    val moveReceipt = requireNotNull(receipt)
                                    next = next.copy(placed = next.placed + 1, receipts = next.receipts + moveReceipt,
                                        changes = listOf(ReviewChange(atom.id, (if (proposal.firstHome) "归入「" else "移到「") + "${proposal.move.name.take(18)}」", moveReceipt,
                                            operation = "memory_atom_batch", priorProofs = historyProofs)) + next.changes)
                                }
                                if (isSingleEdit) {
                                    val action = when {
                                        proposal.retireReason != null -> "已移除"
                                        proposal.rewrite != null -> "已改写"
                                        else -> "已更新标签"
                                    }
                                    next = next.recordReviewAtomEdit(atom.id, action, requireNotNull(receipt), beforeProof)
                                }
                                if (receipt != null && proposal.merge != null)
                                    next = next.bindHistoryProofs(requireNotNull(receipt), historyProofs)
                                if (receipt != null && proposal.merge != null && live.fullReview) {
                                    next = next.afterSynthesis(atom, proposal.allDonors,
                                        memberships.keys - inputs.map { it.id }.toSet(), repository, service, library, session)
                                } else if (!split && live.fullReview && proposal.merge == null) {
                                    next = next.afterOwnMutation(atom, oldSources, repository, service, library, session,
                                        retired = proposal.retireReason != null)
                                }
                                next to nextVersions
                            }
                            committed = true
                            expected.putAll(revisions)
                            // Each candidate is separately durable. A cancellation must not leave
                            // a successfully applied memory queued to repeat the same operation.
                            session.saveAfterEdit(updated, home)
                            applied += proposal.atom.id
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            if (committed) uncertain = true else {
                                failures++
                                failureReasons[failureStage] = (failureReasons[failureStage] ?: 0) + 1
                            }
                        }
                    }
                }
            }
            chosen = chosen - applied
            val reason = failureReasons.maxByOrNull { it.value }?.key
            status = "已提交 ${applied.size} 条" + (if (failures > 0) "；$failures 条未提交（${reason ?: "本地修改失败"}），建议已保留" else "") +
                (if (uncertain) "；有一条写入后的进度回执待核对，已停止后续提交。" else "")
        }
    }
    confirmSelection?.takeIf { selection -> selection.all { it.first in changes } }?.let { selection ->
        val deletes = selection.count { it.second.retireReason != null }
        val groups = selection.filter { it.second.donors.isNotEmpty() || p?.fullReview == true && it.second.merge != null }
        SoftwareAlertDialog(onDismissRequest = { confirmSelection = null },
            title = { Text(if (deletes > 0) "删除 $deletes 条记忆？" else if (selection.any { it.second.splitPieces.isNotEmpty() }) "提交拆分候选？" else "提交统合候选？") },
            text = { Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Text("所选 ${selection.size} 条候选会逐项核对并提交。删除只针对记忆，聊天原话不会删除；失败或失效项不会冒充已提交。")
                if (selection.any { it.second.splitPieces.isNotEmpty() }) {
                    Text("拆分仅在两段独立授权原话均可核验时执行，保留原已授权归属。")
                    selection.filter { it.second.splitPieces.isNotEmpty() }.forEach { (_, item) ->
                        Text(item.splitPieces.joinToString("\n") { it.interpretation + " · 原话：" + it.quote },
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (p?.fullReview == true && selection.any { it.second.merge != null }) {
                    Text("接受统合后，可继续在本轮已授权范围内核对关联记忆，不开启全局工具权限。")
                }
                groups.forEach { (_, group) -> GroupReviewEvidence(group) }
            } },
            confirmButton = { TextButton(onClick = {
                confirmSelection = null
                submitCandidates(selection)
            }, enabled = !busy) { Text("确认提交") } },
            dismissButton = { TextButton({ confirmSelection = null }) { Text("取消") } })
    }
    pendingDelete?.takeIf { it in changes }?.let { proposal ->
        val targets = (listOf(proposal.atom) + proposal.allDonors).distinctBy { it.id }
        val allowedTargets = targets.filter { atom ->
            !atom.pinned && atom.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE &&
                rows.none { row -> atom.id in row.atomIds && (row.lockLevel == "FIXED" || row.status != "ACTIVE") }
        }
        val selected = allowedTargets.singleOrNull { it.id == deleteTarget }
        SoftwareAlertDialog(onDismissRequest = { pendingDelete = null; deleteTarget = null },
            title = { Text("删除记忆") },
            text = { Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("只删除你选中的记忆，聊天原话保留。相关候选将失效，可在最近删除恢复。")
                if (targets.size > 1) Text("请选择一条记忆，不会删除整组。")
                targets.forEach { atom ->
                    val canDelete = atom in allowedTargets
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = deleteTarget == atom.id, enabled = canDelete && !busy,
                            onClick = { deleteTarget = atom.id }, modifier = Modifier.testTag("memory.review.deleteTarget." + atom.id))
                        Column(Modifier.weight(1f)) {
                            Text(atom.statement)
                            val names = rows.filter { atom.id in it.atomIds }.map { it.name }
                            if (names.isNotEmpty()) Text(names.joinToString(" · "), style = MaterialTheme.typography.labelSmall)
                            if (!canDelete) Text("受保护，不可在这里删除", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            } },
            confirmButton = { TextButton(onClick = {
                val displayed = p ?: return@TextButton
                val atom = selected ?: return@TextButton
                val note = displayed.notes.singleOrNull { it == proposal.note() } ?: return@TextButton
                pendingDelete = null; deleteTarget = null
                launchChange {
                    val deleted = withContext(Dispatchers.IO) {
                        session.deletePendingMemory(app, displayed, note, atom,
                            rows.filter { atom.id in it.atomIds }.map { it.id }.toSet(), store, db, repository, archive, service, edit)
                    }
                    chosen = chosen - proposal.atom.id
                    status = if (deleted.historySaved) "已移入最近删除" else "已移入最近删除；整理记录暂未更新"
                }
            }, enabled = selected != null && !busy, modifier = Modifier.testTag("memory.review.deleteConfirm")) { Text("确认删除") } },
            dismissButton = { TextButton({ pendingDelete = null; deleteTarget = null },
                modifier = Modifier.testTag("memory.review.deleteCancel")) { Text("取消") } })
    }
    fun startReview(retryIds: Set<String>? = null) = launchChange {
        val old = p
        val mode = if (retryIds == null) reviewMode else when {
            old?.wholeLibrary == true -> GalaxyReviewMode.FULL_LIBRARY
            old?.fullReview == true -> GalaxyReviewMode.FULL_GALAXY
            else -> GalaxyReviewMode.INCREMENTAL
        }
        withContext(Dispatchers.IO) {
            val current = requireNotNull(store.awaitLoaded().getAssistantById(assistant.id))
            check(current.enableMemory && current.atomizationModelEnabled && current.memoryId == library)
            val archivedWindows = store.awaitLoaded().assistants.filter { it.memoryId == library }
                .flatMap { archive.observeBranchMetadata(it.id).first()
                    .mapNotNull { row -> row.join?.archiveId?.toString() } }.toSet()
            val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archivedWindows)
            val catalog = galaxyRepository.observeAll(library).first()
            val coordinator = catalog.single { it.id == source.id }
            check(coordinator.status == "ACTIVE" && coordinator.lockLevel != "FIXED")
            val scopes = repository.recallScopes(library).keys
            val archived = repository.excludedSources(library, guard)
            val fixed = catalog.filter { it.lockLevel == "FIXED" || mode.full && it.status != "ACTIVE" }
                .flatMapTo(hashSetOf()) { it.atomIds }
            val requested = if (mode.whole) repository.getAtoms(library).filter { it.state != MemoryAtomState.TOMBSTONED }
                else repository.visibleAtomsById(library, coordinator.atomIds)
            // FULL counts the original live scope before checking permission and
            // protections. Only the worker's single admission gate may freeze
            // model-visible candidates. Do not hide excluded rows from receipts.
            val available = (if (mode.full) requested else requested.filter {
                it.id !in fixed && it.id !in scopes && it.id !in archived && it.reviewable() &&
                    !guard.maintenanceRestricted(it) &&
                    (!mode.full || !guard.personal(it) && !it.pinned && it.state == MemoryAtomState.ACTIVE &&
                        it.negativeFeedbackCount <= it.positiveFeedbackCount &&
                        it.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE)
            }).filter { retryIds == null || it.id in retryIds }
                .sortedWith(compareBy({ it.reviewText().lowercase() }, { it.occurredAt }, { it.id }))
            if (retryIds != null && available.isEmpty()) throw ReviewHistoryUndoUnavailable("这些旧建议的原子已不存在或不再可整理；原记录保留。")
            val chosenPage = if (mode.full || p?.done == true) available
                else available.drop(offset).take(portion)
            check(chosenPage.isNotEmpty())
            if (p != null) check(p.done && changes.isEmpty())
            val first = if (mode.full || p?.done == true) 0 else offset
            val size = if (retryIds != null && !mode.whole) chosenPage.size else if (mode.full || p?.done == true) Int.MAX_VALUE else portion
            session.start(coordinator, chosenPage, first, size,
                available.drop(first + chosenPage.size).map { it.id }, scopes, home, if (retryIds != null) old?.allowDelete == true else allowDelete,
                full = mode.full, catalog = catalog,
                promptVersion = current.promptBook.values["AUDIT"]?.let { me.rerere.rikkahub.data.ai.memoryStamp(it) }.orEmpty(),
                evidence = repository.ledgerSourceEdges(library), wholeLibrary = mode.whole,
                replaceCompleted = p, priorLiveMembers = if (p?.wholeLibrary == true) p.frozenMembers.keys else coordinator.atomIds)
        }
    }
    var confirmStale by remember(session) { mutableStateOf(false) }
    val staleIds = if (result != null && p?.done == true) p.notes.filter { note -> changes.none { it.atom.id == note.id } }
        .flatMapTo(hashSetOf()) { it.allIds } else emptySet()
    if (confirmStale) SoftwareAlertDialog(onDismissRequest = { confirmStale = false },
        title = { Text("复核失效建议？") },
        text = { Text("只重新核对这些旧建议关联的原子；已完成且无关的批次不会重跑。需要新的模型请求。") },
        confirmButton = { TextButton({ confirmStale = false; startReview(staleIds) }, enabled = staleIds.isNotEmpty()) { Text("继续复核") } },
        dismissButton = { TextButton({ confirmStale = false }) { Text("取消") } })
    if (confirmWhole) {
        val meter = koinInject<me.rerere.rikkahub.data.runtime.MemoryMeter>()
        val spending by meter.state.collectAsStateWithLifecycle()
        val configuration by store.settingsFlow.collectAsStateWithLifecycle()
        var failed by remember(session) { mutableStateOf(false) }
        LaunchedEffect(meter) {
            try { meter.load() } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failed = true }
        }
        val routes = remember(configuration, assistant.id) {
            me.rerere.rikkahub.data.repository.reviewRouteSettings(configuration, assistant.id).map {
                "${it.ref.providerId}/${it.model.id}/${it.model.modelId}"
            }.toSet()
        }
        val budget = if (failed) me.rerere.rikkahub.data.runtime.FullReviewBudget("本机费用记录暂不可读。未开始本轮。", false)
            else me.rerere.rikkahub.data.runtime.fullReviewBudget(spending, java.time.LocalDate.now().toString(), routes)
        WholeLibraryReviewConfirmation(
            cancel = { confirmWhole = false },
            confirm = { confirmWhole = false; startReview() },
            enabled = reviewMode.canStartWhileLibraryBusy(running) && !busy && loaded && enabled,
            whole = reviewMode.whole, budget = budget, allowDelete = allowDelete, onDeleteChange = { allowDelete = it },
            settings = openBudget?.let { open -> { confirmWhole = false; open() } },
        )
    }
    if (confirmUncertain && p?.paused == true && p.scopedLedgerHold != null) {
        val shown = requireNotNull(p.scopedLedgerHold)
        SoftwareAlertDialog(onDismissRequest = { confirmUncertain = false }, title = { Text("继续整理？") },
            text = { Text("上一页账本可能已收费。继续会重试这一页，可能再次收费。已完成的原子不会重做。") },
            confirmButton = { TextButton(onClick = {
                confirmUncertain = false
                launchChange { withContext(Dispatchers.IO) { session.resolveLedgerHold(p.run, shown, home) } }
            }) { Text("继续") } },
            dismissButton = { TextButton({ confirmUncertain = false }) { Text("暂不") } })
    }
    if (confirmUncertain && p?.paused == true && p.uncertainWork != null) {
        val model = p.uncertainWork == me.rerere.rikkahub.data.repository.ReviewUncertainWork.MODEL_DISPATCH
        fun resolve(retry: Boolean) {
            confirmUncertain = false
            launchChange { withContext(Dispatchers.IO) { session.resolveUncertain(p.run, retry, home) } }
        }
        SoftwareAlertDialog(onDismissRequest = { confirmUncertain = false },
            title = { Text("继续整理？") },
            text = {
                Column {
                    Text(if (model) "上一批可能已收费。继续会重试这一批，可能再次收费。已完成的进度不变。"
                        else "上一批的改动可能已经保存。继续会保留这一批待核对，再整理其他批次，不会重复写入。")
                    if (model) TextButton(onClick = { resolve(false) }) { Text("跳过这批，继续其他批次") }
                }
            },
            confirmButton = { TextButton(onClick = { resolve(model) }) { Text("继续") } },
            dismissButton = { TextButton({ confirmUncertain = false }) { Text("暂不") } })
    }
    fun close() {
        if (busy) return
        when {
            history -> history = false
            pendingOnly -> { pendingOnly = false; chosen = emptySet() }
            ledger && tab != "ledger" -> ledger = false
            else -> exit("")
        }
    }
    val localDepth = when {
        history -> if (pendingOnly) 2 else 1
        pendingOnly -> 1
        ledger && tab != "ledger" -> 1
        !ledger && tab == "ledger" -> 1
        else -> 0
    }
    val travel = Modifier.localPageTravel(Triple(ledger, history, pendingOnly), localDepth)
    if (ledger) {
        GalaxyPageFrame(source.name + " · 账本", ::close, modifier = travel, controls = {
            TextButton({ ledger = false }) { Text("整理进度") }
            FilledTonalButton(refresh, enabled = assistant.enableMemory && assistant.atomizationModelEnabled &&
                source.status == "ACTIVE" && !running && (p == null || stable) && loaded) {
                Text("更新账本")
            }
        }) {
            if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (p?.historyInvalidatedIds?.isNotEmpty() == true)
                    Text("旧记录撤回后账本与总决策需要重新核对；以下仅显示仍可验证的原有记录。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                MemoryResult("星系账本", observedVerifiedMemoryFile(library, galaxyLedgerPath(source.id)), "memory.galaxy.ledger", true)
                MemoryResult("整库常驻决策", observedVerifiedMemoryFile(library,
                    me.rerere.rikkahub.data.ai.MEMORY_DECISION_PATH), "memory.review.decision")
            }
        }
        return
    }
    if (history && p == null) {
        GalaxyPageFrame("整理记录", ::close, modifier = travel) { Text("暂无整理记录") }
        return
    }
    if (history && p != null) {
        var previousRuns by remember(session) { mutableStateOf(emptyList<String>()) }
        var selectedRun by remember(session) { mutableStateOf<String?>(null) }
        var older by remember(session) { mutableStateOf<ReviewProgress?>(null) }
        val revision by session.updates.collectAsStateWithLifecycle(initialValue = 0L)
        LaunchedEffect(revision, selectedRun) { withContext(Dispatchers.IO) {
            previousRuns = session.priorRuns().filterNot { it == p.run }
            older = selectedRun?.let(session::readRun)
        } }
        val shown = if (selectedRun == null) p else older
        GalaxyPageFrame("整理记录", ::close, modifier = travel) {
                Column(Modifier.fillMaxSize()) {
                    if (previousRuns.isNotEmpty()) {
                        val place = selectedRun?.let(previousRuns::indexOf) ?: -1
                        Row {
                            if (selectedRun != null) TextButton({ older = null; selectedRun = if (place <= 0) null else previousRuns[place - 1] }) { Text("较新一轮") }
                            if (place + 1 < previousRuns.size) TextButton({ older = null; selectedRun = previousRuns[place + 1] }) { Text("前一轮") }
                        }
                    }
                    if (shown == null) return@Column
                    Text(shown.summary)
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(shown.changes.size, key = { shown.changes[it].receipt }) { index ->
                            val item = shown.changes[index]
                            val current = if (shown.run == p.run) byId[item.atomId] else null
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(if (item.undo != null) "已撤回 · " + item.action else item.action, color = MaterialTheme.colorScheme.primary)
                                    Text(current?.statement.orEmpty(), maxLines = 3, overflow = TextOverflow.Ellipsis)
                                    Text("回执 " + item.receipt.take(8), style = MaterialTheme.typography.labelSmall)
                                }
                                if (item.canUndo && stable) {
                                    TextButton(enabled = !busy, onClick = {
                                        launchChange {
                                            withContext(Dispatchers.IO) {
                                                GalaxyReviews.lock.withLock {
                                                    check(session.read() == p && session.readRun(shown.run) == shown)
                                                    val actor = requireNotNull(store.awaitLoaded().getAssistantById(assistant.id))
                                                    check(actor.enableMemory && actor.memoryId == library)
                                                    withContext(NonCancellable) {
                                                        if (shown.run != p.run) {
                                                            session.undoPastRun(shown, item, merge, repository, service, db)
                                                        } else {
                                                        val restored = if (item.isAtomEdit) {
                                                            db.withTransaction {
                                                                shown.undoReviewedAtomEdit(item, session, merge, repository, service, db, library)
                                                            }
                                                        } else {
                                                            db.withTransaction {
                                                                shown.undoReviewedMergeOrMove(item, session, merge, repository, service, db, library)
                                                            }
                                                        }
                                                        session.saveAfterUndo(restored)
                                                        }
                                                    }
                                                }
                                            }
                                            status = "已恢复原有记忆和归属，未重新发起模型请求"
                                        }
                                    }) { Text("撤回") }
                                }
                            }
                        }
                    }
                }
            }
        return
    }
    val deletion = koinInject<GalaxyRemovalService>()
    var editorOpen by remember(session) { mutableStateOf(false) }
    var name by remember(session) { mutableStateOf(source.name) }
    var deleteStep by remember(session) { mutableIntStateOf(0) }
    var deleteAtoms by remember(session) { mutableStateOf(false) }
    if (editorOpen) SoftwareAlertDialog(
        onDismissRequest = { if (!busy) editorOpen = false },
        title = { Text("编辑星系") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("名称") }) },
        confirmButton = { TextButton(onClick = { launchChange {
            withContext(Dispatchers.IO) { service.rename(library, UniverseActor.User, source.id, name.trim(), source.revision) }
            editorOpen = false
        } }, enabled = !busy && name.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton({ editorOpen = false }, enabled = !busy) { Text("取消") } })
    if (deleteStep > 0) SoftwareAlertDialog(
        onDismissRequest = { if (!busy) deleteStep = 0 },
        title = { Text(if (deleteStep == 1) "移除星系" else "确认" + if (deleteAtoms) "删除" else "解散") },
        text = { Column {
            if (deleteStep == 1) {
                FilterChip(!deleteAtoms, { deleteAtoms = false }, { Text("解散 · 保留原子") })
                FilterChip(deleteAtoms, { deleteAtoms = true }, { Text("删除 · 移除独占原子") })
                Text("其他星系共享的记忆和受保护来源不会删除。")
            } else Text("「${source.name}」将移入最近删除，可恢复。")
        } },
        confirmButton = { TextButton(onClick = {
            if (deleteStep == 1) deleteStep = 2 else launchChange {
                withContext(Dispatchers.IO) { deletion.remove(library, source.id, source.revision, deleteAtoms, assistant.id.toString()) }
                deleteStep = 0; exit("已移入最近删除")
            }
        }, enabled = !busy && !pause && !running) { Text(if (deleteStep == 1) "继续" else "确认") } },
        dismissButton = { TextButton({ deleteStep = 0 }, enabled = !busy) { Text("取消") } })
    // Keep the evidence list as the main surface. The detailed operational
    // receipt is available on demand, rather than competing for the card's
    // measured height. Pending suggestion and error semantics remain intact.
    var detailsOpen by remember(session, p?.run) { mutableStateOf(false) }
    val taskKeys = setOf("galaxy-review/${source.id}")
    val liveSize = currentGalaxySizes(db, library)
    val countLabel = liveSize?.let { "当前 ${it[source.id] ?: 0} 颗星" } ?: "读取星数"
    val fullStatus = if (p?.pauseRequested == true) "本批完成后暂停" else signal?.title ?: p?.label ?: "未整理"
    val disabledReason = if (enabled) null else when {
        !assistant.enableMemory -> "在基础与共享里开启记忆。"
        !assistant.atomizationModelEnabled -> "在原子提取的窗口列表里开启模型处理。"
        source.lockLevel == "FIXED" -> "星系已固定，长按星系可以调整。"
        else -> "星系已归档。"
    }
    val staleNotes = if (result != null) ((p?.notes?.size ?: 0) - changes.size).coerceAtLeast(0) else 0
    val issues = buildList {
        if (p != null) {
            if (p.oversizedIds.isNotEmpty()) add("${p.oversizedIds.size} 颗未发送")
            val incomplete = (p.outputDeferredIds - p.oversizedIds).size
            if (incomplete > 0) add("$incomplete 项未完成")
            if (p.uncertainRoomIds.isNotEmpty()) add("${p.uncertainRoomIds.size} 项写入待核")
            if (p.historyInvalidatedIds.isNotEmpty()) add("${p.historyInvalidatedIds.size} 项旧记录待核")
            if (p.uncertainWork != null || p.scopedLedgerHold != null) add("上一批待处理")
        }
        if (staleNotes > 0) add("$staleNotes 条建议已失效")
        if (disabledReason != null) add("当前不可整理")
    }
    val compactStage = when (p?.stageIndex) {
        1 -> "核对账本"
        2 -> "汇总星系账本"
        3 -> "整理结束"
        else -> "整理原子"
    }
    val compactStatus = when {
        readFailed -> "读取失败"
        !loaded -> "读取中"
        p == null -> "未整理"
        p.noModelResult -> "无可核对原子"
        p.pauseRequested -> "本批结束后暂停"
        p.paused -> "已暂停，进度已保存"
        p.failure.isNotBlank() -> "等待继续"
        p.done && (p.outputDeferredIds.isNotEmpty() || p.historyInvalidatedIds.isNotEmpty() || p.uncertainRoomIds.isNotEmpty()) -> "部分完成"
        p.done -> "已完成"
        signal?.checking == true -> "核对进度"
        signal?.active == true -> "运行中"
        else -> "待继续"
    }
    if (detailsOpen) SoftwareAlertDialog(
        onDismissRequest = { detailsOpen = false },
        title = { Text("整理详情", Modifier.testTag("memory.review.details.page")) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(fullStatus, Modifier.testTag("memory.review.status.full"))
                if (p != null) {
                    val stages = p.stageLabels.toMutableList()
                    if (staleNotes > 0 && changes.isEmpty()) stages[0] = "原子待复核"
                    Text(stages.joinToString(" · "), style = MaterialTheme.typography.labelMedium)
                    Text(p.workCountLabel,
                        Modifier.testTag("memory.review.fullWorkCount"), style = MaterialTheme.typography.bodySmall)
                    p.batchTiming.observedLabel()?.let {
                        Text(it, Modifier.testTag("memory.review.observedTiming"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    p.reuseReceiptLabel?.let {
                        Text(it, Modifier.testTag("memory.review.reuseReceipt"), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (p.wholeLibrary) Text("本轮范围：整库全量", Modifier.testTag("memory.review.currentScope"))
                    else if (p.fullReview) Text("本轮范围：本星系全量", Modifier.testTag("memory.review.currentScope"))
                    if (p.oversizedIds.isNotEmpty()) Text(
                        "有 " + p.oversizedIds.size + " 颗未送模型（上下文或输出上限不足），已继续其余记忆。调整记忆模型的上下文/输出上限后可复核。条目：" +
                            p.oversizedIds.take(8).joinToString { it.takeLast(8) })
                    if ((p.outputDeferredIds - p.oversizedIds).isNotEmpty()) Text(
                        if (p.uncertainRoomIds.isNotEmpty())
                            "${p.outputDeferredIds.size} 项待复核，其中 ${p.uncertainRoomIds.size} 项可能已有本地改动。账本和总决策暂不更新。"
                        else "${p.outputDeferredIds.size} 项输出未完成，记忆保持原状，账本和总决策暂不更新。",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("memory.review.outputDeferred"))
                    if (p.failure.isNotBlank()) Text(p.failure, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("memory.review.failure"))
                    if (staleNotes > 0) Text("有 $staleNotes 条建议已失效，不能提交；可单独重新核对",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // These retain their original independently authorized actions.
                    ReviewRetentionAuditCard(p, onOpenAtomArchive = { detailsOpen = false; openAtoms() })
                    GalaxyReviewUsageReceipt(session, p)
                }
                disabledReason?.let { Text(it) }
            }
        },
        confirmButton = { TextButton({ detailsOpen = false }) { Text("收起详情") } },
    )
    GalaxyPageFrame(source.name, ::close, modifier = travel, titleMaxLines = 2,
        info = {
            IconButton({ name = source.name; editorOpen = true }, enabled = !busy) { Icon(HugeIcons.Edit01, "编辑") }
            IconButton({ deleteStep = 1 }, enabled = !busy && !pause && !running) { Icon(HugeIcons.Delete01, "删除") }
            IconButton({ history = true }, enabled = !busy) { Icon(HugeIcons.Clock01, "历史") }
        },
        content = {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.fillMaxWidth().testTag("memory.review.compactStatus"),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(countLabel, Modifier.testTag("memory.review.liveCount"),
                                style = MaterialTheme.typography.titleMedium)
                            Box(Modifier.testTag("memory.review.status")) {
                                MemoryWorkStatusLabel("$compactStage · $compactStatus",
                                    assistant.id.toString(), library, taskKeys, signal?.active == true,
                                    color = if (p?.failure?.isNotBlank() == true) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (p != null || disabledReason != null) ReviewIconAction(HugeIcons.InformationCircle, "整理详情",
                            modifier = Modifier.testTag("memory.review.details.open"), onClick = { detailsOpen = true })
                    }
                    if (p != null) {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text((if (p.done) "上轮复核" else "本轮复核") + " · ${p.processedStart}/${p.ids.size} 项",
                                Modifier.testTag("memory.review.workCount"), style = MaterialTheme.typography.bodySmall)
                            Text(if (p.bindingLedger) "账本 ${p.ledgerCursor}/${p.ledgerIds.size} 颗"
                                else "${p.completed}/${p.total} 批",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!p.readyForDecision) LinearProgressIndicator(progress = {
                            if (p.bindingLedger) p.ledgerCursor.toFloat() / p.ledgerIds.size.coerceAtLeast(1)
                            else p.completed.toFloat() / p.total.coerceAtLeast(1)
                        }, modifier = Modifier.fillMaxWidth())
                    }
                    if (issues.isNotEmpty()) Text(issues.joinToString(" · "),
                        Modifier.testTag("memory.review.warning"), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (readFailed) TextButton({ retryRead++ }) { Text("进度读取失败，点此重试") }
                if (busy || result == null || !loaded && !readFailed) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (changes.isEmpty() && attention.isEmpty()) {
                    // The start controls may scroll on accessibility-sized displays.
                    // When suggestions exist, this configuration is not shown.
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (p == null || p.done) GalaxyReviewScopePicker(reviewMode, loaded && !busy && enabled,
                            libraryBusy = running) { reviewMode = it }
                        disabledReason?.let { Text(it) }
                    }
                } else {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("memory.review.pendingList"),
                        verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 6.dp)) {
                        if (changes.isNotEmpty()) item(key = "pending-actions") {
                            FlowRow(Modifier.fillMaxWidth().testTag("memory.review.pendingHeading"),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("待审 ${actionable.size}", Modifier.padding(vertical = 12.dp),
                                    style = MaterialTheme.typography.titleSmall)
                                if (changes.size > actionable.size) Text("待核 ${changes.size - actionable.size}", Modifier.padding(vertical = 12.dp),
                                    style = MaterialTheme.typography.labelMedium)
                                ReviewIconAction(HugeIcons.Refresh01,
                                    if (chosen.isNotEmpty()) "所选保留原状" else if (actionable.size < changes.size) "保留可处理项" else "全部保留原状",
                                    modifier = Modifier.testTag("memory.review.retainSelected"),
                                    onClick = {
                                        val shown = p ?: return@ReviewIconAction
                                        val ids = actionable.mapTo(hashSetOf()) { it.atom.id }.let { eligible ->
                                            if (chosen.isEmpty()) eligible else chosen.intersect(eligible)
                                        }
                                        launchChange { withContext(Dispatchers.IO) { GalaxyReviews.lock.withLock {
                                            session.retainProposals(shown, ids)
                                        } }; chosen = emptySet() }
                                    }, enabled = !busy && actionable.any { chosen.isEmpty() || it.atom.id in chosen })
                                val allChosen = bulk.isNotEmpty() && chosen.containsAll(bulk)
                                Checkbox(checked = allChosen, onCheckedChange = { chosen = if (allChosen) emptySet() else bulk },
                                    enabled = !busy && bulk.isNotEmpty(), modifier = Modifier.testTag("memory.review.selectAll")
                                        .semantics { contentDescription = if (allChosen) "取消全选" else "全选" })
                            }
                        }
                        items(changes.size, key = { changes[it].atom.id }) { i ->
                            val original = changes[i]
                            val proposal = draftProposal(original)
                            val atom = proposal.atom
                            val id = atom.id
                            val canSelect = !busy
                            val toggleCandidate: () -> Unit = {
                                if (original.unverifiedSynthesis) {
                                    if (unverifiedSynthesisReady(original, proposal)) chosen = if (id in chosen) emptySet() else setOf(id)
                                } else {
                                    val ordinary = chosen - changes.filter { it.unverifiedSynthesis }.map { it.atom.id }.toSet()
                                    chosen = if (id in ordinary) ordinary - id else ordinary + id
                                }
                            }
                            Row(Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .testTag("memory.review.pendingCard." + id)
                                .combinedClickable(enabled = canSelect, onClick = toggleCandidate)
                                .padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                // An actual independently tappable checkbox cannot
                                // dispatch the adjacent edit/retain/delete actions.
                                Checkbox(id in chosen, onCheckedChange = { toggleCandidate() }, enabled = canSelect,
                                    modifier = Modifier.testTag("memory.review.select." + id))
                                Column(Modifier.padding(start = 10.dp)) {
                                    if (proposal.differentMentionTimes) {
                                        Text("提及时间不同，请单独核对", style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary)
                                        Text(remember(proposal) { proposal.mentionTimes() },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(atom.statement, style = MaterialTheme.typography.bodyMedium)
                                    atom.sourceExcerpt?.takeIf { it.isNotBlank() && it != atom.statement }?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(when {
                                        proposal.splitPieces.isNotEmpty() -> "建议拆成两条（原话各自保留）\n" + proposal.splitPieces.joinToString("\n") {
                                            it.interpretation + " · 原话：" + it.quote
                                        }
                                        proposal.note().isCompoundEdit -> listOfNotNull(
                                            proposal.rewrite?.let { "改写 · " + it },
                                            proposal.tags?.let { "标签 · " + it.joinToString("、") },
                                            proposal.move?.let { "移到「" + it.name + "」，保留其他归属" }).joinToString("\n")
                                        proposal.retireReason != null -> "建议删除 · " + proposal.retireReason
                                        proposal.rewrite != null -> "建议改为 · " + proposal.rewrite
                                        proposal.move != null -> "移到「" + proposal.move.name + "」，保留其他归属"
                                        proposal.unverifiedSynthesis -> "未能核实，未改记忆 · 仅可逐条编辑核验或保留原条"
                                        proposal.donors.isNotEmpty() -> "建议统合 " + (1 + proposal.allDonors.size) + " 条 · " + proposal.mergeSummary
                                        proposal.merge != null && proposal.mergeSummary != null ->
                                            "建议统合 · " + proposal.mergeSummary + "\n保留原话与来源 · " + proposal.merge.statement
                                        proposal.merge != null -> "保留双方原文与来源，合并这条记忆\n" + proposal.merge.statement
                                        else -> "将「" + atom.tags.joinToString("、") + "」改成「" +
                                            proposal.tags.orEmpty().joinToString("、") + "」"
                                    }, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                                    if (proposal.donors.isNotEmpty() || proposal.unverifiedSynthesis) GroupReviewEvidence(proposal)
                                    if (!locallyActionable(original)) Text("可先选择，本批核对后再提交",
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    ReviewIconAction(HugeIcons.Refresh01, "保留原条", onClick = {
                                        val displayed = p ?: return@ReviewIconAction
                                        launchChange { withContext(Dispatchers.IO) { GalaxyReviews.lock.withLock {
                                            val live = requireNotNull(session.read())
                                            check(live.run == displayed.run && live.notes.any { it == original.note() })
                                            session.retainProposals(live, setOf(id))
                                        } } }
                                    }, enabled = !busy && locallyActionable(original), modifier = Modifier.testTag("memory.review.retain." + id))
                                    ReviewIconAction(HugeIcons.Delete01, "删除记忆", onClick = {
                                        pendingDelete = original
                                        deleteTarget = if (original.allDonors.isEmpty()) original.atom.id else null
                                    }, enabled = !busy && locallyActionable(original),
                                        modifier = Modifier.testTag("memory.review.delete." + id),
                                        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error))
                                    if (!original.note().isCompoundEdit && (original.donors.isEmpty() || original.unverifiedSynthesis) && (original.move != null || original.retireReason != null || original.rewrite != null ||
                                        original.merge != null || (original.tags != null && original.merge == null))
                                    ) ReviewIconAction(HugeIcons.Edit01, "编辑候选", onClick = {
                                        editingProposal = original
                                        val draft = drafts[original]
                                        editText = if (original.unverifiedSynthesis) draft?.text.orEmpty() else draft?.text ?: original.retireReason ?: original.rewrite ?: original.mergeSummary ?:
                                            original.merge?.let { listOf(original.atom.statement, it.statement).distinct().joinToString("\n") }
                                            ?: original.tags.orEmpty().joinToString("、")
                                        editMove = draft?.move ?: original.move
                                    }, enabled = !busy, modifier = Modifier.testTag("memory.review.edit." + id))
                                    }
                                }
                            }
                        }
                        if (attention.isNotEmpty()) {
                            item(key = "attention-header") {
                                Row(Modifier.fillMaxWidth().testTag("memory.review.attention"),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("待复核原子 ${attention.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                    TextButton(openAtoms) { Text("查看档案") }
                                }
                            }
                            items(attentionPage.size, key = { "attention/" + attentionPage[it] }) { i ->
                                val id = attentionPage[i]
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainer).padding(12.dp)
                                    .testTag("memory.review.attention." + id), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(attention.getValue(id), color = MaterialTheme.colorScheme.primary,
                                        style = MaterialTheme.typography.labelMedium)
                                    Text(attentionStatements?.get(id) ?: if (attentionStatements == null) "读取当前记忆…"
                                        else "当前原话不可核验", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                            if (attentionPage.size < attention.size) item(key = "attention-more") {
                                TextButton({ attentionLimit += 40 }) { Text("显示更多") }
                            }
                        }
                    }
                }
            }
        },
        controls = {
            val count = picked.count { it.retireReason != null }
            FlowRow(Modifier.fillMaxWidth().testTag("memory.review.controls"),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FilledTonalButton(modifier = Modifier.testTag("memory.review.continue"), enabled = loaded && result != null && !busy && signal?.checking != true && (pause || enabled && when {
                p == null -> reviewMode.canStartWhileLibraryBusy(running) && (reviewMode.whole || page.isNotEmpty())
                p.done -> changes.isEmpty() && reviewMode.canStartWhileLibraryBusy(running)
                else -> true
            }), onClick = {
                if (p == null || p.done) {
                    if (reviewMode.full) confirmWhole = true else startReview()
                } else if (p.paused && (p.uncertainWork != null || p.scopedLedgerHold != null)) {
                    confirmUncertain = true
                } else launchChange {
                    withContext(Dispatchers.IO) { session.pause(p.run, pause && !p.pauseRequested, home) }
                }
            }) { Text(when {
                p == null || p.done -> "更新"
                p.pauseRequested -> "继续"
                pause -> "暂停"
                signal?.checking == true -> "请稍候"
                else -> "继续"
            }) }
            if (p?.done == true && staleIds.isNotEmpty()) FilledTonalButton(
                modifier = Modifier.testTag("memory.review.retryStale"), enabled = loaded && result != null && !busy && enabled && !running && changes.isEmpty(),
                onClick = { confirmStale = true }) { Text("复核失效建议") }
            if (changes.isNotEmpty()) FilledTonalButton(
                modifier = Modifier.testTag("memory.review.submit"),
                enabled = p != null && loaded && result != null && enabled && !busy && picked.isNotEmpty() && submissionReady &&
                    pickedOriginals.all(::locallyActionable),
                onClick = {
                    val selection = pickedOriginals.map { it to draftProposal(it) }
                    if (selection.any { it.second.splitPieces.isNotEmpty() || it.second.retireReason != null || it.second.donors.isNotEmpty() || p?.fullReview == true && it.second.merge != null }) confirmSelection = selection
                    else submitCandidates(selection)
                }
            ) {
                Icon(HugeIcons.Tick01, "提交", Modifier.size(19.dp))
                Spacer(Modifier.width(5.dp))
                Text("${picked.size}" + if (count > 0) " · 删除 $count 条" else "")
            }
            }
        })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewIconAction(
    image: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, modifier = modifier, enabled = enabled, colors = colors) {
            Icon(image, contentDescription = label, modifier = Modifier.size(21.dp))
        }
    }
}

internal fun String.reviewWaitReason(): String? = when {
    contains("等待同库任务") -> "另一项整理正在用这份记忆库，轮到这里时会自动继续。"
    contains("等待自动重试") -> "这一批还没完成。已保存进度，稍后从这里重试。"
    contains("已中断") -> "后台任务已停止，点继续整理可从上次保存处接着做。"
    else -> null
}

@Composable
internal fun MemoryNotice(message: String, consumed: () -> Unit) {
    if (message.isBlank()) return
    val toaster = me.rerere.rikkahub.ui.context.LocalToaster.current
    LaunchedEffect(message) {
        toaster.show(message)
        consumed()
    }
}

@Composable
internal fun MemoryResult(label: String, file: MemoryFile?, tag: String, expanded: Boolean = false) {
    var open by remember(tag) { mutableStateOf(expanded) }
    val body = remember(file) { file?.body.orEmpty().trim() }
    Surface(Modifier.fillMaxWidth().testTag(tag), shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (!expanded && body.isNotBlank()) TextButton({ open = !open }) {
                    Text(if (open) "收起" else "查看全部")
                }
            }
            file?.let {
                Text(java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,
                    java.text.DateFormat.SHORT).format(java.util.Date(it.updatedAt)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            }
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(body.ifBlank { "待生成" }, style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

internal class ArchiveActions {
    var searchOpen by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    fun closeSearch() { searchQuery = ""; searchOpen = false }
    var selectedCount by mutableIntStateOf(0)
    var allSelected by mutableStateOf(false)
    var onToggleAll by mutableStateOf<(() -> Unit)?>(null)
    var onCancelSelection by mutableStateOf<(() -> Unit)?>(null)
    var selectionActions by mutableStateOf<(@Composable () -> Unit)?>(null)
    var actions by mutableStateOf<Pair<() -> Unit, () -> Unit>?>(null)
}

@Composable
private fun ArchiveBindings(header: ArchiveActions, enabled: Boolean, trash: () -> Unit, add: () -> Unit) {
    val remove by androidx.compose.runtime.rememberUpdatedState(trash)
    val create by androidx.compose.runtime.rememberUpdatedState(add)
    androidx.compose.runtime.DisposableEffect(header, enabled) {
        header.actions = if (enabled) Pair({ remove() }, { create() }) else null
        onDispose { header.actions = null }
    }
}
