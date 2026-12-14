package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.util.UUID
import kotlin.uuid.Uuid

@Serializable
internal data class AtomCursor(
    val position: Int = 0,
    val anchor: String? = null,
    val status: String = "未开始",
    val pending: List<AtomCandidate> = emptyList(),
    val receipts: List<String> = emptyList(),
    val failures: List<String> = emptyList(),
    val skipped: Int = 0,
    val writing: List<AtomCandidate> = emptyList(),
    val batchKey: String? = null,
)

internal object AtomQueue {
    val revision = MutableStateFlow(0L)
    val lock = Mutex()
    private fun folder(context: Context) = File(context.noBackupFilesDir, "atom-queue")
    private fun handle(actor: Assistant, window: String) =
        UUID.nameUUIDFromBytes("${actor.id}/${actor.memoryId}/$window".toByteArray())

    @Synchronized
    fun read(context: Context, actor: Assistant, window: String): AtomCursor {
        val id = handle(actor, window)
        val dir = folder(context)
        if (!File(dir, "$id.snapshot").exists() && !File(dir, "$id.snapshot.bak").exists()) return AtomCursor()
        return EncryptedSnapshotStore(dir, AtomCursor.serializer()).read(id)
    }

    @Synchronized
    fun save(context: Context, actor: Assistant, window: String, cursor: AtomCursor) {
        EncryptedSnapshotStore(folder(context), AtomCursor.serializer()).write(handle(actor, window), cursor)
        revision.value++
    }

    suspend fun invalidate(context: Context, actor: Assistant, window: String, removed: Set<String>? = null) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (removed == null) {
                    EncryptedSnapshotStore(folder(context), AtomCursor.serializer()).discard(handle(actor, window))
                    revision.value++
                    return@withLock
                }
                val current = read(context, actor, window)
                fun obsolete(row: AtomCandidate) = row.source.substringAfter('#') in removed
                val interrupted = current.writing.any(::obsolete)
                val review = if (interrupted) current.pending + current.writing else current.pending
                if (interrupted || review.any(::obsolete)) {
                    val valid = review.filterNot(::obsolete)
                    save(context, actor, window, current.copy(
                        pending = valid,
                        writing = if (interrupted) emptyList() else current.writing,
                        batchKey = if (interrupted) null else current.batchKey,
                        status = if (valid.isEmpty()) "已处理" else "待审阅",
                    ))
                }
            }
        }
    }

    fun enqueue(context: Context, window: Uuid, force: Boolean = false) {
        val work = OneTimeWorkRequestBuilder<MemoryAtomizationWorker>()
            .setInputData(workDataOf("window" to window.toString(), "flush" to force))
            .build()
        WorkManager.getInstance(
            context
        ).enqueueUniqueWork("atomize/$window", ExistingWorkPolicy.APPEND_OR_REPLACE, work)
    }

    fun sourceText(chat: Conversation, ref: String): String? {
        if (ref.substringBefore('#') != chat.id.toString()) return null
        return chat.currentMessages.firstOrNull {
            it.id.toString() == ref.substringAfter('#') && !it.isPermanentlyDeleted && !it.isHiddenFromTimeline &&
                it.role == MessageRole.USER && !it.isContextCheckpoint
        }?.toText()
    }

    suspend fun finish(
        context: Context,
        actor: Assistant,
        window: String,
        state: AtomCursor,
        archive: ConversationRepository,
        service: AtomMergeService
    ): AtomCursor {
        val key = state.batchKey ?: return state
        var latest: Conversation? = null
        val receipt = service.commitCandidates(actor.memoryId, state.writing, key) { row ->
            val chat = latest ?: requireNotNull(archive.getConversationById(Uuid.parse(window))).also { latest = it }
            check(
                chat.assistantId == actor.id && sourceText(chat, row.source)?.contains(row.statement) == true
            ) { "来源已变化" }
        }
        return state.copy(
            writing = emptyList(),
            batchKey = null,
            receipts = state.receipts + receipt,
            status = if (state.pending.isEmpty()) "已提交" else "待审阅"
        ).also { save(context, actor, window, it) }
    }
}

class MemoryAtomizationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(
    context,
    params
), KoinComponent {
    private val archive by inject<ConversationRepository>()
    private val store by inject<SettingsStore>()
    private val atoms by inject<AtomicMemoryRepository>()
    private val service by inject<AtomMergeService>()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString("window") ?: return@withContext Result.failure()
        val flush = inputData.getBoolean("flush", false)
        AtomQueue.lock.withLock {
            val chat = archive.getConversationById(Uuid.parse(id)) ?: return@withLock Result.success()
            val actor = store.awaitLoaded().getAssistantById(chat.assistantId)
                ?.takeIf { it.enableMemory && it.atomizationEnabled } ?: return@withLock Result.success()
            try {
                var state = AtomQueue.read(applicationContext, actor, id)
                state = AtomQueue.finish(applicationContext, actor, id, state, archive, service)
                val messages = chat.currentMessages
                val keys = messages.map { it.id.toString() }
                val start = resumePosition(keys, state.position, state.anchor)
                if (!flush &&
                    messages.size - start < actor.atomizationInterval.coerceIn(1, 100)) {
                    return@withLock Result.success()
                }
                AtomQueue.save(applicationContext, actor, id, state.copy(status = "提取中"))
                val end = minOf(messages.size, start + 100)
                val index = AtomizationPlan(atoms.getAtoms(actor.memoryId))
                val rows = messages.subList(start, end).flatMap { message ->
                    if (message.role != MessageRole.USER || message.isPermanentlyDeleted || message.isContextCheckpoint ||
                        message.isHiddenFromTimeline) {
                        emptyList()
                    } else {
                        index.candidates(
                            AtomicMemoryRepository.chatSourceRef(id, message.id.toString()),
                            message.toText()
                        )
                    }
                }
                val combined = identifyConflicts((state.pending + rows).distinctBy { it.source to it.statement })
                val auto = combined.filter {
                    it in rows && actor.autoCommitAtoms && !it.conflict && it.action == "create" && it.confidence >= .95
                }.take(200)
                val pending = combined.filter { it.action != "skip" && it !in auto }
                    .filter { AtomQueue.sourceText(chat, it.source)?.contains(it.statement) == true }
                val prepared = state.copy(
                    position = end,
                    anchor = keys.getOrNull(end - 1),
                    pending = pending,
                    status = if (pending.isEmpty()) "已处理" else "待审阅",
                    skipped =
                    state.skipped + rows.count { it.action == "skip" },
                    writing = auto,
                    batchKey = if (auto.isEmpty()) null else UUID.randomUUID().toString()
                )
                AtomQueue.save(applicationContext, actor, id, prepared)
                AtomQueue.finish(applicationContext, actor, id, prepared, archive, service)
                if (end < messages.size) AtomQueue.enqueue(applicationContext, chat.id, true)
                Result.success()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val old = AtomQueue.read(applicationContext, actor, id)
                AtomQueue.save(applicationContext, actor, id, old.copy(
                    status = "处理失败",
                    failures = (old.failures + "${System.currentTimeMillis()} · ${error.javaClass.simpleName}").takeLast(
                        20
                    )
                ))
                if (runAttemptCount < 2) Result.retry() else Result.failure()
            }
        }
    }
}
