package me.rerere.rikkahub.data.ai.tools

import me.rerere.rikkahub.data.ai.prompts.segmentText

import me.rerere.rikkahub.data.ai.prompts.TaskPrompt

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.MemoryStageReader
import me.rerere.rikkahub.data.ai.stageActor
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.ai.backgroundTextGenerationParams
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.enabledModelCandidates
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.MemorySegmentService
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import kotlin.uuid.Uuid

internal fun regenerateSegmentTool(
    library: String, assistantId: Uuid, conversationId: Uuid, service: MemorySegmentService,
    runtime: RuntimeModelExecutor, store: SettingsStore, home: DaddyHomeRepository,
    background: MemoryStageReader,
) = Tool(
    name = "memory_regenerate_segment",
    description = "Generate one source-linked memory segment from selected atom IDs. Supply /segments/name.md and the current version (or new). Optional preferredModel is a provider/model candidate key from the memory processing pool. Returns the actual model and an undoable memory_segment operationId.",
    parameters = {
        InputSchema.Obj(buildJsonObject {
            for (name in listOf("path", "ifVersion", "preferredModel")) put(name, buildJsonObject { put("type", "string") })
            put("sourceAtomIds", buildJsonObject {
                put("type", "array"); put("items", buildJsonObject { put("type", "string") })
            })
        }, listOf("path", "ifVersion", "sourceAtomIds"))
    },
    execute = { raw ->
        val args = raw.jsonObject
        val preferred = args["preferredModel"]?.jsonPrimitive?.content
        suspend fun checkAccess() {
            check(store.awaitLoaded().stageActor(library, assistantId) != null) { "记忆库或助手已变动" }
            home.requireCapability(DaddyCapability.TOOL_EXECUTE)
            home.requireCapability(DaddyCapability.MEMORY_READ)
            home.requireCapability(DaddyCapability.MEMORY_WRITE)
            if (preferred != null) home.requireCapability(DaddyCapability.MODEL_SWITCH)
        }
        checkAccess()
        val path = args.getValue("path").jsonPrimitive.content
        val version = args.getValue("ifVersion").jsonPrimitive.content
        check((service.versionForRewrite(library, path) ?: MemoryRepository.NEW_FILE_VERSION) == version) { "Segment version conflict" }
        val ids = args.getValue("sourceAtomIds").jsonArray.map { it.jsonPrimitive.content }
        val evidence = service.generationEvidence(library, ids)
        val sources = evidence.associate { it.id to it.statement }
        val payload = buildJsonArray {
            evidence.forEach { source -> add(buildJsonObject {
                put("id", source.id); put("statement", source.statement)
                source.occurredAt?.let { put("occurredAt", it) }
            }) }
        }.toString()
        require(payload.length <= 64_000 && evidence.none { findForbiddenMemoryContent(it.statement) != null }) { "Selected evidence exceeds allowed input" }
        val operation = ModelOperation.MEMORY_ORGANIZE
        val candidate = preferred?.let { key ->
            store.awaitLoaded().enabledModelCandidates(operation).first { "${it.ref.providerId}/${it.ref.modelId}" == key }.ref
        }
        val task = "segment:${Uuid.random()}"
        var receipt: Pair<String, MemoryFile?>? = null
        runtime.executeSingleStep(
            taskId = task, operation = operation, checkpointRef = task,
            usageTag = UsageTag(UsageSource.MEMORY, assistantId, conversationId), preferredCandidate = candidate,
            request = { prepared ->
                checkAccess()
                val context = background.read(store.awaitLoaded(), library, assistantId, "记忆片段重写", sources)
                val params = backgroundTextGenerationParams(prepared.model.copy(tools = emptySet()), conversationId)
                runtime.annotateAttempt(prepared.attempt.id, params)
                val result = prepared.provider.generateText(
                    providerSetting = prepared.providerSetting,
                    messages = listOf(UIMessage.system(context + "\n" + TaskPrompt.SEGMENT.resolve(
                        store.awaitLoaded().assistants.single { it.id == assistantId }, segmentText)), UIMessage.user(payload)),
                    params = params,
                )
                result.message.toText().trim() to "${prepared.providerSetting.id}/${prepared.model.modelId}"
            },
            commit = { (body, model) ->
                checkAccess()
                require(body.isNotEmpty() && findForbiddenMemoryContent(body) == null) { "Invalid generated segment" }
                background.validate(store.awaitLoaded(), library, assistantId, sources)
                receipt = service.write(library, path, version, body, ids, null, null, null, evidence, model)
            },
        )
        val (operationId, file) = checkNotNull(receipt)
        listOf(UIMessagePart.Text(segmentOutput(operationId, file).toString()))
    },
)
