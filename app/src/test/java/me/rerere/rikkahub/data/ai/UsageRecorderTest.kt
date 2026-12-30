package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.CacheWriteTtlUsage
import org.junit.Assert.assertNull
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelPricing
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.db.dao.DayCount
import me.rerere.rikkahub.data.db.dao.ModelUsage
import me.rerere.rikkahub.data.db.dao.SourceUsage
import me.rerere.rikkahub.data.db.dao.UsageBucket
import me.rerere.rikkahub.data.db.dao.UsageRecordDAO
import me.rerere.rikkahub.data.db.dao.UsageTotals
import me.rerere.rikkahub.data.db.entity.UsageRecordEntity
import me.rerere.rikkahub.data.db.dao.RuntimeModelMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class UsageRecorderTest {
    private val dao = FakeUsageRecordDAO()
    private val setting = ProviderSetting.OpenAI()
    private val model = Model(modelId = "gpt-test", displayName = "Test")
    private val params = TextGenerationParams(model = model)
    private val tag = UsageTag(UsageSource.CHAT, assistantId = Uuid.random(), conversationId = Uuid.random())

    private val linkedUsage = mutableListOf<Pair<String, Long>>()
    private fun TestScope.recorder() = UsageRecorder(dao, this) { attempt, record, _, _ ->
        linkedUsage += attempt to record
    }

    @Test
    fun `generateText records the usage with its tag`() = runTest {
        val provider = FakeProvider(
            result = TokenUsage(
                promptTokens = 10,
                completionTokens = 2,
                cachedTokens = 4,
                cacheWriteTokens = 3,
                reasoningTokens = 1,
                serviceTier = "flex",
                cacheWriteTtlUsage = CacheWriteTtlUsage(1, 2),
                cacheReadReported = true,
                cacheWriteReported = true,
            )
        )

        recorder().wrap(provider, tag.copy(runtimeAttemptId = "attempt")).generateText(setting, emptyList(), params)
        testScheduler.advanceUntilIdle()

        val record = dao.records.single()
        assertEquals(listOf("attempt" to record.id), linkedUsage)
        assertEquals(UsageSource.CHAT.name, record.source)
        assertEquals(setting.id.toString(), record.providerId)
        assertEquals(model.id.toString(), record.modelId)
        assertEquals("gpt-test", record.modelName)
        assertEquals(tag.assistantId.toString(), record.assistantId)
        assertEquals(tag.conversationId.toString(), record.conversationId)
        assertEquals(listOf(10, 2, 4), listOf(record.promptTokens, record.completionTokens, record.cachedTokens))
        assertEquals(3, record.cacheWriteTokens)
        assertEquals(1, record.reasoningTokens)
        assertEquals("flex", record.serviceTier)
        assertEquals(true, record.cacheReadReported)
        assertEquals(true, record.cacheWriteReported)
        assertEquals(1, record.cacheWrite30mTokens)
        assertEquals(2, record.cacheWrite12hTokens)
        assertEquals(false, record.estimatedCostKnown)
        assertNull("A fake provider never emitted an actual serialized HTTP observation", record.prefixRelation)
        assertNull(record.prefixCommonChars)
        assertEquals(params.reasoningLevel.name, record.reasoningLevel)
    }

    @Test
    fun `stream records the merged usage once`() = runTest {
        val provider = FakeProvider(
            chunks = flow {
                emit(StreamChunk.Usage(TokenUsage(promptTokens = 10)))
                emit(StreamChunk.TextDelta("text", "hi"))
                emit(StreamChunk.Usage(TokenUsage(completionTokens = 5, cachedTokens = 3)))
            }
        )

        val chunks = recorder().wrap(provider, tag).streamText(setting, emptyList(), params).toList()
        testScheduler.advanceUntilIdle()

        assertEquals(3, chunks.size)
        val record = dao.records.single()
        assertEquals(listOf(10, 5, 3), listOf(record.promptTokens, record.completionTokens, record.cachedTokens))
    }

    @Test
    fun `stream cancelled midway still records usage received so far`() = runTest {
        val provider = FakeProvider(
            chunks = flow {
                emit(StreamChunk.Usage(TokenUsage(promptTokens = 10)))
                emit(StreamChunk.TextDelta("text", "hi"))
                awaitCancellation()
            }
        )

        recorder().wrap(provider, tag).streamText(setting, emptyList(), params).take(2).toList()
        testScheduler.advanceUntilIdle()

        assertEquals(10, dao.records.single().promptTokens)
    }

    @Test
    fun `unpriced official tier persists unknown instead of standard estimate`() = runTest {
        val priced = params.copy(model = model.copy(pricing = ModelPricing(inputPerMillion = 2.0, outputPerMillion = 4.0)))
        recorder().wrap(FakeProvider(result = TokenUsage(promptTokens = 100, completionTokens = 10,
            serviceTier = "priority")), tag).generateText(setting, emptyList(), priced)
        testScheduler.advanceUntilIdle()
        assertEquals("priority", dao.records.single().serviceTier)
        assertEquals(false, dao.records.single().estimatedCostKnown)
        assertEquals(0L, dao.records.single().estimatedCostMicros) // legacy storage sentinel, not a known zero
    }

    @Test
    fun `receipt estimate requires known official tier and uses the per request long context threshold`() {
        val priced = params.copy(model = model.copy(pricing = ModelPricing(
            inputPerMillion = 2.0, cachedInputPerMillion = 1.0, outputPerMillion = 4.0,
            longContextThreshold = 100, longContextInputMultiplier = 2.0, longContextOutputMultiplier = 1.5,
        )))
        val receipt = TokenUsage(promptTokens = 100, completionTokens = 10, serviceTier = "default",
            cacheReadReported = true, cacheWriteReported = true)
        assertEquals(240L, usageReceiptEstimateMicros(setting, priced, receipt))
        assertEquals(464L, usageReceiptEstimateMicros(setting, priced, receipt.copy(promptTokens = 101)))
        assertEquals(240L, usageReceiptEstimateMicros(setting, priced, receipt.copy(serviceTier = "standard")))
        for (tier in listOf(null, "auto", "priority", "flex", "unknown"))
            assertNull(usageReceiptEstimateMicros(setting, priced, receipt.copy(serviceTier = tier)))
    }

    @Test
    fun `only eligible official flex is discounted and gateway does not inherit promotion`() {
        val priced = params.copy(model = model.copy(modelId = "gpt-5.6-sol",
            pricing = ModelPricing(inputPerMillion = 1.0, outputPerMillion = 2.0)))
        val receipt = TokenUsage(promptTokens = 1, completionTokens = 1, serviceTier = "flex",
            cacheReadReported = true, cacheWriteReported = true)
        assertEquals(2L, usageReceiptEstimateMicros(setting, priced, receipt))
        val compatible = setting.copy(baseUrl = "https://example.net/v1")
        assertNull(usageReceiptEstimateMicros(compatible, priced, receipt))
        val promoOnly = priced.copy(model = priced.model.copy(pricing = ModelPricing()))
        assertNull(usageReceiptEstimateMicros(compatible, promoOnly, receipt.copy(serviceTier = null), 1_796_111_999_999L))
    }

    @Test
    fun `official Luna receipt estimates actual tier cache lifetime and missing receipt`() {
        val direct = setting.copy(baseUrl="https://api.openai.com/v1",useResponseApi=true)
        val luna = params.copy(model=model.copy(modelId="gpt-5.6-luna",pricing=ModelPricing()))
        val receipt=TokenUsage(promptTokens=12000,completionTokens=1000,cachedTokens=4000,
            cacheWriteTokens=7000,serviceTier="flex",cacheReadReported=true,cacheWriteReported=true,
            cacheWriteTtlUsage=CacheWriteTtlUsage(3000,4000))
        assertEquals(2115L,usageReceiptEstimateMicros(direct,luna,receipt,actualModel="gpt-5.6-luna"))
        assertEquals(4230L,usageReceiptEstimateMicros(direct,luna,receipt.copy(serviceTier="default")))
        assertNull(usageReceiptEstimateMicros(direct,luna,receipt.copy(serviceTier=null)))
        assertNull(usageReceiptEstimateMicros(direct,luna,receipt.copy(cacheWriteReported=false)))
        assertNull(usageReceiptEstimateMicros(direct,luna,receipt.copy(cacheReadReported=false)))
        assertEquals(700L,usageReceiptEstimateMicros(direct,luna,receipt.copy(promptTokens=1000,
            cachedTokens=0,cacheWriteTokens=0,cacheWriteTtlUsage=null)))
        assertNull(usageReceiptEstimateMicros(direct.copy(baseUrl="https://relay.invalid/v1"),luna,receipt))
        assertNull(usageReceiptEstimateMicros(direct,luna,receipt,actualModel="gpt-6.3-astra"))
    }

    @Test
    fun `reported different model preserves configured group and prevents mispricing`() = runTest {
        val priced = params.copy(model = model.copy(pricing = ModelPricing(inputPerMillion = 2.0, outputPerMillion = 4.0)))
        val usage = TokenUsage(promptTokens = 100, completionTokens = 10, serviceTier = "default",
            cacheReadReported = true, cacheWriteReported = true)
        recorder().wrap(FakeProvider(result = usage, reportedModel = "gpt-actual", evidence = "response.model"), tag)
            .generateText(setting, emptyList(), priced)
        recorder().wrap(FakeProvider(chunks = flow {
            emit(StreamChunk.Usage(usage))
            emit(StreamChunk.Finish("stop", model = "gpt-actual", modelEvidenceSource = "response.model"))
        }), tag).streamText(setting, emptyList(), priced).toList()
        recorder().wrap(FakeProvider(result = usage, reportedModel = "gpt-actual", evidence = null), tag)
            .generateText(setting, emptyList(), priced)
        testScheduler.advanceUntilIdle()
        assertEquals(3, dao.records.size)
        dao.records.take(2).forEach { receipt ->
            assertEquals(model.id.toString(), receipt.modelId)
            assertEquals("gpt-test", receipt.modelName)
            assertEquals("gpt-actual", receipt.actualModelName)
            assertEquals("response.model", receipt.actualModelEvidenceSource)
            assertEquals(false, receipt.estimatedCostKnown)
        }
        assertNull(dao.records.last().actualModelName)
        assertEquals(true, dao.records.last().estimatedCostKnown)
        assertNull(providerReportedModel("sk-fixture-secret", "response.model"))
        assertNull(providerReportedModel("gpt-actual", "requested"))
    }

    @Test
    fun `requests without usage are not recorded`() = runTest {
        val recorder = recorder()
        recorder.wrap(FakeProvider(result = null), tag).generateText(setting, emptyList(), params)
        recorder.wrap(FakeProvider(chunks = flow { emit(StreamChunk.TextDelta("text", "hi")) }), tag)
            .streamText(setting, emptyList(), params).toList()
        testScheduler.advanceUntilIdle()

        assertTrue(dao.records.isEmpty())
    }
}

private class FakeUsageRecordDAO : UsageRecordDAO {
    override fun observeCache(assistant: String, since: Long) =
        kotlinx.coroutines.flow.flowOf(me.rerere.rikkahub.data.db.dao.CacheUsage(0, 0, 0, 0))
    val records = mutableListOf<UsageRecordEntity>()

    override suspend fun insert(record: UsageRecordEntity): Long {
        val id = records.size.toLong() + 1
        records += record.copy(id = id)
        return id
    }

    override suspend fun getByIds(ids: List<Long>) = records.filter { it.id in ids }

    override suspend fun getRuntimeModelMetrics(since: Long) = emptyList<RuntimeModelMetric>()

    override suspend fun getTotals(since: Long) = UsageTotals()

    override suspend fun getTotalsByBucket(format: String, since: Long) = emptyList<UsageBucket>()

    override suspend fun getTotalsByModel(since: Long) = emptyList<ModelUsage>()
    override suspend fun getTotalsByReportedModel(since: Long) = emptyList<me.rerere.rikkahub.data.db.dao.ReportedModelUsage>()

    override suspend fun getRequestCountPerDay(source: String, since: Long) = emptyList<DayCount>()

    override suspend fun getTotalsBySource(since: Long) = emptyList<SourceUsage>()
}

private class FakeProvider(
    private val result: TokenUsage? = null,
    private val chunks: Flow<StreamChunk> = flow {},
    private val reportedModel: String? = null,
    private val evidence: String? = null,
) : Provider<ProviderSetting.OpenAI> {
    override suspend fun listModels(providerSetting: ProviderSetting.OpenAI): List<Model> = emptyList()

    override suspend fun generateText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ) = TextGenerationResult(
        id = "result",
        model = reportedModel ?: params.model.modelId,
        message = UIMessage.assistant(""),
        usage = result,
        modelEvidenceSource = evidence
    )

    override suspend fun streamText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> = chunks
}
