package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.ai.memoryStamp
import me.rerere.rikkahub.data.ai.tools.HomeToolAccess
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.model.narrationMain
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.ui.hooks.readStringPreference
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.uuid.Uuid

/** Previously approved fixed narration or one explicitly selected owned-task status review.
 * No model, external send, arbitrary tool or MCP replay.
 * TaskEntity remains the scheduling/owner business object. The encrypted record below
 * holds only exact approved payload and occurrence execution cursor/receipt. */
@Serializable
internal data class ScheduledLocalAction(
    val owner: String, val taskId: String, val taskStamp: String, val window: String,
    val body: String, val revision: String, val nextAt: Long, val repeatDays: Int, val zone: String,
    val status: String = "READY", val cancelRequested: Boolean = false,
    val lastOccurrence: Long? = null, val lastResult: String? = null, val lastMessage: String? = null,
    val anchorAt: Long = nextAt,
    val reviewTarget: FixedReviewTarget? = null,
    val lastReview: FixedReviewReceipt? = null,
) {
    val key get() = "$owner/$taskId"
    val terminal get() = status !in setOf("READY", "RUNNING")
    fun messageId(at: Long = nextAt): Uuid = Uuid.parse(UUID.nameUUIDFromBytes(
        ("infoset/" + (if (reviewTarget == null) "fixed-narration" else "fixed-task-review") +
            "/$owner/$taskId/$revision/$at").toByteArray()).toString())
}

@Serializable
internal data class FixedReviewTarget(val taskId: String, val createdAt: Long)

@Serializable
internal enum class FixedReviewStatus(val label: String) {
    ACTIVE("未完成"), COMPLETED("已完成"), ARCHIVED("已归档")
}

@Serializable
internal data class FixedReviewReceipt(
    val id: String, val targetTaskId: String, val occurrence: Long,
    val checkedAt: Long, val status: FixedReviewStatus,
)

/** Exact approved scheduling row; review target binds identity, not its changing status. */
internal fun TaskEntity.fixedReviewScheduleStamp(): String =
    memoryStamp(Json.encodeToString(TaskEntity.serializer(), this))

internal fun FixedReviewTarget.accepts(owner: String, row: TaskEntity?): Boolean =
    row != null && row.ownerId == owner && row.id == taskId && row.createdAt == createdAt && row.deletedAt == null

/** Same owned public task service as the task UI/tool. No details, private vault or model. */
internal suspend fun readScheduledTaskReview(plan: ScheduledLocalAction, tasks: TaskRepository,
    now: () -> Long = System::currentTimeMillis): FixedReviewReceipt? {
    val target = requireNotNull(plan.reviewTarget)
    val row = tasks.readOwned(plan.owner, target.taskId) ?: return null
    if (!target.accepts(plan.owner, row)) return null
    val status = when {
        row.archivedAt != null -> FixedReviewStatus.ARCHIVED
        row.completedAt != null -> FixedReviewStatus.COMPLETED
        else -> FixedReviewStatus.ACTIVE
    }
    return FixedReviewReceipt(plan.messageId().toString(), row.id, plan.nextAt, now(), status)
}

@Serializable
private data class ScheduledLocalActionBook(val plans: Map<String, ScheduledLocalAction> = emptyMap())

internal fun TaskEntity.fixedActionStamp(): String = memoryStamp(
    listOf(ownerId, id, createdAt, title, details, dueAt, creationZone, repeatDays, parentTaskId).joinToString("\u0000")
)
internal fun TaskEntity.matchesFixedAction(plan: ScheduledLocalAction): Boolean =
    ownerId == plan.owner && id == plan.taskId &&
        (if (plan.reviewTarget == null) fixedActionStamp() else fixedReviewScheduleStamp()) == plan.taskStamp &&
        completedAt == null && deletedAt == null && archivedAt == null && parentTaskId == null

internal fun nextFixedOccurrence(at: Long, days: Int, zone: String, now: Long): Long? {
    if (days <= 0) return null
    require(days in 1..365)
    val first = Instant.ofEpochMilli(at).atZone(ZoneId.of(zone)).toLocalDateTime()
    val current = Instant.ofEpochMilli(now).atZone(ZoneId.of(zone)).toLocalDate()
    val gap = java.time.temporal.ChronoUnit.DAYS.between(first.toLocalDate(), current).coerceAtLeast(0)
    var steps = (gap / days).coerceAtLeast(1L)
    var candidate = first.plusDays(steps * days).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
    if (candidate <= now) {
        steps++
        candidate = first.plusDays(steps * days).atZone(ZoneId.of(zone)).toInstant().toEpochMilli()
    }
    return candidate
}

internal enum class FixedMessageAppend { COMMITTED, BUSY, DENIED }

internal fun fixedTaskReviewStatus(plan: ScheduledLocalAction): String {
    val previous = plan.lastReview?.let {
        " · " + it.status.label + "（" + java.time.Instant.ofEpochMilli(it.checkedAt)
            .atZone(ZoneId.of(plan.zone)).format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm")) + " 核对）"
    }.orEmpty()
    return "定时检查待办" + when (plan.status) {
        "READY" -> previous + if (plan.lastResult == "MISSED") " · 上次错过 · 下次待执行" else " · 待执行"
        "RUNNING" -> " · 执行待核"
        "DELIVERED" -> " · 检查完成" + previous
        "MISSED" -> " · 已错过"
        "CANCELLED" -> " · 已取消"
        "DELIVERED_CANCELLED" -> " · 检查完成" + previous + " · 后续取消"
        "PERMISSION_WITHDRAWN" -> " · 授权或目标失效"
        else -> " · 失败待核"
    }
}

internal object ScheduledLocalActions {
    private val lock = Mutex()
    private val bookId = UUID.nameUUIDFromBytes("fixed-local-actions-v1".toByteArray())
    /** UI receives status only, never the prewritten private body. */
    val statuses = MutableStateFlow<Map<String, String>>(emptyMap())
    val reviewReceipts = MutableStateFlow<Map<String, FixedReviewReceipt>>(emptyMap())
    private fun store(context: Context) = EncryptedSnapshotStore(
        File(context.noBackupFilesDir, "fixed-local-actions"), ScheduledLocalActionBook.serializer())
    private fun read(context: Context) = try { store(context).read(bookId) }
        catch (_: java.io.FileNotFoundException) { ScheduledLocalActionBook() }
    private fun updateStatus(book: ScheduledLocalActionBook) {
        statuses.value = book.plans.mapValues { (_, p) ->
            if (p.reviewTarget != null) return@mapValues fixedTaskReviewStatus(p)
            when (p.status) {
                "READY" -> when (p.lastResult) {
                    "DELIVERED" -> "已发送 · 下次待执行"
                    "MISSED" -> "上次错过 · 下次待执行"
                    else -> "定时消息 · 待执行"
                }
                "RUNNING" -> "定时消息 · 执行待核"
                "DELIVERED" -> "定时消息 · 已发送"
                "MISSED" -> "定时消息 · 已错过"
                "CANCELLED" -> "定时消息 · 已取消"
                "DELIVERED_CANCELLED" -> "已发送本次 · 后续取消"
                "PERMISSION_WITHDRAWN" -> "定时消息 · 授权已撤回"
                else -> "定时消息 · 失败待核（不会重发）"
            }
        }
        reviewReceipts.value = book.plans.mapNotNull { (key, p) ->
            p.lastReview?.let { key to it }
        }.toMap()
    }
    private fun write(context: Context, book: ScheduledLocalActionBook) {
        store(context).write(bookId, book)
        updateStatus(book)
    }
    private fun workName(plan: ScheduledLocalAction) = "fixed-action/" + memoryStamp(plan.key + "/" + plan.revision + "/" + plan.nextAt)
    private fun enqueue(context: Context, plan: ScheduledLocalAction) {
        if (plan.terminal || plan.cancelRequested && plan.status != "RUNNING") return
        val request = OneTimeWorkRequestBuilder<ScheduledLocalActionWorker>()
            .setInitialDelay((plan.nextAt - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("key" to plan.key, "revision" to plan.revision, "occurrence" to plan.nextAt))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(plan), ExistingWorkPolicy.KEEP, request)
    }
    suspend fun loadAndRecover(context: Context, restored: Boolean = false) = withContext(Dispatchers.IO) {
        lock.withLock {
            val book = read(context)
            if (restored) {
                // Authorization is device-local, never silently restored with older task data.
                val next = book.copy(plans = book.plans.mapValues { (_, p) ->
                    if (p.terminal) p else p.copy(status = "CANCELLED", cancelRequested = true)
                })
                write(context, next)
                book.plans.values.filterNot { it.terminal }.forEach {
                    WorkManager.getInstance(context).cancelUniqueWork(workName(it))
                }
            } else {
                updateStatus(book)
                book.plans.values.forEach { enqueue(context, it) }
            }
        }
    }
    suspend fun register(context: Context, task: TaskEntity, window: Uuid, body: String, now: Long = System.currentTimeMillis()): ScheduledLocalAction =
        registerPlan(context, task, window, body, null, now)

    suspend fun registerReview(context: Context, task: TaskEntity, window: Uuid,
        target: FixedReviewTarget, now: Long = System.currentTimeMillis()): ScheduledLocalAction =
        registerPlan(context, task, window, "", target, now)

    private suspend fun registerPlan(context: Context, task: TaskEntity, window: Uuid,
        body: String, review: FixedReviewTarget?, now: Long): ScheduledLocalAction =
        withContext(Dispatchers.IO) {
            val due = requireNotNull(task.dueAt) { "先设置待办的执行时间" }
            require(due > now && task.parentTaskId == null && task.completedAt == null &&
                task.archivedAt == null && task.deletedAt == null)
            if (review == null) require(body.isNotBlank() && body.length <= 3000)
            else require(body.isEmpty() && review.taskId.isNotBlank() && review.taskId != task.id)
            val stamp = if (review == null) task.fixedActionStamp() else task.fixedReviewScheduleStamp()
            require((task.repeatDays ?: 0) in 0..365)
            val zone = requireNotNull(task.creationZone)
            ZoneId.of(zone)
            lock.withLock {
                val book = read(context)
                val key = task.ownerId + "/" + task.id
                val old = book.plans[key]
                if (old != null && !old.terminal && old.taskStamp == stamp && old.reviewTarget == review &&
                    old.body == body && old.window == window.toString() && !old.cancelRequested) {
                    enqueue(context, old)
                    return@withLock old
                }
                require(old?.status != "RUNNING") { "当前定时操作待核，不可覆盖" }
                require(book.plans.size < 128 || key in book.plans) { "定时动作数量达到上限" }
                val plan = ScheduledLocalAction(task.ownerId, task.id, stamp, window.toString(),
                    body, UUID.randomUUID().toString(), due, task.repeatDays ?: 0, zone,
                    reviewTarget = review)
                write(context, book.copy(plans = book.plans + (key to plan)))
                old?.let { WorkManager.getInstance(context).cancelUniqueWork(workName(it)) }
                enqueue(context, plan)
                plan
            }
        }

    suspend fun cancel(context: Context, owner: String, taskId: String): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val book = read(context)
            val key = "$owner/$taskId"
            val plan = book.plans[key] ?: return@withLock false
            if (plan.terminal) return@withLock false
            val next = if (plan.status == "RUNNING") plan.copy(cancelRequested = true)
                else plan.copy(status = "CANCELLED", cancelRequested = true)
            write(context, book.copy(plans = book.plans + (key to next)))
            if (plan.status != "RUNNING") WorkManager.getInstance(context).cancelUniqueWork(workName(plan))
            true
        }
    }

    suspend fun current(context: Context, key: String, revision: String, occurrence: Long): ScheduledLocalAction? =
        withContext(Dispatchers.IO) {
            lock.withLock { read(context).plans[key]?.takeIf { it.revision == revision && it.nextAt == occurrence } }
        }

    suspend fun claim(context: Context, plan: ScheduledLocalAction): ScheduledLocalAction? = withContext(Dispatchers.IO) {
        lock.withLock {
            val book = read(context)
            val live = book.plans[plan.key] ?: return@withLock null
            if (live != plan || live.status != "READY" || live.cancelRequested) return@withLock null
            val next = live.copy(status = "RUNNING")
            write(context, book.copy(plans = book.plans + (plan.key to next)))
            next
        }
    }

    suspend fun finish(context: Context, plan: ScheduledLocalAction, result: String, now: Long,
        receipt: String? = null, review: FixedReviewReceipt? = null): ScheduledLocalAction? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val book = read(context)
                val live = book.plans[plan.key] ?: return@withLock null
                if (live.revision != plan.revision || live.nextAt != plan.nextAt || live.terminal) return@withLock null
                if (live.reviewTarget != null && result == "DELIVERED" && review == null) return@withLock null
                if (review != null && (live.status != "RUNNING" || live.reviewTarget?.taskId != review.targetTaskId ||
                    review.occurrence != live.nextAt || review.id != live.messageId().toString())) return@withLock null
                val nextAt = if (!live.cancelRequested && result in setOf("DELIVERED", "MISSED"))
                    nextFixedOccurrence(live.anchorAt, live.repeatDays, live.zone, now) else null
                val actual = if (live.cancelRequested && result == "DELIVERED" && live.reviewTarget == null) "DELIVERED_CANCELLED"
                    else if (live.cancelRequested) "CANCELLED" else result
                val next = live.copy(nextAt = nextAt ?: live.nextAt,
                    status = if (nextAt != null) "READY" else actual,
                    lastOccurrence = live.nextAt, lastResult = actual, lastMessage = receipt,
                    lastReview = review?.takeIf { actual == "DELIVERED" } ?: live.lastReview)
                write(context, book.copy(plans = book.plans + (plan.key to next)))
                if (nextAt != null) enqueue(context, next)
                next
            }
        }
    suspend fun deferBusy(context: Context, plan: ScheduledLocalAction) = withContext(Dispatchers.IO) {
        lock.withLock {
            val book = read(context)
            val live = book.plans[plan.key] ?: return@withLock
            if (live.revision != plan.revision || live.nextAt != plan.nextAt || live.status != "RUNNING") return@withLock
            val next = live.copy(status = if (live.cancelRequested) "CANCELLED" else "READY")
            write(context, book.copy(plans = book.plans + (plan.key to next)))
        }
    }
}

/** Android may defer during sleep; never send old greetings beyond the 30-minute grace. */
class ScheduledLocalActionWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters), KoinComponent {
    private val database by inject<AppDatabase>()
    private val settings by inject<SettingsStore>()
    private val home by inject<DaddyHomeRepository>()
    private val archive by inject<ConversationRepository>()
    private val chat by inject<ChatService>()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val key = inputData.getString("key") ?: return@withContext Result.failure()
        val revision = inputData.getString("revision") ?: return@withContext Result.failure()
        val occurrence = inputData.getLong("occurrence", -1)
        val plan = ScheduledLocalActions.current(applicationContext, key, revision, occurrence) ?: return@withContext Result.success()
        val owner = runCatching { Uuid.parse(plan.owner) }.getOrNull() ?: return@withContext Result.failure()
        val window = runCatching { Uuid.parse(plan.window) }.getOrNull() ?: return@withContext Result.failure()
        val tasks = TaskRepository(database.taskDao())
        val id = plan.messageId()
        suspend fun authorized(): Boolean {
            val current = settings.awaitLoaded()
            val actor = current.getAssistantById(owner) ?: return false
            val task = tasks.readOwned(plan.owner, plan.taskId) ?: return false
            val live = ScheduledLocalActions.current(applicationContext, key, revision, occurrence) ?: return false
            if (actor.isSecretary || current.assistantId != owner || live.cancelRequested || !task.matchesFixedAction(plan) ||
                !HomeToolAccess.enabled(applicationContext, plan.owner) ||
                !home.hasCapability(DaddyCapability.TOOL_EXECUTE) ||
                !home.hasCapability(DaddyCapability.BACKGROUND_WAKE) ||
                !home.hasCapability(DaddyCapability.ARCHIVE_APPEND)) return false
            val trusted = applicationContext.readStringPreference("infoset.primaryConversationIdV2.${plan.owner}")
                ?.let { runCatching { Uuid.parse(it) }.getOrNull() }
            return narrationMain(owner, trusted, archive.observeBranchMetadata(owner).first()) == window
        }
        suspend fun finish(result: String, receipt: String? = null) {
            if (plan.reviewTarget == null && result == "DELIVERED" && plan.repeatDays == 0) {
                val task = tasks.readOwned(plan.owner, plan.taskId)
                if (task != null && task.matchesFixedAction(plan))
                    try { tasks.setCompletedIfUnchanged(task, true) }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { /* Action receipt remains authoritative; no replay. */ }
            }
            ScheduledLocalActions.finish(applicationContext, plan, result, System.currentTimeMillis(), receipt)
        }
        if (plan.terminal) return@withContext Result.success()
        if (plan.reviewTarget != null) {
            val now = System.currentTimeMillis()
            if (now < occurrence) return@withContext Result.retry()
            if (!authorized()) { finish("PERMISSION_WITHDRAWN"); return@withContext Result.success() }
            if (now - occurrence > 30 * 60_000L) { finish("MISSED"); return@withContext Result.success() }
            val claimed = if (plan.status == "RUNNING") plan else
                ScheduledLocalActions.claim(applicationContext, plan) ?: return@withContext Result.success()
            val receipt = try {
                if (!authorized()) null else readScheduledTaskReview(claimed, tasks)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { return@withContext Result.retry() }
            // A read can safely be repeated on process recovery until its single
            // receipt is persisted. Cancel/revoke wins before receipt publication.
            if (receipt == null || !authorized() ||
                !plan.reviewTarget.accepts(plan.owner, tasks.readOwned(plan.owner, plan.reviewTarget.taskId))) {
                finish("PERMISSION_WITHDRAWN")
                return@withContext Result.success()
            }
            // Completion refers only to this fixed review occurrence. Neither the
            // reviewed task nor the original scheduling task's lifecycle is edited.
            ScheduledLocalActions.finish(applicationContext, claimed, "DELIVERED",
                System.currentTimeMillis(), review = receipt)
            return@withContext Result.success()
        }
        if (plan.status == "RUNNING") {
            // After process death, only a matching durable message is proof. Never resend
            // an uncertain dispatch, even if a historical message was deleted meanwhile.
            val committed = archive.getConversationById(window)?.currentMessages?.any { message ->
                message.id == id && message.role == me.rerere.ai.core.MessageRole.ASSISTANT &&
                    message.parts.filterIsInstance<me.rerere.ai.ui.UIMessagePart.Text>().singleOrNull()?.text == plan.body
            } == true
            finish(if (committed) "DELIVERED" else "FAILED_UNVERIFIED", id.toString().takeIf { committed })
            return@withContext Result.success()
        }
        val now = System.currentTimeMillis()
        if (now < occurrence) return@withContext Result.retry()
        if (plan.cancelRequested) { finish("CANCELLED"); return@withContext Result.success() }
        if (!authorized()) { finish("PERMISSION_WITHDRAWN"); return@withContext Result.success() }
        if (now - occurrence > 30 * 60_000L) { finish("MISSED"); return@withContext Result.success() }
        val claimed = ScheduledLocalActions.claim(applicationContext, plan) ?: return@withContext Result.success()
        val result = try {
            if (!authorized()) FixedMessageAppend.DENIED
            else chat.appendScheduledAssistantText(owner, window, id, plan.body, plan.taskId, occurrence) { authorized() }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) {
            // Leave RUNNING for the next process/retry to verify the durable occurrence;
            // never issue a second append on uncertainty.
            return@withContext Result.retry()
        }
        when (result) {
            FixedMessageAppend.COMMITTED -> { finish("DELIVERED", id.toString()); Result.success() }
            FixedMessageAppend.BUSY -> { ScheduledLocalActions.deferBusy(applicationContext, claimed); Result.retry() }
            FixedMessageAppend.DENIED -> { finish("PERMISSION_WITHDRAWN"); Result.success() }
        }
    }
}
