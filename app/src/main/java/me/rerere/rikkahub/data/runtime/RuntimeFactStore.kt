package me.rerere.rikkahub.data.runtime

import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.sum
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.ContextBlockSnapshot
import me.rerere.ai.ui.ModelCallEvidence
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.UsageRecordDAO
import me.rerere.rikkahub.data.db.entity.UsageRecordEntity
import me.rerere.rikkahub.utils.JsonInstant

enum class RuntimeBillingSource { SUBSCRIPTION, API_ESTIMATE, API_CREDIT, LOCAL, UNKNOWN }

data class RuntimeUsageFact(
    val recordId: Long,
    val usage: TokenUsage,
    val durationMs: Long,
    val reasoningLevel: String?,
    val prefixRelation: String? = null,
    val prefixSameSegment: Boolean? = null,
    val prefixCommonChars: Int? = null,
    val prefixPreviousChars: Int? = null,
    val prefixCurrentChars: Int? = null,
    val prefixChangeKind: String? = null,
    val prefixSameTools: Boolean? = null,
    val prefixLimited: Boolean? = null,
)

data class RuntimeModelAttemptDetail(
    val id: String,
    val taskId: String,
    val operation: String,
    val conversationId: String?,
    val stepKey: String,
    val sequence: Int,
    val attemptEpoch: Int,
    val providerId: String,
    val providerName: String?,
    val modelId: String,
    val modelName: String,
    val modelDisplayName: String?,
    val configuredModel: String?,
    val actualModel: String?,
    val actualModelEvidenceSource: String?,
    val responseId: String?,
    val fallbackFrom: String?,
    val fallbackTo: String?,
    val status: String,
    val decisionReason: String,
    val fallbackReason: String?,
    val failureReason: String?,
    val reasoningLevel: String?,
    val contextSegmentId: String?,
    val contextBlocks: List<ContextBlockSnapshot>,
    val startedAt: Long,
    val finishedAt: Long?,
    val billingSource: RuntimeBillingSource,
    val estimatedCostMicros: Long?,
    val usage: RuntimeUsageFact?,
)

data class RuntimeTaskDetail(
    val taskId: String,
    val operation: String,
    val conversationId: String?,
    val attempts: List<RuntimeModelAttemptDetail>,
    val totalUsage: TokenUsage?,
    val estimatedCostMicros: Long?,
    val hasUnknownCost: Boolean,
)

data class RuntimeTaskCostSummary(
    val taskId: String,
    val operation: String,
    val startedAt: Long,
    val attemptCount: Int,
    val totalUsage: TokenUsage?,
    val estimatedCostMicros: Long?,
    val hasUnknownCost: Boolean,
)

fun interface RuntimeUsageLink {
    suspend fun linkUsage(attemptId: String, usageRecordId: Long, estimatedCostMicros: Long?, billingSource: RuntimeBillingSource)
}

/**
 * Durable safe call facts. No prompts, tool arguments, credentials or Vault bodies are written here.
 * The auxiliary table lives in the same SQLite file as UsageRecord, so normal DB backup keeps both
 * while avoiding a Room-version collision with parallel product branches.
 */
class RuntimeFactStore(
    private val database: AppDatabase,
    private val usageDao: UsageRecordDAO,
) : RuntimeUsageLink {
    private val schemaLock = Any()

    @Volatile
    private var schemaReady = false

    suspend fun recordAttemptStarted(
        task: RuntimeTaskExecution,
        attempt: ModelAttemptFact,
        providerName: String?,
        modelDisplayName: String?,
    ) = withContext(Dispatchers.IO) {
        writableDb().execSQL(
            """INSERT OR IGNORE INTO runtime_model_attempt_fact (
                id, task_id, operation, conversation_id, step_key, sequence, attempt_epoch,
                provider_id, provider_name, model_id, model_name, model_display_name,
                status, decision_reason, fallback_reason, started_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            arrayOf<Any?>(
                attempt.id, attempt.taskId, task.operation.name, task.conversationId?.toString(),
                attempt.stepKey, attempt.sequence, attempt.attemptEpoch, attempt.providerId,
                providerName, attempt.modelId, attempt.modelName, modelDisplayName,
                attempt.status.name, attempt.decisionReason, attempt.fallbackReason, attempt.startedAt,
            ),
        )
    }

    suspend fun annotateAttempt(
        attemptId: String,
        params: TextGenerationParams,
        configuredModel: String = params.model.modelId,
        fallbackFrom: String? = null,
    ) = withContext(Dispatchers.IO) {
        writableDb().execSQL(
            """UPDATE runtime_model_attempt_fact
               SET reasoning_level = ?, context_segment_id = ?, context_blocks_json = ?,
                   configured_model = ?, fallback_from = ?, fallback_to = ?
               WHERE id = ?""".trimIndent(),
            arrayOf<Any?>(
                params.reasoningLevel.name,
                params.contextSegmentId,
                JsonInstant.encodeToString(params.contextBlocks),
                configuredModel,
                fallbackFrom,
                params.model.modelId.takeIf { fallbackFrom != null },
                attemptId,
            ),
        )
    }

    internal suspend fun annotateDispatchedParameters(attemptId: String, params: TextGenerationParams) = withContext(Dispatchers.IO) {
        writableDb().execSQL(
            "UPDATE runtime_model_attempt_fact SET reasoning_level = ?, context_segment_id = ?, context_blocks_json = ? WHERE id = ?",
            arrayOf<Any?>(params.reasoningLevel.name, params.contextSegmentId, JsonInstant.encodeToString(params.contextBlocks), attemptId),
        )
    }

    suspend fun recordProviderEvidence(
        attemptId: String,
        evidence: ModelCallEvidence,
    ) = withContext(Dispatchers.IO) {
        writableDb().execSQL(
            """UPDATE runtime_model_attempt_fact
               SET configured_model = ?, actual_model = ?, actual_model_evidence_source = ?,
                   response_id = ?, fallback_from = ?, fallback_to = ?
               WHERE id = ?""".trimIndent(),
            arrayOf<Any?>(
                evidence.configuredModel,
                evidence.actualModel,
                evidence.actualModelEvidenceSource,
                evidence.responseId,
                evidence.fallbackFrom,
                evidence.fallbackTo,
                attemptId,
            ),
        )
    }

    suspend fun finishAttempt(
        attemptId: String,
        status: ModelAttemptStatus,
        failureReason: String?,
        finishedAt: Long,
    ) = withContext(Dispatchers.IO) {
        writableDb().execSQL(
            "UPDATE runtime_model_attempt_fact SET status = ?, failure_reason = ?, finished_at = ? WHERE id = ?",
            arrayOf<Any?>(status.name, failureReason, finishedAt, attemptId),
        )
    }

    override suspend fun linkUsage(
        attemptId: String,
        usageRecordId: Long,
        estimatedCostMicros: Long?,
        billingSource: RuntimeBillingSource,
    ) = withContext(Dispatchers.IO) {
        writableDb().execSQL(
            """UPDATE runtime_model_attempt_fact
               SET usage_record_id = ?, estimated_cost_micros = ?, billing_source = ?
               WHERE id = ?""".trimIndent(),
            arrayOf<Any?>(usageRecordId, estimatedCostMicros, billingSource.name, attemptId),
        )
    }

    /** Read the actual prepared provider projection, never re-run recall or consume one-shot slots. */
    internal suspend fun latestChatProjection(conversation: kotlin.uuid.Uuid, owner: kotlin.uuid.Uuid): List<ContextBlockSnapshot> =
        withContext(Dispatchers.IO) {
            writableDb().query(
                """SELECT context_blocks_json FROM runtime_model_attempt_fact
                   WHERE conversation_id = ? AND operation = 'CHAT'
                   AND EXISTS (SELECT 1 FROM conversationentity c
                               WHERE c.id = runtime_model_attempt_fact.conversation_id AND c.assistant_id = ?)
                   AND context_blocks_json IS NOT NULL AND context_blocks_json <> '[]'
                   ORDER BY started_at DESC, sequence DESC, rowid DESC LIMIT 1""".trimIndent(),
                arrayOf(conversation.toString(), owner.toString()),
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.str(0).decodeBlocks() else emptyList()
            }
        }

    /** Ended routing attempts without a linked receipt, not a billed-request count. */
    suspend fun finishedAttemptsWithoutUsage(since: Long): Long = withContext(Dispatchers.IO) {
        writableDb().query(
            """SELECT COUNT(*) FROM runtime_model_attempt_fact a LEFT JOIN usage_record u
                ON u.id = a.usage_record_id WHERE a.started_at >= ? AND a.finished_at IS NOT NULL
                AND u.id IS NULL""".trimIndent(), arrayOf<Any?>(since),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else 0L }
    }

    suspend fun recentTaskCostSummaries(
        since: Long,
        limit: Int = 20,
    ): List<RuntimeTaskCostSummary> {
        val keys = withContext(Dispatchers.IO) {
            val cursor = writableDb().query(
                """SELECT task_id, MIN(started_at) AS first_started
                   FROM runtime_model_attempt_fact
                   WHERE started_at >= ?
                   GROUP BY task_id
                   ORDER BY MAX(started_at) DESC
                   LIMIT ?""".trimIndent(),
                arrayOf<Any?>(since, limit.coerceIn(1, 100)),
            )
            cursor.use {
                buildList {
                    while (it.moveToNext()) add(it.getString(0) to it.getLong(1))
                }
            }
        }
        return keys.mapNotNull { (taskId, startedAt) ->
            taskDetail(taskId)?.let { detail ->
                RuntimeTaskCostSummary(
                    taskId = taskId,
                    operation = detail.operation,
                    startedAt = startedAt,
                    attemptCount = detail.attempts.size,
                    totalUsage = detail.totalUsage,
                    estimatedCostMicros = detail.estimatedCostMicros,
                    hasUnknownCost = detail.hasUnknownCost,
                )
            }
        }
    }

    suspend fun taskDetail(taskId: String): RuntimeTaskDetail? = withContext(Dispatchers.IO) {
        val rows = readRows(taskId)
        if (rows.isEmpty()) return@withContext null
        val ids = rows.mapNotNull { it.usageRecordId }.distinct()
        val usageById = if (ids.isEmpty()) emptyMap() else usageDao.getByIds(ids).associateBy { it.id }
        val attempts = rows.map { row ->
            val usage = row.usageRecordId?.let(usageById::get)?.toUsageFact()
            RuntimeModelAttemptDetail(
                id = row.id, taskId = row.taskId, operation = row.operation,
                conversationId = row.conversationId, stepKey = row.stepKey,
                sequence = row.sequence, attemptEpoch = row.attemptEpoch,
                providerId = row.providerId, providerName = row.providerName,
                modelId = row.modelId, modelName = row.modelName,
                modelDisplayName = row.modelDisplayName,
                configuredModel = row.configuredModel,
                actualModel = row.actualModel,
                actualModelEvidenceSource = row.actualModelEvidenceSource,
                responseId = row.responseId,
                fallbackFrom = row.fallbackFrom,
                fallbackTo = row.fallbackTo,
                status = row.status,
                decisionReason = row.decisionReason, fallbackReason = row.fallbackReason,
                failureReason = row.failureReason,
                reasoningLevel = row.reasoningLevel ?: usage?.reasoningLevel,
                contextSegmentId = row.contextSegmentId,
                contextBlocks = row.contextBlocksJson.decodeBlocks(),
                startedAt = row.startedAt, finishedAt = row.finishedAt,
                billingSource = row.billingSource?.let {
                    runCatching { RuntimeBillingSource.valueOf(it) }.getOrNull()
                } ?: RuntimeBillingSource.UNKNOWN,
                estimatedCostMicros = row.estimatedCostMicros,
                usage = usage,
            )
        }
        val usageBearing = attempts.filter { it.usage != null }
        // A completed/failed attempt can lack a provider receipt. It is never a free request.
        val missingReceipt = attempts.any { it.finishedAt != null && it.usage == null }
        val unknownCost = missingReceipt || usageBearing.any { it.estimatedCostMicros == null }
        val observedTotal = attempts.fold(null as TokenUsage?) { total, a -> total.sum(a.usage?.usage) }
        RuntimeTaskDetail(
            taskId = taskId,
            operation = rows.first().operation,
            conversationId = rows.first().conversationId,
            attempts = attempts,
            totalUsage = if (missingReceipt) observedTotal?.copy(cacheReadReported = false,
                cacheWriteReported = false, cacheWriteTtlUsage = null, serviceTier = null) else observedTotal,
            estimatedCostMicros = if (usageBearing.isNotEmpty() && !unknownCost) {
                usageBearing.sumOf { it.estimatedCostMicros ?: 0L }
            } else null,
            hasUnknownCost = unknownCost,
        )
    }

    private fun writableDb(): SupportSQLiteDatabase =
        database.openHelper.writableDatabase.also(::ensureSchemaOnce)

    private fun ensureSchemaOnce(db: SupportSQLiteDatabase) {
        if (schemaReady) return
        synchronized(schemaLock) {
            if (schemaReady) return
            ensureSchema(db)
            schemaReady = true
        }
    }

    private fun ensureSchema(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS runtime_model_attempt_fact (
                id TEXT NOT NULL PRIMARY KEY,
                task_id TEXT NOT NULL,
                operation TEXT NOT NULL,
                conversation_id TEXT,
                step_key TEXT NOT NULL,
                sequence INTEGER NOT NULL,
                attempt_epoch INTEGER NOT NULL DEFAULT 0,
                provider_id TEXT NOT NULL,
                provider_name TEXT,
                model_id TEXT NOT NULL,
                model_name TEXT NOT NULL,
                model_display_name TEXT,
                configured_model TEXT,
                actual_model TEXT,
                actual_model_evidence_source TEXT,
                response_id TEXT,
                fallback_from TEXT,
                fallback_to TEXT,
                status TEXT NOT NULL,
                decision_reason TEXT NOT NULL,
                fallback_reason TEXT,
                failure_reason TEXT,
                reasoning_level TEXT,
                context_segment_id TEXT,
                context_blocks_json TEXT,
                usage_record_id INTEGER,
                started_at INTEGER NOT NULL,
                finished_at INTEGER,
                billing_source TEXT,
                estimated_cost_micros INTEGER
            )""".trimIndent()
        )
        ensureColumn(db, "configured_model", "TEXT")
        ensureColumn(db, "actual_model", "TEXT")
        ensureColumn(db, "actual_model_evidence_source", "TEXT")
        ensureColumn(db, "response_id", "TEXT")
        ensureColumn(db, "fallback_from", "TEXT")
        ensureColumn(db, "fallback_to", "TEXT")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_runtime_attempt_task ON runtime_model_attempt_fact(task_id, started_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_runtime_attempt_conversation ON runtime_model_attempt_fact(conversation_id, started_at)")
    }

    private fun readRows(taskId: String): List<Row> {
        val cursor = writableDb().query(
            """SELECT id, task_id, operation, conversation_id, step_key, sequence, attempt_epoch,
               provider_id, provider_name, model_id, model_name, model_display_name, status,
               decision_reason, fallback_reason, failure_reason, reasoning_level, context_segment_id,
               context_blocks_json, usage_record_id, started_at, finished_at, billing_source, estimated_cost_micros,
               configured_model, actual_model, actual_model_evidence_source, response_id, fallback_from, fallback_to
               FROM runtime_model_attempt_fact WHERE task_id = ? ORDER BY started_at, sequence""".trimIndent(),
            arrayOf(taskId),
        )
        return cursor.use {
            buildList {
                while (it.moveToNext()) add(
                    Row(
                        it.getString(0), it.getString(1), it.getString(2), it.str(3), it.getString(4),
                        it.getInt(5), it.getInt(6), it.getString(7), it.str(8), it.getString(9),
                        it.getString(10), it.str(11), it.getString(12), it.getString(13), it.str(14),
                        it.str(15), it.str(16), it.str(17), it.str(18), it.lng(19), it.getLong(20),
                        it.lng(21), it.str(22), it.lng(23), it.str(24), it.str(25), it.str(26),
                        it.str(27), it.str(28), it.str(29),
                    )
                )
            }
        }
    }

    private data class Row(
        val id:String, val taskId:String, val operation:String, val conversationId:String?,
        val stepKey:String, val sequence:Int, val attemptEpoch:Int, val providerId:String,
        val providerName:String?, val modelId:String, val modelName:String, val modelDisplayName:String?,
        val status:String, val decisionReason:String, val fallbackReason:String?, val failureReason:String?,
        val reasoningLevel:String?, val contextSegmentId:String?, val contextBlocksJson:String?,
        val usageRecordId:Long?, val startedAt:Long, val finishedAt:Long?, val billingSource:String?,
        val estimatedCostMicros:Long?, val configuredModel:String?, val actualModel:String?,
        val actualModelEvidenceSource:String?, val responseId:String?, val fallbackFrom:String?,
        val fallbackTo:String?,
    )

    private fun ensureColumn(db: SupportSQLiteDatabase, name: String, type: String) {
        if (hasColumn(db, name)) return
        try {
            db.execSQL("ALTER TABLE runtime_model_attempt_fact ADD COLUMN $name $type")
        } catch (failure: RuntimeException) {
            // Another store can finish the same legacy-table upgrade between our PRAGMA and ALTER.
            // Only swallow that race after the database proves the requested column now exists.
            if (!hasColumn(db, name)) throw failure
        }
    }

    private fun hasColumn(db: SupportSQLiteDatabase, name: String): Boolean =
        db.query("PRAGMA table_info(runtime_model_attempt_fact)").use { cursor ->
            var found = false
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIndex >= 0 && cursor.getString(nameIndex) == name) {
                    found = true
                    break
                }
            }
            found
        }
}

private fun UsageRecordEntity.toUsageFact() = RuntimeUsageFact(
    recordId = id,
    usage = TokenUsage(
        promptTokens = promptTokens, completionTokens = completionTokens, cachedTokens = cachedTokens,
        cacheWriteTokens = cacheWriteTokens, reasoningTokens = reasoningTokens,
        totalTokens = promptTokens + completionTokens,
        serviceTier = serviceTier,
        cacheReadReported = cacheReadReported,
        cacheWriteReported = cacheWriteReported,
        cacheWriteTtlUsage = if (cacheWrite30mTokens != null && cacheWrite12hTokens != null)
            me.rerere.ai.core.CacheWriteTtlUsage(cacheWrite30mTokens, cacheWrite12hTokens) else null,
    ),
    durationMs = durationMs,
    reasoningLevel = reasoningLevel.takeIf(String::isNotBlank),
    prefixRelation = prefixRelation, prefixSameSegment = prefixSameSegment,
    prefixCommonChars = prefixCommonChars, prefixPreviousChars = prefixPreviousChars,
    prefixCurrentChars = prefixCurrentChars, prefixChangeKind = prefixChangeKind,
    prefixSameTools = prefixSameTools, prefixLimited = prefixLimited,
)

private fun String?.decodeBlocks(): List<ContextBlockSnapshot> =
    if (isNullOrBlank()) emptyList()
    else runCatching { JsonInstant.decodeFromString<List<ContextBlockSnapshot>>(this) }.getOrDefault(emptyList())

private fun android.database.Cursor.str(i:Int): String? = if (isNull(i)) null else getString(i)
private fun android.database.Cursor.lng(i:Int): Long? = if (isNull(i)) null else getLong(i)
