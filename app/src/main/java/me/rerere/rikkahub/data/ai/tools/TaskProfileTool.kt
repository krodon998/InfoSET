package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.data.runtime.TaskRequestProfile

internal fun taskProfileTool(
    currentId: String, conversationId: Uuid, runtime: RuntimeModelExecutor,
    settingsStore: SettingsStore, home: DaddyHomeRepository,
) = Tool(
    name = "task_runtime_profile",
    description = "调整本次任务的工作模式、上下文、输出、召回与工具预算、推理程度和候选模型。Read, set, export, import or restore this chat task's overrides. costBudgetMicros is a task-wide estimate in millionths of USD using configured model prices. The next provider step is capped or stopped if unaffordable or unpriced. Limits are applied on the next provider step. Read returns the model pool, status and recorded profile changes. For completed tasks in this conversation supply taskId with read. Settings defaults are preserved.",
    parameters = {
        InputSchema.Obj(buildJsonObject {
            for (key in listOf("action", "taskId", "profile", "reasoning", "model"))
                put(key, buildJsonObject { put("type", "string") })
            for (key in listOf("contextTokens", "outputTokens", "recallTokens", "toolTokens", "costBudgetMicros"))
                put(key, buildJsonObject { put("type", "integer") })
            put("document", buildJsonObject { put("type", buildJsonArray { add("object"); add("null") }) })
        }, listOf("action"))
    },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        val reading = action in setOf("read", "export")
        require(reading || action in setOf("set", "restore", "import"))
        val id = args["taskId"]?.jsonPrimitive?.content ?: currentId
        require(reading || id == currentId)
        val task = runtime.state.value.tasks.first { it.taskId == id && it.conversationId == conversationId }
        val updated = if (reading) task else {
            val next = if (action == "restore") null else if (action == "import") {
                args.getValue("document").takeUnless { it == JsonNull }?.let {
                    Json.decodeFromJsonElement(TaskRequestProfile.serializer(), it).also { profile ->
                        TaskRequestProfile.preset(profile.name)
                    }
                }
            } else {
                val base = args["profile"]?.let { TaskRequestProfile.preset(it.jsonPrimitive.content) }
                    ?: task.profileChanges.lastOrNull()?.profile ?: TaskRequestProfile.preset("custom")
                base.copy(
                    contextTokens = args["contextTokens"]?.jsonPrimitive?.int ?: base.contextTokens,
                    outputTokens = args["outputTokens"]?.jsonPrimitive?.int ?: base.outputTokens,
                    recallTokens = args["recallTokens"]?.jsonPrimitive?.int ?: base.recallTokens,
                    toolTokens = args["toolTokens"]?.jsonPrimitive?.int ?: base.toolTokens,
                    costBudgetMicros = args["costBudgetMicros"]?.jsonPrimitive?.long ?: base.costBudgetMicros,
                    reasoning = args["reasoning"]?.jsonPrimitive?.content?.uppercase()?.let { ReasoningLevel.valueOf(it) } ?: base.reasoning,
                    model = args["model"]?.jsonPrimitive?.content?.let { key ->
                        task.routingSnapshot.candidates.first { "${it.providerId}/${it.modelId}" == key }
                    } ?: base.model,
                )
            }
            runtime.changeRequestProfile(id, conversationId, next)
        }
        val providers = settingsStore.awaitLoaded().providers.associateBy { it.id }
        val active = runtime.effectiveRequestProfile(updated)
        val detail = runtime.taskDetail(id)
        listOf(UIMessagePart.Text(buildJsonObject {
            if (action == "export") {
                val recorded = task.profileChanges.lastOrNull()?.profile
                put("document", recorded?.let { Json.encodeToJsonElement(TaskRequestProfile.serializer(), it) } ?: JsonNull)
            }
            put("estimatedCostMicros", detail?.estimatedCostMicros)
            put("currency", "USD")
            put("actualSteps", buildJsonArray { detail?.attempts?.forEach { attempt -> add(buildJsonObject {
                put("model", attempt.actualModel ?: attempt.modelName)
                put("reasoning", attempt.reasoningLevel)
                put("costMicros", attempt.estimatedCostMicros)
                put("contextTokens", attempt.contextBlocks.sumOf { it.estimatedTokens.toLong() })
            }) } })
            put("taskId", id); put("status", updated.status.name)
            put("activeProfile", active?.let { Json.encodeToJsonElement(TaskRequestProfile.serializer(), it) } ?: JsonNull)
            put("modelPool", buildJsonArray {
                for (ref in updated.routingSnapshot.candidates) {
                    val provider = providers[ref.providerId]
                    val model = provider?.models?.find { it.id == ref.modelId }
                    add(buildJsonObject {
                        put("key", "${ref.providerId}/${ref.modelId}")
                        put("provider", provider?.name)
                        put("model", model?.modelId)
                        put("displayName", model?.displayName)
                        put("contextLength", model?.contextLength)
                        put("maxOutputTokens", model?.maxOutputTokens)
                        put("abilities", buildJsonArray { model?.abilities?.forEach { add(it.name) } })
                    })
                }
            })
            put("attempts", buildJsonArray {
                for (attempt in runtime.state.value.attempts.filter { it.taskId == id }) add(buildJsonObject {
                    put("step", attempt.stepKey)
                    put("model", attempt.modelName)
                    put("status", attempt.status.name)
                    put("fallback", attempt.fallbackReason)
                })
            })
            put("profiles", buildJsonArray { listOf("daily","work","deep_work","creative","cheap","minimal","debug","custom").forEach { add(it) } })
            put("history", buildJsonArray { updated.profileChanges.forEach { change -> add(buildJsonObject {
                put("at", change.at)
                put("profile", change.profile?.let { Json.encodeToJsonElement(TaskRequestProfile.serializer(), it) } ?: JsonNull)
            }) } })
        }.toString()))
    },
)
