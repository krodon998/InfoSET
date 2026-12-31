package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.sync.withMigrationGuard
import android.content.Context
import androidx.work.*
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.provider.providers.openai.isOfficialOpenAI
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

@Serializable
private data class WindowReviews(val rows: List<WindowReview> = emptyList())

internal fun Settings.reviewRoutes(): List<Pair<ProviderSetting.OpenAI, Model>> =
    providers.filterIsInstance<ProviderSetting.OpenAI>().flatMap { p -> p.models.filter {
        it.backgroundReviewWindow in DiscountWindow.windows && DiscountWindow.eligible(p, it)
    }.map { p to it } }

internal object DiscountReviewQueue {
    private val lock = Mutex()
    val rows = MutableStateFlow<List<WindowReview>>(emptyList())
    private val book = UUID.nameUUIDFromBytes("official-background-review-v1".toByteArray())
    private fun store(c: Context) = EncryptedSnapshotStore(File(c.noBackupFilesDir, "official-reviews"), WindowReviews.serializer())
    private fun read(c: Context) = try { store(c).read(book).rows }
        catch (_: java.io.FileNotFoundException) { emptyList() }
    private fun write(c: Context, list: List<WindowReview>) { store(c).write(book, WindowReviews(list)); rows.value = list }
    private fun enqueue(c: Context, j: WindowReview, delaySeconds: Long = 0) {
        if (j.terminal || j.state == "PAUSED") return
        val request = OneTimeWorkRequestBuilder<DiscountTaskReviewWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setInputData(workDataOf("job" to j.id, "cycle" to j.cycle)).build()
        WorkManager.getInstance(c).enqueueUniqueWork("official-review/${j.id}/${j.cycle}", ExistingWorkPolicy.KEEP, request)
    }
    suspend fun recover(c: Context, restored: Boolean) = withContext(Dispatchers.IO) {
        lock.withLock {
            val all = read(c)
            if (restored) write(c, all.map { if (it.terminal) it else it.copy(state="RESTORED", result="") })
            else { rows.value = all; all.forEach { enqueue(c, it) } }
        }
    }
    suspend fun start(c: Context, task: TaskEntity, p: ProviderSetting.OpenAI, m: Model, budget: Double) =
        withContext(Dispatchers.IO) { lock.withLock {
            require(task.ownerId == INFOSET_USER_ACTOR_ID && task.deletedAt == null && task.archivedAt == null && task.completedAt == null)
            require(DiscountWindow.eligible(p,m) && m.backgroundReviewWindow in DiscountWindow.windows)
            val quote = requireNotNull(DiscountWindow.quote(m, DiscountWindow.input(task)))
            require(ReviewDispatch.withinBudget(quote,budget))
            val list = read(c)
            require(list.none { it.owner == task.ownerId && it.task == task.id && it.source == task.fixedReviewScheduleStamp() &&
                it.state != "REJECTED" && !(it.state == "CANCELLED" && it.remote == null) }) {
                "此版本的待办已有分析记录，不重复提交。"
            }
            require(list.none { !it.terminal && it.task == task.id && it.owner == task.ownerId }) { "请先完成或取消当前后台分析。" }
            val j = WindowReview(UUID.randomUUID().toString(), task.ownerId, task.id, task.fixedReviewScheduleStamp(),
                p.id.toString(), m.id.toString(), m.modelId, DiscountWindow.configuration(p,m), DiscountWindow.access(p),
                requireNotNull(m.backgroundReviewWindow), DiscountWindow.cap(m), budget, System.currentTimeMillis(),reservedUSD=quote)
            write(c, list + j); enqueue(c,j)
        } }
    suspend fun cancel(c: Context, id: String) = withContext(Dispatchers.IO) { lock.withLock {
        val list = read(c); val j = list.firstOrNull { it.id == id && !it.terminal } ?: return@withLock
        // Don't start a second worker beside an in-flight CREATE. The receipt merge sees this flag.
        val next = when {
            j.state == "READY" && j.remote == null -> j.copy(state="CANCELLED", cancel=true)
            j.remote == null -> j.copy(cancel=true)
            else -> j.copy(state="WAITING", cancel=true, cycle=j.cycle+1)
        }
        write(c,list.map { if (it.id == id) next else it }); enqueue(c,next)
    } }
    suspend fun resume(c: Context, id: String) = withContext(Dispatchers.IO) { lock.withLock {
        val all = read(c); val j = all.firstOrNull { it.id == id && it.state == "PAUSED" && it.remote != null } ?: return@withLock
        val next = j.copy(state="WAITING", cycle=j.cycle+1)
        write(c,all.map { if (it.id == id) next else it }); enqueue(c,next)
    } }
    suspend fun current(c: Context,id: String,cycle: Int) = lock.withLock {
        read(c).firstOrNull { it.id == id && it.cycle == cycle && !it.terminal && it.state != "PAUSED" }
    }
    suspend fun claimCreate(c: Context,j: WindowReview): Boolean = lock.withLock {
        val all = read(c)
        val row = all.firstOrNull { it.id == j.id && it.cycle == j.cycle } ?: return@withLock false
        if (!ReviewDispatch.claimable(row.state,row.remote,row.cancel)) return@withLock false
        write(c,all.map { if(it.id == row.id) row.copy(state="SENDING") else it })
        true
    }
    suspend fun change(c: Context, j: WindowReview, update: (WindowReview)->WindowReview): WindowReview? = lock.withLock {
        val all = read(c); val current = all.firstOrNull { it.id == j.id && it.cycle == j.cycle && !it.terminal } ?: return@withLock null
        val n = update(current)
        write(c,all.map { if (it.id == n.id) n else it })
        if (n.cycle != current.cycle) enqueue(c,n,if (n.cancel && !current.cancel) 0 else 180)
        n
    }
}

/** No project override, redirect, alternate URL, generic interceptors or replayable create body. */
internal object WindowWire {
    private val client = OkHttpClient.Builder().withMigrationGuard().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(40,TimeUnit.SECONDS).build()
    fun call(key: String, op: WindowOp, j: WindowReview, input: String, http: Call.Factory = client): Pair<Int, JsonObject?> {
        val base = "https://api.openai.com/v1/responses"
        require(op == WindowOp.CREATE && j.remote == null || DiscountWindow.validId(j.remote))
        val req = Request.Builder().url(when (op) {
            WindowOp.CREATE -> base; WindowOp.POLL -> "$base/${j.remote}"; WindowOp.CANCEL -> "$base/${j.remote}/cancel"
            else -> error("not a network operation")
        }).header("Authorization","Bearer $key")
        if (op != WindowOp.POLL) {
            val bytes = (if (op == WindowOp.CREATE) DiscountWindow.request(j,input).toString() else "{}").toByteArray()
            req.post(object : RequestBody() {
                override fun contentType() = "application/json".toMediaType()
                override fun contentLength() = bytes.size.toLong()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
            })
        }
        return http.newCall(req.build()).execute().use {
            val body = if (it.isSuccessful) it.peekBody(1_048_576).string() else ""
            it.code to (runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull())
        }
    }
}

class DiscountTaskReviewWorker(c: Context, params: WorkerParameters): CoroutineWorker(c,params), KoinComponent {
    private val settings by inject<SettingsStore>()
    private val database by inject<AppDatabase>()
    override suspend fun doWork(): Result = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { doGuardedWork() }

    private suspend fun doGuardedWork(): Result = withContext(Dispatchers.IO) {
        val c = applicationContext
        val id = inputData.getString("job") ?: return@withContext Result.failure()
        val j = DiscountReviewQueue.current(c,id,inputData.getInt("cycle",-1)) ?: return@withContext Result.success()
        val repo = TaskRepository(database.taskDao())
        val s = settings.awaitLoaded()
        val p = s.providers.filterIsInstance<ProviderSetting.OpenAI>().singleOrNull { it.id.toString() == j.provider }
        val bound = p != null && p.enabled && p.useResponseApi && p.isOfficialOpenAIForReview() && DiscountWindow.access(p) == j.access
        val m = p?.models?.singleOrNull { it.id.toString() == j.modelRecord }
        val task = repo.readOwned(j.owner,j.task)
        fun allowed(row: TaskEntity?, provider: ProviderSetting.OpenAI?, model: Model?): Boolean =
            provider != null && model != null && DiscountWindow.sourceValid(row,j) && DiscountWindow.eligible(provider,model) &&
                model.backgroundReviewWindow == j.window && DiscountWindow.configuration(provider,model) == j.configuration &&
                DiscountWindow.quote(model, DiscountWindow.input(requireNotNull(row)))?.let { it <= j.approvedUSD } == true
        val op = DiscountWindow.decision(j,allowed(task,p,m),bound)
        suspend fun stop(state: String) { DiscountReviewQueue.change(c,j) { it.copy(state=state) } }
        when (op) {
            WindowOp.NONE -> Unit
            WindowOp.PAUSE -> stop("PAUSED")
            WindowOp.UNKNOWN -> stop("UNCONFIRMED")
            WindowOp.LOCAL_CANCEL -> stop("CANCELLED")
            WindowOp.CREATE, WindowOp.POLL, WindowOp.CANCEL -> {
                if (op == WindowOp.CREATE) {
                    if (!DiscountReviewQueue.claimCreate(c,j)) return@withContext Result.success()
                }
                try {
                    var (code, body) = WindowWire.call(requireNotNull(p).apiKey,op,j,
                        if (op == WindowOp.CREATE) DiscountWindow.input(requireNotNull(task)) else "")
                    if (op == WindowOp.CANCEL && code in listOf(400,409)) {
                        // Already terminal is a race, not evidence of successful cancellation.
                        val queried = WindowWire.call(requireNotNull(p).apiKey,WindowOp.POLL,j,""); code=queried.first; body=queried.second
                    }
                    val response = body
                    if (code !in 200..299 || response == null) {
                        if (op == WindowOp.CREATE) stop(if (code in listOf(400,401,403,404,422,429)) "REJECTED" else "UNCONFIRMED")
                        else if (code in listOf(404,410)) stop("EXPIRED")
                        else if (code == 401 || code == 403) stop("PAUSED")
                        else later(c,j)
                        return@withContext Result.success()
                    }
                    val remote = (response["id"] as? JsonPrimitive)?.contentOrNull
                    if (!DiscountWindow.validId(remote) || j.remote != null && j.remote != remote) {
                        stop("UNCONFIRMED"); return@withContext Result.success()
                    }
                    // Persist ID before reading mutable source/result; a restart now does GET, never another POST.
                    val attached = DiscountReviewQueue.change(c,j) { it.copy(remote=remote,state="WAITING") }
                        ?: return@withContext Result.success()
                    val now = settings.awaitLoaded()
                    val fresh = now.providers.filterIsInstance<ProviderSetting.OpenAI>().singleOrNull { it.id.toString() == j.provider }
                    val visible = allowed(repo.readOwned(j.owner,j.task),fresh,fresh?.models?.singleOrNull { it.id.toString() == j.modelRecord })
                    DiscountReviewQueue.change(c,attached) { live ->
                        val n = DiscountWindow.receipt(live,response,visible && !live.cancel)
                        if (n.terminal) n else if (n.cycle >= 360) n.copy(state="PAUSED")
                        else n.copy(cycle=n.cycle+1, cancel=n.cancel || !visible)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    val live = DiscountReviewQueue.current(c,j.id,j.cycle)
                    if (live?.remote != null) later(c,live)
                    else if (op == WindowOp.CREATE) stop("UNCONFIRMED") else later(c,j)
                }
            }
        }
        Result.success()
    }
    private suspend fun later(c: Context, j: WindowReview) {
        DiscountReviewQueue.change(c,j) {
            if (it.cycle >= 360) it.copy(state="PAUSED") else it.copy(state="WAITING",cycle=it.cycle+1)
        }
    }
}

private fun ProviderSetting.OpenAI.isOfficialOpenAIForReview(): Boolean = isOfficialOpenAI() && customHeaders.isEmpty()
