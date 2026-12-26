package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import me.rerere.rikkahub.data.db.entity.UsageRecordEntity

@Dao
interface UsageRecordDAO {
    @Query(
        "SELECT COUNT(*) AS requests, COALESCE(SUM(prompt_tokens), 0) AS inputTokens, " +
            "COALESCE(SUM(cached_tokens), 0) AS hits, COALESCE(SUM(cache_write_tokens), 0) AS writes, " +
            "COALESCE(SUM(CASE WHEN cache_read_reported = 1 THEN 0 ELSE 1 END), 0) AS unknownReadRequests " +
            "FROM usage_record WHERE assistant_id = :assistant AND created_at >= :since"
    )
    fun observeCache(assistant: String, since: Long): kotlinx.coroutines.flow.Flow<CacheUsage>

    @Insert
    suspend fun insert(record: UsageRecordEntity): Long

    @Query("SELECT * FROM usage_record WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<UsageRecordEntity>

    @Query(
        "SELECT COALESCE(SUM(prompt_tokens), 0) AS promptTokens, " +
            "COALESCE(SUM(completion_tokens), 0) AS completionTokens, " +
            "COALESCE(SUM(cached_tokens), 0) AS cachedTokens, " +
            "COALESCE(SUM(cache_write_tokens), 0) AS cacheWriteTokens, " +
            "COALESCE(SUM(reasoning_tokens), 0) AS reasoningTokens, " +
            "COALESCE(SUM(estimated_cost_micros), 0) AS estimatedCostMicros, " +
            "COALESCE(SUM(cache_write_30m_tokens), 0) AS cacheWrite30mTokens, " +
            "COALESCE(SUM(CASE WHEN cache_read_reported = 1 THEN 0 ELSE 1 END), 0) AS unknownReadRequests, " +
            "COALESCE(SUM(CASE WHEN cache_write_reported = 1 THEN 0 ELSE 1 END), 0) AS unknownWriteRequests, " +
            "COALESCE(SUM(cache_write_12h_tokens), 0) AS cacheWrite12hTokens, " +
            "COALESCE(SUM(CASE WHEN cache_write_tokens > 0 AND (cache_write_30m_tokens IS NULL OR cache_write_12h_tokens IS NULL) THEN 1 ELSE 0 END), 0) AS unknownWriteSplitRequests, " +
            "COALESCE(SUM(CASE WHEN estimated_cost_known = 0 OR (estimated_cost_known IS NULL AND estimated_cost_micros = 0) THEN 1 ELSE 0 END), 0) AS unknownCostRequests " +
            "FROM usage_record WHERE created_at >= :since"
    )
    suspend fun getTotals(since: Long = 0): UsageTotals

    /** 按本地时间分桶汇总，[format] 是 strftime 格式，比如按天用 `%Y-%m-%d`、按月用 `%Y-%m` */
    @Query(
        "SELECT strftime(:format, created_at / 1000, 'unixepoch', 'localtime') AS bucket, " +
            "SUM(prompt_tokens) AS promptTokens, SUM(completion_tokens) AS completionTokens, " +
            "SUM(cached_tokens) AS cachedTokens, SUM(cache_write_tokens) AS cacheWriteTokens, " +
            "SUM(reasoning_tokens) AS reasoningTokens, SUM(estimated_cost_micros) AS estimatedCostMicros, " +
            "SUM(CASE WHEN cache_read_reported = 1 THEN 0 ELSE 1 END) AS unknownReadRequests, " +
            "SUM(CASE WHEN cache_write_reported = 1 THEN 0 ELSE 1 END) AS unknownWriteRequests " +
            "FROM usage_record WHERE created_at >= :since GROUP BY bucket ORDER BY bucket"
    )
    suspend fun getTotalsByBucket(format: String, since: Long): List<UsageBucket>

    /** 每天（本地日期 `yyyy-MM-dd`）某类请求的次数 */
    @Query(
        "SELECT strftime('%Y-%m-%d', created_at / 1000, 'unixepoch', 'localtime') AS day, COUNT(*) AS count " +
            "FROM usage_record WHERE source = :source AND created_at >= :since GROUP BY day"
    )
    suspend fun getRequestCountPerDay(source: String, since: Long): List<DayCount>

    // 回填的旧记录可能只有 model_id 没有 model_name，按 model_id 归并，名称取任意一条非空的
    @Query(
        "SELECT model_id AS modelId, MAX(model_name) AS modelName, " +
            "SUM(prompt_tokens) AS promptTokens, SUM(completion_tokens) AS completionTokens, " +
            "SUM(cached_tokens) AS cachedTokens, SUM(cache_write_tokens) AS cacheWriteTokens, " +
            "SUM(reasoning_tokens) AS reasoningTokens, SUM(estimated_cost_micros) AS estimatedCostMicros " +
            "FROM usage_record WHERE created_at >= :since " +
            "GROUP BY COALESCE(model_id, model_name) " +
            "ORDER BY SUM(prompt_tokens + completion_tokens) DESC"
    )
    suspend fun getTotalsByModel(since: Long): List<ModelUsage>

    @Query(
        "SELECT actual_model_name AS actualModelName, " +
            "SUM(prompt_tokens + completion_tokens) AS totalTokens, COUNT(*) AS receiptCount " +
            "FROM usage_record WHERE created_at >= :since GROUP BY actual_model_name " +
            "ORDER BY SUM(prompt_tokens + completion_tokens) DESC"
    )
    suspend fun getTotalsByReportedModel(since: Long): List<ReportedModelUsage>

    @Query(
        "SELECT source, SUM(prompt_tokens) AS promptTokens, SUM(completion_tokens) AS completionTokens, " +
            "SUM(cached_tokens) AS cachedTokens, SUM(cache_write_tokens) AS cacheWriteTokens, " +
            "SUM(reasoning_tokens) AS reasoningTokens, SUM(estimated_cost_micros) AS estimatedCostMicros " +
            "FROM usage_record WHERE created_at >= :since " +
            "GROUP BY source ORDER BY SUM(prompt_tokens + completion_tokens) DESC"
    )
    suspend fun getTotalsBySource(since: Long): List<SourceUsage>

    /**
     * Historical routing signal only. Cost is the recorded estimate, never presented as actual
     * billing. Group by stable Provider/Model ids so same-named models do not collapse together.
     */
    @Query(
        "SELECT provider_id AS providerId, model_id AS modelId, COUNT(*) AS requestCount, " +
            "AVG(CASE WHEN estimated_cost_known = 0 OR (estimated_cost_known IS NULL AND estimated_cost_micros = 0) " +
            "THEN NULL ELSE estimated_cost_micros END) AS averageEstimatedCostMicros, " +
            "AVG(duration_ms) AS averageDurationMs " +
            "FROM usage_record WHERE created_at >= :since " +
            "AND provider_id IS NOT NULL AND model_id IS NOT NULL " +
            "GROUP BY provider_id, model_id"
    )
    suspend fun getRuntimeModelMetrics(since: Long): List<RuntimeModelMetric>
}

data class UsageTotals(
    val promptTokens: Long = 0,
    val completionTokens: Long = 0,
    val cachedTokens: Long = 0,
    val cacheWriteTokens: Long = 0,
    val reasoningTokens: Long = 0,
    val estimatedCostMicros: Long = 0,
    val cacheWrite30mTokens: Long = 0,
    val cacheWrite12hTokens: Long = 0,
    val unknownWriteSplitRequests: Long = 0,
    val unknownCostRequests: Long = 0,
    val unknownReadRequests: Long = 0,
    val unknownWriteRequests: Long = 0,
)

data class DayCount(
    val day: String,
    val count: Int,
)

data class UsageBucket(
    val bucket: String,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val cacheWriteTokens: Long = 0,
    val reasoningTokens: Long = 0,
    val estimatedCostMicros: Long = 0,
    val unknownReadRequests: Long = 0,
    val unknownWriteRequests: Long = 0,
)

data class ModelUsage(
    val modelId: String?,
    val modelName: String?,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val cacheWriteTokens: Long = 0,
    val reasoningTokens: Long = 0,
    val estimatedCostMicros: Long = 0,
)

data class SourceUsage(
    val source: String,
    val promptTokens: Long,
    val completionTokens: Long,
    val cachedTokens: Long,
    val cacheWriteTokens: Long = 0,
    val reasoningTokens: Long = 0,
    val estimatedCostMicros: Long = 0,
)


data class RuntimeModelMetric(
    val providerId: String,
    val modelId: String,
    val requestCount: Long,
    val averageEstimatedCostMicros: Double?,
    val averageDurationMs: Double,
)


data class CacheUsage(val requests: Long, val inputTokens: Long, val hits: Long, val writes: Long,
    val unknownReadRequests: Long = 0)

data class ReportedModelUsage(val actualModelName: String?, val totalTokens: Long, val receiptCount: Long)
