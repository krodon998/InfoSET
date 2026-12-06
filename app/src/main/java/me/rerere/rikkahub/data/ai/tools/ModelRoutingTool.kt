package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import kotlin.uuid.Uuid

@Serializable
internal data class RoutingChange(val actor: Uuid, val operation: ModelOperation, val before: OperationModelPool?, val after: OperationModelPool?)

internal fun modelRoutingTool(actor: Uuid, store: SettingsStore, home: DaddyHomeRepository, directory: File) = Tool(
    name = "model_routing",
    description = "检查各任务类型可用模型、配置授权候选与主/备用顺序、恢复继承默认值或撤销。read/export 返回 configuredPool 只读快照；set 只用 order 定义完整授权池与顺序；import 只用 importPool。Credentials are never returned.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content !in setOf("read","export") },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("operation", buildJsonObject { put("type", "string"); put("enum", JsonArray(ModelOperation.entries.map { JsonPrimitive(it.name) })) })
        put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("read","export","import","set","inherit","rollback").map(::JsonPrimitive))) })
        put("policyVersion", buildJsonObject { put("type","integer") })
        put("order", buildJsonObject {
            put("type","array")
            put("description", "action=set only. Complete ordered authorized candidate pool; this may add or remove candidates.")
            put("items", buildJsonObject { put("type","string") })
        })
        put("importPool", buildJsonObject {
            put("type", buildJsonArray { add("object"); add("null") })
            put("description", "action=import only. Imported pool document. configuredPool in results is read-only.")
        })
        put("receipt", buildJsonObject { put("type","string") })
    }, listOf("operation", "action")) },
    execute = { raw -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val op = ModelOperation.valueOf(args.getValue("operation").jsonPrimitive.content)
        val action = args.getValue("action").jsonPrimitive.content
        require(action in setOf("read", "export", "import", "set", "inherit", "rollback"))
        val snapshots = EncryptedSnapshotStore(directory, RoutingChange.serializer())
        var receipt: UUID? = null
        if (action !in setOf("read","export")) {
            home.requireCapability(DaddyCapability.MODEL_SWITCH)
            home.requireCapability(DaddyCapability.SETTINGS_WRITE)
            val version = args.getValue("policyVersion").jsonPrimitive.long
            val inverse = if (action == "rollback") snapshots.read(UUID.fromString(args.getValue("receipt").jsonPrimitive.content))
                .also { require(it.actor == actor && it.operation == op) } else null
            store.update { settings ->
                check(settings.modelRoutingPolicy.version == version) { "模型设置已变动，请重新读取" }
                val old = settings.modelRoutingPolicy.pools.find { it.operation == op }
                val next = when (action) {
                    "import" -> {
                        val value = args.getValue("importPool")
                        if (value == JsonNull) settings.withoutOperationModelPool(op) else {
                            val imported = Json.decodeFromJsonElement(OperationModelPool.serializer(), value)
                            require(imported.operation == op && imported.allowedCandidates.distinct() == imported.allowedCandidates)
                            val available = settings.providers.flatMap { p ->
                                p.models.filter { it.supportsOperation(op) }.map { ModelCandidateRef(p.id, it.id) }
                            }.toSet()
                            require(available.containsAll(imported.allowedCandidates)) { "目标设备缺少候选模型" }
                            settings.withOrderedPool(op, imported.allowedCandidates, imported.priority)
                        }
                    }
                    "inherit" -> settings.withoutOperationModelPool(op)
                    "rollback" -> {
                        check(old == inverse!!.after) { "候选池已有后续修改" }
                        val before = inverse.before
                        if (before == null) settings.withoutOperationModelPool(op)
                        else settings.withOrderedPool(op, before.allowedCandidates, before.priority)
                    }
                    else -> {
                        val available = settings.providers.filter { it.enabled }.flatMap { p ->
                            p.models.filter { it.supportsOperation(op) }.map { ModelCandidateRef(p.id, it.id) }
                        }.associateBy { "${it.providerId}/${it.modelId}" }
                        val keys = args.getValue("order").jsonArray.map { it.jsonPrimitive.content }
                        val unknown = keys.filterNot(available::containsKey)
                        require(unknown.isEmpty()) { "不能添加当前不可用的候选：${unknown.joinToString()}" }
                        val ordered = keys.map(available::getValue)
                        require(ordered.isNotEmpty()) { "候选池不能为空" }
                        require(ordered.distinct() == ordered) { "候选不能重复" }
                        settings.withOrderedPool(op, ordered, ordered)
                    }
                }
                if (next != settings) {
                    val id = UUID.randomUUID()
                    snapshots.write(id, RoutingChange(actor, op, old, next.modelRoutingPolicy.pools.find { it.operation == op }))
                    receipt = id
                }
                next
            }
            receipt?.let { home.recordAudit("MODEL_ROUTING_CHANGE", DaddyCapability.MODEL_SWITCH, actor.toString(), it.toString(), "SUCCEEDED", op.name, "CHAT_TOOL") }
        }
        val current = store.awaitLoaded()
        val result = buildJsonObject {
            put("policyVersion", current.modelRoutingPolicy.version)
            put("operation", op.name)
            put("receipt", receipt?.toString())
            put("configuredPool", current.modelRoutingPolicy.pools.find { it.operation == op }?.let { Json.encodeToJsonElement(OperationModelPool.serializer(), it) } ?: JsonNull)
            put("available", buildJsonArray {
                for (p in current.providers) for (m in p.models.filter { it.supportsOperation(op) }) add(buildJsonObject {
                    put("key", "${p.id}/${m.id}")
                    put("provider", p.name)
                    put("enabled", p.enabled)
                    put("model", m.modelId)
                    put("type", m.type.name)
                    put("abilities", buildJsonArray {
                        m.abilities.forEach { add(it.name) }
                    })
                    put("inputModalities", buildJsonArray {
                        m.inputModalities.forEach { add(it.name) }
                    })
                    put("builtInTools", buildJsonArray {
                        m.tools.forEach { tool ->
                            add(
                                when (tool) {
                                    me.rerere.ai.provider.BuiltInTools.Search -> "search"
                                    me.rerere.ai.provider.BuiltInTools.UrlContext -> "url_context"
                                    me.rerere.ai.provider.BuiltInTools.ImageGeneration -> "image_generation"
                                }
                            )
                        }
                    })
                    put("contextLength", m.contextLength)
                    put("maxOutputTokens", m.maxOutputTokens)
                })
            })
            put("effective", buildJsonArray { current.resolveModelCandidates(op).forEach { add("${it.ref.providerId}/${it.ref.modelId}") } })
        }
        listOf(UIMessagePart.Text(result.toString()))
    } },
)
