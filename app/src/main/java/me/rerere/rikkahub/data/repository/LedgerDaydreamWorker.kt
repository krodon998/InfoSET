package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.utils.JsonInstant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.uuid.Uuid

internal fun enqueueLedgerDaydream(context: Context, library: String, owner: Uuid, retry: Boolean = false) {
    val request = OneTimeWorkRequestBuilder<LedgerDaydreamWorker>()
        .setInputData(workDataOf("library" to library, "owner" to owner.toString(), "retry" to retry))
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(
        "ledger-daydream/$library/$owner", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
}

/** Durable pull receipts are written in the same transaction as the new canonical file.
 * Do not automatically replay a model step left in-flight by process death. */
class LedgerDaydreamWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params), KoinComponent {
    private val db by inject<AppDatabase>()
    private val store by inject<SettingsStore>()
    private val atoms by inject<AtomicMemoryRepository>()
    private val galaxies by inject<MemoryGalaxyRepository>()
    private val scheduler by inject<MemoryConsolidationScheduler>()

    override suspend fun doWork(): Result = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { doGuardedWork() }

    private suspend fun doGuardedWork(): Result {
        val library = inputData.getString("library") ?: return Result.failure()
        val owner = inputData.getString("owner") ?: return Result.failure()
        val id = runCatching { Uuid.parse(owner) }.getOrNull() ?: return Result.failure()
        val audit = db.daddyHomeDao()
        val retry = inputData.getBoolean("retry", false)
        val pending = audit.daydreamReceipts(library, owner).filter { it.result in setOf("PENDING", "RUNNING", "WAITING") }
        if (pending.isEmpty()) return Result.success()
        val live = store.awaitLoaded().getAssistantById(id)
        if (live == null || live.memoryId != library || !live.enableMemory || !live.atomizationModelEnabled || !live.autoConsolidateMemory) {
            // The imported data remains local when its model/automatic permissions are off.
            return Result.success()
        }
        for (event in pending) {
            if (event.result != "PENDING" && !retry) {
                audit.upsertAuditEvent(event.copy(result = "WAITING"))
                continue
            }
            val ids = runCatching {
                JsonInstant.decodeFromString(ListSerializer(String.serializer()), event.detail.orEmpty()).toSet()
            }.getOrElse { audit.upsertAuditEvent(event.copy(result = "WAITING")); return Result.failure() }
            val assigned = galaxies.observe(library).first().filter { it.status == "ACTIVE" }.flatMapTo(hashSetOf()) { it.atomIds }
            val fresh = atoms.getAtoms(library).filter {
                it.id in ids && it.id !in assigned && it.state == MemoryAtomState.ACTIVE &&
                    it.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE && it.sourceRef == AIRE_LEDGER_LOCAL
            }.mapTo(linkedSetOf()) { it.id }
            audit.upsertAuditEvent(event.copy(result = "RUNNING"))
            try {
                scheduler.afterLedgerPull(library, fresh, id)
                audit.upsertAuditEvent(event.copy(result = "SUCCEEDED"))
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                audit.upsertAuditEvent(event.copy(result = "WAITING"))
                return Result.failure()
            }
        }
        return Result.success()
    }
}
