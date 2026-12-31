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
import kotlinx.serialization.json.*
import me.rerere.ai.provider.WireRequestDebugBuffer
import me.rerere.rikkahub.data.runtime.MemoryWireDiagnostic
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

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
    fun `memory compares actual wire within task scope without raw debug storage`() = runTest {
        val recorder = recorder()
        val memTag = UsageTag(UsageSource.MEMORY, assistantId = Uuid.random(), memoryStage = "星系复核",
            runtimeAttemptId = "attempt-a")
        val provider = setting.copy(baseUrl = "https://api.deepseek.com", useResponseApi = false)
        val p = params.copy(model = model.copy(modelId = "deepseek-v4-pro"),
            promptCacheKey = Uuid.random(), sessionId = "independent-a")
        val scope = requireNotNull(memoryWireScope(memTag, provider, p))
        val seen = mutableListOf<MemoryWireDiagnostic?>()
        fun fake(candidate: String, auth: String = "fixture-account-one") = FakeProvider(
            result = TokenUsage(promptTokens = 300, completionTokens = 5, cachedTokens = 150,
                cacheReadReported = true, cacheWriteReported = false),
            reportedModel = "deepseek-v4-pro", evidence = "response.model", observe = { actual ->
                val body = buildJsonObject {
                    put("model", "deepseek-v4-pro")
                    putJsonArray("messages") {
                        add(buildJsonObject { put("role", "system"); put("content", "shared-static-rule ".repeat(150)) })
                        add(buildJsonObject { put("role", "user"); put("content", candidate) })
                    }
                }
                val sent = Request.Builder().url("https://api.deepseek.com/chat/completions")
                    .header("Authorization", "Bearer $auth").header("X-Session-ID", requireNotNull(actual.sessionId))
                    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                actual.wirePrefixCapture?.observe(body, sent, sent)
            })
        WireRequestDebugBuffer.enable(scope)
        try {
            recorder.wrapMemory(fake("private-fixture-a"), memTag) { seen += it }
                .generateText(provider, emptyList(), p)
            recorder.wrapMemory(fake("private-fixture-b"), memTag.copy(runtimeAttemptId = "attempt-b")) { seen += it }
                .generateText(provider, emptyList(), p.copy(sessionId = "independent-b"))
            val second = requireNotNull(seen.last())
            assertEquals("DEEPSEEK_CHAT", second.route)
            assertEquals("DEEPSEEK_AUTOMATIC", second.cacheMode)
            assertEquals("CROSS_TURN", second.relation)
            assertEquals("USER_HISTORY", second.firstDifference)
            assertTrue(requireNotNull(second.commonChars) > 1000)
            assertTrue(second.sameTools == true)
            assertTrue("Private body must not enter diagnostic", "private-fixture" !in second.toString())
            assertNull("Even enabled memory buffer must never collect raw content",
                WireRequestDebugBuffer.get(scope, "attempt-a"))
            assertNull(WireRequestDebugBuffer.get(scope, "attempt-b"))
            recorder.wrapMemory(fake("different-actor"), memTag.copy(assistantId = Uuid.random(),
                runtimeAttemptId = "attempt-c")) { seen += it }
                .generateText(provider, emptyList(), p.copy(sessionId = "independent-c"))
            assertEquals("FIRST_OR_PROCESS_RESTART", seen.last()?.relation)
            recorder.wrapMemory(fake("changed-account", auth = "fixture-account-two"),
                memTag.copy(runtimeAttemptId = "attempt-d")) { seen += it }
                .generateText(provider, emptyList(), p.copy(sessionId = "independent-d"))
            assertEquals("ROUTE_CHANGED", seen.last()?.relation)
            assertNull(seen.last()?.commonChars)
            testScheduler.advanceUntilIdle()
            assertEquals(4, dao.records.size)
            assertEquals(150, dao.records[1].cachedTokens)
            assertEquals(true, dao.records[1].cacheReadReported)
            assertEquals(false, dao.records[1].cacheWriteReported)
            assertTrue(requireNotNull(dao.records[1].prefixRelation).contains("DEEPSEEK_AUTOMATIC"))
            assertTrue("private-fixture" !in dao.records[1].toString())
        } finally {
            WireRequestDebugBuffer.stop(scope)
        }
    }

    @Test
    fun `memory explicit without markers is observed not fabricated and gateway session stays distinct`() = runTest {
        val recorder = recorder()
        val memTag = UsageTag(UsageSource.MEMORY, assistantId = Uuid.random(), memoryStage = "星系账本",
            runtimeAttemptId = "first")
        val p = params.copy(model = model.copy(modelId = "gpt-5.6-sol"),
            promptCacheKey = Uuid.random(), sessionId = "isolated-1")
        val seen = mutableListOf<MemoryWireDiagnostic?>()
        fun fake(url: String) = FakeProvider(result = TokenUsage(promptTokens = 4096, completionTokens = 5,
            cachedTokens = 0, cacheReadReported = true, cacheWriteReported = true),
            reportedModel = "gpt-5.6-sol", evidence = "response.model", observe = { actual ->
                val body = buildJsonObject {
                    put("model", "gpt-5.6-sol")
                    put("store", false)
                    putJsonObject("prompt_cache_options") { put("mode", "explicit"); put("ttl", "12h") }
                    putJsonArray("input") {
                        add(buildJsonObject { put("role", "developer"); put("content", "rule ".repeat(5000)) })
                        add(buildJsonObject { put("role", "user"); put("content", "fixture-private-input") })
                    }
                }
                val sent = Request.Builder().url(url).header("Authorization", "Bearer fixture-api")
                    .header("X-Session-ID", requireNotNull(actual.sessionId))
                    .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                actual.wirePrefixCapture?.observe(body, sent, sent)
            })
        val official = setting.copy(baseUrl = "https://api.openai.com/v1", useResponseApi = true)
        recorder.wrapMemory(fake("https://api.openai.com/v1/responses"), memTag) { seen += it }
            .generateText(official, emptyList(), p)
        assertEquals("EXPLICIT_NO_BREAKPOINT_SENT", seen.last()?.cacheMode)
        val relay = official.copy(baseUrl = "https://gateway.example/v1")
        recorder.wrapMemory(fake("https://gateway.example/v1/responses"), memTag.copy(runtimeAttemptId = "relay-1")) { seen += it }
            .generateText(relay, emptyList(), p)
        recorder.wrapMemory(fake("https://gateway.example/v1/responses"), memTag.copy(runtimeAttemptId = "relay-2")) { seen += it }
            .generateText(relay, emptyList(), p.copy(sessionId = "isolated-2"))
        assertEquals("OTHER_GATEWAY", seen.last()?.route)
        assertEquals("ROUTE_CHANGED", seen.last()?.relation)
        assertNull(seen.last()?.commonChars)
        testScheduler.advanceUntilIdle()
        assertEquals(0, dao.records.first().cachedTokens)
        assertEquals(true, dao.records.first().cacheReadReported)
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
    private val observe: ((TextGenerationParams) -> Unit)? = null,
) : Provider<ProviderSetting.OpenAI> {
    override suspend fun listModels(providerSetting: ProviderSetting.OpenAI): List<Model> = emptyList()

    override suspend fun generateText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): TextGenerationResult {
        observe?.invoke(params)
        return TextGenerationResult(
            id = "result",
            model = reportedModel ?: params.model.modelId,
            message = UIMessage.assistant(""),
            usage = result,
            modelEvidenceSource = evidence
        )
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams,
    ): Flow<StreamChunk> = chunks
}
