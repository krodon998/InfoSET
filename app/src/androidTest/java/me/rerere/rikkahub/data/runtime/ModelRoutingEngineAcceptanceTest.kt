package me.rerere.rikkahub.data.runtime

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelPricing
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.account.ProviderAccountManager
import me.rerere.rikkahub.data.ai.account.ProviderCredentialVault
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.OperationModelPool
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class ModelRoutingEngineAcceptanceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var directory: File
    private lateinit var scope: AppScope
    private lateinit var database: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var home: DaddyHomeRepository
    private lateinit var facts: RuntimeFactStore
    private lateinit var engine: ModelRoutingEngine

    private lateinit var primaryProvider: ProviderSetting.OpenAI
    private lateinit var disabledProvider: ProviderSetting.OpenAI
    private lateinit var fallbackProvider: ProviderSetting.OpenAI

    private lateinit var chat: Model
    private lateinit var tool: Model
    private lateinit var vision: Model
    private lateinit var embedding: Model
    private lateinit var plainMismatch: Model
    private lateinit var primaryToolVision: Model
    private lateinit var disabledToolVision: Model
    private lateinit var fallbackToolVision: Model
    private lateinit var fallbackChat: Model

    @Before
    fun setUp() = runBlocking<Unit> {
        directory = Files.createTempDirectory(context.cacheDir.toPath(), "runtime-routing-acceptance-").toFile()
        File(context.noBackupFilesDir, "runtime").deleteRecursively()
        scope = AppScope()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .openHelperFactory(RequerySQLiteOpenHelperFactory())
            .build()

        val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
            File(directory, "settings.preferences_pb")
        }
        settings = SettingsStore(dataStore, scope)
        settings.awaitLoaded()

        chat = model("fixture-chat", abilities = listOf(ModelAbility.REASONING))
        tool = model("fixture-tool", abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING))
        vision = model(
            "fixture-vision",
            abilities = listOf(ModelAbility.REASONING),
            inputModalities = listOf(Modality.TEXT, Modality.IMAGE),
        )
        embedding = model("fixture-embedding", type = ModelType.EMBEDDING)
        plainMismatch = model("fixture-plain")
        primaryToolVision = model(
            "fixture-primary-tool-vision",
            abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
            inputModalities = listOf(Modality.TEXT, Modality.IMAGE),
        )
        disabledToolVision = model(
            "fixture-disabled-tool-vision",
            abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
            inputModalities = listOf(Modality.TEXT, Modality.IMAGE),
        )
        fallbackToolVision = model(
            "fixture-fallback-tool-vision",
            abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
            inputModalities = listOf(Modality.TEXT, Modality.IMAGE),
        )
        fallbackChat = model("fixture-fallback-chat", abilities = listOf(ModelAbility.REASONING))

        primaryProvider = provider(
            "Fixture primary",
            enabled = true,
            models = listOf(chat, tool, vision, embedding, plainMismatch, primaryToolVision),
        )
        disabledProvider = provider(
            "Fixture disabled",
            enabled = false,
            models = listOf(disabledToolVision),
        )
        fallbackProvider = provider(
            "Fixture fallback",
            enabled = true,
            models = listOf(fallbackToolVision, fallbackChat),
        )

        settings.update { current ->
            current.copy(
                providers = listOf(primaryProvider, disabledProvider, fallbackProvider),
                chatModelId = chat.id,
                fastModelId = chat.id,
                memoryModelId = tool.id,
                translateModeId = chat.id,
                ocrModelId = vision.id,
                modelRoutingPolicy = routingPolicy(),
            )
        }

        home = DaddyHomeRepository(database.daddyHomeDao())
        facts = RuntimeFactStore(database, database.usageRecordDao())
        val accounts = ProviderAccountManager(
            settings,
            scope,
            OkHttpClient(),
            ProviderCredentialVault.create(context),
        )
        val providerManager = ProviderManager(OkHttpClient(), context, accounts)
        engine = ModelRoutingEngine(
            settingsStore = settings,
            availability = ProviderAvailabilityRepository(accounts),
            quota = ProviderRuntimeQuotaRepository(providerManager),
            usageDao = database.usageRecordDao(),
            runtimeStore = RuntimeExecutionStore.create(context),
            runtimeFacts = facts,
            daddyHome = home,
        )
    }

    @After
    fun tearDown() {
        database.close()
        scope.cancel()
        directory.deleteRecursively()
        File(context.noBackupFilesDir, "runtime").deleteRecursively()
    }

    @Test
    fun allTwelveOperationsRouteThroughActualEngineAndPersistEvidence() = runBlocking<Unit> {
        assertEquals(12, ModelOperation.entries.size)
        for (operation in ModelOperation.entries) {
            val taskId = "routing-" + operation.name.lowercase()
            val expected = expectedRef(operation)
            val task = engine.startTask(
                taskId = taskId,
                operation = operation,
                stepKey = "model:0",
                checkpointRef = "synthetic:" + operation.name,
            )
            assertEquals(operation, task.routingSnapshot.operation)
            assertEquals(listOf(expected), task.routingSnapshot.candidates)

            val selected = engine.selectNext(taskId)
            assertEquals(expected.providerId, selected.providerSetting?.id)
            assertEquals(expected.modelId, selected.model?.id)
            assertTrue("Unexpected skips for $operation: ${selected.skipped}", selected.skipped.isEmpty())

            val attempt = requireNotNull(selected.attempt)
            engine.finishAttempt(attempt.id, succeeded = true)
            engine.finishTask(taskId)

            val detail = requireNotNull(facts.taskDetail(taskId))
            assertEquals(operation.name, detail.operation)
            assertEquals(expected.modelId.toString(), detail.attempts.single().modelId)
            assertEquals("SUCCEEDED", detail.attempts.single().status)
            println(
                "RUNTIME_ROUTING_EVIDENCE operation=${operation.name} " +
                    "selected=${expected.providerId}/${expected.modelId} skipped=[]"
            )
        }
    }

    @Test
    fun capabilityModalityProviderAvailabilityAndFailureFallbackUseLiveFacts() = runBlocking<Unit> {
        val disabled = ref(disabledProvider, disabledToolVision)
        val mismatch = ref(primaryProvider, plainMismatch)
        val primary = ref(primaryProvider, primaryToolVision)
        val fallback = ref(fallbackProvider, fallbackToolVision)
        setPool(ModelOperation.CHAT, listOf(disabled, mismatch, primary, fallback))

        val taskId = "routing-fallback"
        engine.startTask(
            taskId = taskId,
            operation = ModelOperation.CHAT,
            stepKey = "model:0",
            requiredAbilities = setOf(ModelAbility.TOOL),
            requiredInputModalities = setOf(Modality.IMAGE),
        )

        val first = engine.selectNext(taskId)
        assertEquals(primaryProvider.id, first.providerSetting?.id)
        assertEquals(primaryToolVision.id, first.model?.id)
        assertEquals(
            setOf("provider_disabled", "capability_mismatch"),
            first.skipped.map { it.reason }.toSet(),
        )
        val firstAttempt = requireNotNull(first.attempt)
        engine.finishAttempt(
            attemptId = firstAttempt.id,
            succeeded = false,
            failureKind = ModelFailureKind.MODEL_UNAVAILABLE,
        )

        val second = engine.selectNext(taskId)
        assertEquals(fallbackProvider.id, second.providerSetting?.id)
        assertEquals(fallbackToolVision.id, second.model?.id)
        assertEquals("MODEL_UNAVAILABLE", second.attempt?.fallbackReason)
        assertEquals(
            setOf("provider_disabled", "capability_mismatch", "already_failed_this_step"),
            second.skipped.map { it.reason }.toSet(),
        )
        println(
            "RUNTIME_ROUTING_EVIDENCE operation=CHAT selected=${fallback.providerId}/${fallback.modelId} " +
                "fallbackReason=${second.attempt?.fallbackReason} " +
                "skipped=${second.skipped.joinToString { "${it.ref.providerId}/${it.ref.modelId}:${it.reason}" }}"
        )

        engine.finishAttempt(requireNotNull(second.attempt).id, succeeded = true)
        engine.finishTask(taskId)

        // Auxiliary work such as automatic compression can abandon an exhausted waiting task.
        // Starting the same checkpoint again must create a fresh epoch instead of staying stuck
        // in WAITING_MODEL / all_candidates_exhausted forever.
        val compressionRef = ref(primaryProvider, chat)
        setPool(ModelOperation.COMPRESSION, listOf(compressionRef))
        val compressionTaskId = "routing-compression-retry"
        val firstCompressionTask = engine.startTask(
            taskId = compressionTaskId,
            operation = ModelOperation.COMPRESSION,
            stepKey = "model:0",
            checkpointRef = "compression:fixture",
        )
        val firstCompression = engine.selectNext(compressionTaskId)
        engine.finishAttempt(
            requireNotNull(firstCompression.attempt).id,
            succeeded = false,
            failureKind = ModelFailureKind.NETWORK,
        )
        val exhausted = engine.selectNext(compressionTaskId)
        assertEquals(RuntimeExecutionStatus.WAITING_MODEL, exhausted.task.status)
        assertEquals("all_candidates_exhausted", exhausted.task.waitingReason)
        engine.failTask(compressionTaskId, "auto_compression_skipped")
        val retriedTask = engine.startTask(
            taskId = compressionTaskId,
            operation = ModelOperation.COMPRESSION,
            stepKey = "model:0",
            checkpointRef = "compression:fixture",
        )
        assertEquals(firstCompressionTask.attemptEpoch + 1, retriedTask.attemptEpoch)
        val retried = engine.selectNext(compressionTaskId)
        assertEquals(chat.id, retried.model?.id)
        engine.finishAttempt(requireNotNull(retried.attempt).id, succeeded = true)
        engine.finishTask(compressionTaskId)
    }

    @Test
    fun compressionWaitingNoCandidateRefreshesCurrentExplicitPoolWithoutFallback() = runBlocking<Unit> {
        val operation = ModelOperation.COMPRESSION
        val taskId = "compression-empty-pool-retry"
        val boundary = "compression:fixture-empty"
        setPool(operation, emptyList())
        engine.startTask(taskId, operation, "model:0", boundary)
        val waiting = engine.selectNext(taskId)
        assertEquals(RuntimeExecutionStatus.WAITING_MODEL, waiting.task.status)
        assertEquals("no_available_candidate", waiting.task.waitingReason)
        assertNull(waiting.attempt)

        val replacement = ref(fallbackProvider, fallbackChat)
        setPool(operation, listOf(replacement))
        val refreshed = engine.startTask(taskId, operation, "model:0", boundary)
        assertEquals(waiting.task.attemptEpoch + 1, refreshed.attemptEpoch)
        assertEquals(listOf(replacement), refreshed.routingSnapshot.candidates)
        val selected = engine.selectNext(taskId)
        assertEquals(fallbackChat.id, selected.model?.id)
        engine.finishAttempt(requireNotNull(selected.attempt).id, succeeded = true)
        engine.finishTask(taskId)
    }

    @Test
    fun requestProfileBudgetsReasoningModelOverrideAndTerminalCleanupStayBounded() = runBlocking<Unit> {
        val primary = ref(primaryProvider, chat)
        val requested = ref(fallbackProvider, fallbackChat)
        setPool(ModelOperation.CHAT, listOf(primary, requested))
        home.grant(DaddyCapability.CONTEXT_TUNE)
        home.grant(DaddyCapability.MODEL_SWITCH)

        val profile = TaskRequestProfile(
            name = "acceptance",
            contextTokens = 64_000,
            outputTokens = 4_096,
            recallTokens = 1_200,
            toolTokens = 2_400,
            reasoning = ReasoningLevel.HIGH,
            model = requested,
            costBudgetMicros = 100,
        )
        val taskId = "routing-profile"
        val task = engine.startTask(
            taskId = taskId,
            operation = ModelOperation.CHAT,
            stepKey = "model:0",
            initialProfile = profile,
        )
        val effective = requireNotNull(engine.effectiveRequestProfile(task))
        assertEquals(64_000, effective.contextTokens)
        assertEquals(4_096, effective.outputTokens)
        assertEquals(1_200, effective.recallTokens)
        assertEquals(2_400, effective.toolTokens)
        assertEquals(ReasoningLevel.HIGH, effective.reasoning)
        assertEquals(requested, effective.model)
        assertEquals(100L, effective.costBudgetMicros)
        assertEquals(2_048, effective.outputLimit(8_192, 2_048, 16_000))
        assertEquals(
            20,
            affordableOutput(
                pricing = ModelPricing(
                    inputPerMillion = 2.0,
                    outputPerMillion = 4.0,
                    reasoningPerMillion = 4.0,
                ),
                remainingMicros = requireNotNull(effective.costBudgetMicros),
                estimatedInput = 10,
                maxOutput = 100,
            ),
        )

        val selected = engine.selectNext(taskId)
        assertEquals(fallbackChat.id, selected.model?.id)
        assertTrue(ModelAbility.REASONING in requireNotNull(selected.model).abilities)
        val attempt = requireNotNull(selected.attempt)
        engine.finishAttempt(attempt.id, succeeded = true)
        val finished = engine.finishTask(taskId)
        assertNull(engine.effectiveRequestProfile(finished))
        assertEquals(RuntimeExecutionStatus.COMPLETED, finished.status)
    }

    @Test
    fun toolUnavailableRecoveryAutoResumesOnlySafeRetryableWork() = runBlocking<Unit> {
        // A tool at the start of an approved continuation can precede the first
        // model request. A late process-start observer must not seize that live turn.
        val chatId = Uuid.random()
        val id = "approval-before-model"
        val missing = runCatching {
            engine.markToolStarted(id, "infoset_tool_directory", "mcp:fixture:read", true, chatId)
        }.exceptionOrNull()
        assertTrue(missing is kotlinx.coroutines.CancellationException)
        engine.startTask(id, ModelOperation.CHAT, "model:0", conversationId = chatId)
        val started = engine.markToolStarted(id, "infoset_tool_directory", "mcp:fixture:read", true, chatId)
        val first = checkNotNull(started.activeToolLease)
        engine.reconcile(RuntimeReconcileTrigger.PROCESS_START)
        assertEquals(started, engine.state.value.tasks.single { it.taskId == id })
        engine.markToolFinished(id, "mcp:fixture:read", first)
        val repeated = engine.markToolStarted(id, "infoset_tool_directory", "mcp:fixture:read", true, chatId)
        val late = runCatching { engine.markToolFinished(id, "mcp:fixture:read", first) }.exceptionOrNull()
        assertTrue(late is kotlinx.coroutines.CancellationException)
        assertEquals(repeated, engine.state.value.tasks.single { it.taskId == id })
        engine.markToolFinished(id, "mcp:fixture:read", checkNotNull(repeated.activeToolLease))
        engine.finishTask(id)
        val staleWait = runCatching { engine.waitForTool(id, "mcp:fixture:read", "offline", true) }
        assertTrue(staleWait.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(RuntimeExecutionStatus.COMPLETED, engine.state.value.tasks.single { it.taskId == id }.status)

        val safeTaskId = "tool-safe"
        engine.startTask(safeTaskId, ModelOperation.TOOL_REASONING, "tool:0")
        val safeWaiting = engine.waitForTool(
            taskId = safeTaskId,
            toolKey = "mcp:fixture:read",
            reason = "offline",
            autoRetryAllowed = true,
            toolName = "mcp__fixture__read",
        )
        assertEquals(RuntimeExecutionStatus.WAITING_TOOL, safeWaiting.status)
        assertTrue(engine.updateToolAvailability("mcp:fixture:read", false, "offline").isEmpty())
        assertEquals(
            listOf(safeTaskId),
            engine.updateToolAvailability("mcp:fixture:read", true, "connected"),
        )
        assertEquals(RuntimeExecutionStatus.READY_TO_RESUME, engine.state.value.tasks.single { it.taskId == safeTaskId }.status)
        assertEquals(RuntimeExecutionStatus.RUNNING, requireNotNull(engine.claimResume(safeTaskId)).status)
        assertNull(engine.claimResume(safeTaskId))

        val unsafeTaskId = "tool-unsafe"
        engine.startTask(unsafeTaskId, ModelOperation.TOOL_REASONING, "tool:0")
        val unsafeWaiting = engine.waitForTool(
            taskId = unsafeTaskId,
            toolKey = "workspace:write",
            reason = "offline",
            autoRetryAllowed = false,
            toolName = "workspace_write",
        )
        assertFalse(unsafeWaiting.toolAutoRetryAllowed)
        assertTrue(engine.updateToolAvailability("workspace:write", true, "connected").isEmpty())
        assertEquals(
            RuntimeExecutionStatus.WAITING_TOOL,
            engine.state.value.tasks.single { it.taskId == unsafeTaskId }.status,
        )
    }

    private fun routingPolicy(): ModelRoutingPolicy {
        val pools = ModelOperation.entries.map { operation ->
            val candidate = expectedRef(operation)
            OperationModelPool(
                operation = operation,
                allowedCandidates = listOf(candidate),
                priority = listOf(candidate),
                version = 11,
            )
        }
        return ModelRoutingPolicy(version = 77, pools = pools)
    }

    private suspend fun setPool(operation: ModelOperation, candidates: List<ModelCandidateRef>) {
        settings.update { current ->
            val existing = current.modelRoutingPolicy
            current.copy(
                modelRoutingPolicy = existing.copy(
                    version = existing.version + 1,
                    pools = existing.pools.filterNot { it.operation == operation } +
                        OperationModelPool(
                            operation = operation,
                            allowedCandidates = candidates,
                            priority = candidates,
                            version = (existing.pools.firstOrNull { it.operation == operation }?.version ?: 0) + 1,
                        ),
                ),
            )
        }
    }

    private fun expectedRef(operation: ModelOperation): ModelCandidateRef = when (operation) {
        ModelOperation.MEMORY_EMBED -> ref(primaryProvider, embedding)
        ModelOperation.OCR -> ref(primaryProvider, vision)
        ModelOperation.MEMORY,
        ModelOperation.MEMORY_EXTRACT,
        ModelOperation.MEMORY_ORGANIZE,
        ModelOperation.TOOL_REASONING,
        -> ref(primaryProvider, tool)
        else -> ref(primaryProvider, chat)
    }

    private fun ref(provider: ProviderSetting, model: Model) =
        ModelCandidateRef(provider.id, model.id)

    private fun provider(name: String, enabled: Boolean, models: List<Model>) =
        ProviderSetting.OpenAI(
            name = name,
            enabled = enabled,
            models = models,
            apiKey = "synthetic-fixture",
            baseUrl = "http://127.0.0.1:9/v1",
        )

    private fun model(
        name: String,
        type: ModelType = ModelType.CHAT,
        abilities: List<ModelAbility> = emptyList(),
        inputModalities: List<Modality> = listOf(Modality.TEXT),
    ) = Model(
        modelId = name,
        displayName = name,
        type = type,
        abilities = abilities,
        inputModalities = inputModalities,
        reasoningLevels = if (ModelAbility.REASONING in abilities) listOf(ReasoningLevel.HIGH) else emptyList(),
    )
}
