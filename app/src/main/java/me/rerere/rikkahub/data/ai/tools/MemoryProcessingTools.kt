package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.EmbeddingGenerationParams
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.ai.vectorCandidates
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.data.datastore.withOrderedPool
import kotlin.math.sqrt
import kotlin.uuid.Uuid

internal val memoryStages = listOf(ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE, ModelOperation.MEMORY_EMBED)

internal fun Settings.rankMemoryStage(stage: ModelOperation, ordered: List<String>): Settings {
    require(stage in memoryStages)
    val pool = requireNotNull(modelRoutingPolicy.pools.find { it.operation == stage }) { "请先为此步骤选择候选模型" }
    val byKey = pool.allowedCandidates.associateBy { "${it.providerId}/${it.modelId}" }
    require(ordered.none { it !in byKey }) { "不能新增未授权候选，请先添加" }
    require(ordered.distinct().size == ordered.size) { "候选排序不能重复" }
    require(ordered.size == byKey.size) { "排序必须包含本步骤已授权的全部候选" }
    val priority = ordered.map(byKey::getValue)
    return withOrderedPool(stage, pool.allowedCandidates, priority)
}

internal fun memoryStageTool(store: SettingsStore, home: DaddyHomeRepository, library: String) = Tool(
    name = "memory_stage_models",
    description = "Inspect memory-stage model pools and rank already-authorized candidates. priority only reorders the current authorized pool; add or remove candidates in memory settings or with model_routing action=set. Also reads or updates GitHub multi-device sync settings.",
    parameters = { InputSchema.Obj(properties = buildJsonObject {
        put("sync_directory", buildJsonObject { put("type", "string"); put("description", "Sync folder relative to the authorized repository prefix. Empty restores the default.") })
        put("sync_binding", buildJsonObject { put("type", "string"); put("description", "Existing repository binding ID. Empty restores Aire-memory.") })
        put("sync_enabled", buildJsonObject { put("type", "boolean") })
        for (key in listOf("sync_start_hour", "sync_end_hour")) put(key, buildJsonObject {
            put("type", "integer"); put("minimum", 0); put("maximum", 23)
        })
        put("sync_order", buildJsonObject { put("type", "array"); put("description", "Rank already selected GitHub sync categories only."); put("items", buildJsonObject { put("type", "string") }) })
        put("stage", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { memoryStages.forEach { add(it.name) } }) })
        put("priority", buildJsonObject {
            put("type", "array")
            put("description", "Reorder already-authorized candidates only. It cannot add or remove candidates.")
            put("items", buildJsonObject { put("type", "string") })
        })
    }, required = emptyList()) },
    execute = { args ->
        val obj = args.jsonObject
        if (obj.keys.any { it.startsWith("sync_") }) {
            home.requireCapability(DaddyCapability.SETTINGS_WRITE)
            val binding = obj["sync_binding"]?.jsonPrimitive?.content?.ifBlank { null }
            if (binding != null) require(home.observeRepositoryBindings().first().any { it.id == binding })
            store.update { s -> s.updateMemorySync(library) { current ->
                val order = obj["sync_order"]?.jsonArray?.map { MemorySyncCategory.valueOf(it.jsonPrimitive.content) }
                val next = (order?.let(current::ranked) ?: current).copy(
                    bindingId = if ("sync_binding" in obj) binding else current.bindingId,
                    directory = if ("sync_directory" in obj) syncDirectory(obj.getValue("sync_directory").jsonPrimitive.content) else current.directory,
                    startHour = obj["sync_start_hour"]?.jsonPrimitive?.int ?: current.startHour,
                    endHour = obj["sync_end_hour"]?.jsonPrimitive?.int ?: current.endHour,
                    enabled = obj["sync_enabled"]?.jsonPrimitive?.boolean ?: current.enabled,
                )
                require(next.startHour in 0..23 && next.endHour in 0..23 && (!next.enabled || next.categories.isNotEmpty()))
                next
            } }
        }
        obj["priority"]?.jsonArray?.let { list ->
            home.requireCapability(DaddyCapability.SETTINGS_WRITE)
            val stage = ModelOperation.valueOf(obj.getValue("stage").jsonPrimitive.content)
            store.update { it.rankMemoryStage(stage, list.map { id -> id.jsonPrimitive.content }) }
        }
        val settings = store.awaitLoaded()
        listOf(UIMessagePart.Text(buildJsonObject {
            val sync = settings.memorySync[library] ?: MemorySyncPolicy()
            put("bound_repositories", buildJsonArray {
                home.observeRepositoryBindings().first().forEach { binding -> add(buildJsonObject {
                    put("id", binding.id); put("repository", "${binding.owner}/${binding.repository}")
                }) }
            })
            put("sync_directory", sync.root(library)); put("sync_binding", sync.bindingId)
            put("sync_enabled", sync.enabled); put("sync_start_hour", sync.startHour); put("sync_end_hour", sync.endHour)
            put("sync_order", buildJsonArray { settings.memorySync[library]?.categories.orEmpty().forEach { add(it.name) } })
            memoryStages.forEach { stage -> put(stage.name, buildJsonArray {
                val pool = settings.effectiveModelPool(stage)
                settings.resolveModelCandidates(stage).forEach { c -> add(buildJsonObject {
                    put("key", "${c.ref.providerId}/${c.ref.modelId}"); put("model", c.model.modelId)
                    put("priority", pool?.priority?.indexOf(c.ref)?.takeIf { it >= 0 }?.plus(1))
                }) }
            }) }
        }.toString()))
    },
)

internal class MemoryVectorRecall(
    private val atoms: AtomicMemoryRepository,
    private val runtime: RuntimeModelExecutor,
    private val archive: ConversationRepository,
) {
    private data class Key(val library: String, val provider: String, val model: String, val atom: String, val text: String)
    private val vectors = android.util.LruCache<Key, List<Float>>(1024)
    private val queries = android.util.LruCache<Key, List<Float>>(32)

    fun tool(assistant: Assistant, scopeKeys: suspend () -> Set<String>) = Tool(
        name = "memory_vector_recall",
        description = "Rerank up to 48 locally matched memories with the selected embedding model. Returns up to six matches, stable IDs and sources.",
        parameters = { InputSchema.Obj(properties = buildJsonObject {
            put("query", buildJsonObject { put("type", "string") })
        }, required = listOf("query")) },
        execute = { args ->
            val query = args.jsonObject.getValue("query").jsonPrimitive.content.trim()
            require(query.isNotEmpty() && query.length <= 4096)
            val library = assistant.memoryId
            val scopes = atoms.recallScopes(library)
            val active = scopeKeys()
            suspend fun focus(): me.rerere.rikkahub.data.ai.RecallIntent {
                val windows = archive.observeBranchMetadata(assistant.id).first()
                    .mapNotNull { it.join?.archiveId?.toString() }.toSet()
                return me.rerere.rikkahub.data.ai.RecallIntent(query, windows)
            }
            val intent = focus()
            val excluded = atoms.excludedSources(library, intent)
            val records = vectorCandidates(query, atoms.observeAtoms(library).first().filter {
                it.id !in excluded && scopes[it.id]?.let { scope -> scope !in active } != true
            }, intent.excludedWindows)
            val task = "memory-vector:${Uuid.random()}"
            val result = if (records.isEmpty()) emptyList() else runtime.executeSingleStep(
                taskId = task, operation = ModelOperation.MEMORY_EMBED, checkpointRef = task,
                usageTag = UsageTag(UsageSource.MEMORY, assistant.id),
                request = { step ->
                    val provider = step.providerSetting
                    suspend fun embed(texts: List<String>): List<List<Float>> {
                        val values = step.provider.generateEmbedding(provider, EmbeddingGenerationParams(step.model, texts)).embeddings
                        require(values.size == texts.size && values.all { row -> row.isNotEmpty() && row.all(Float::isFinite) })
                        return values
                    }
                    val providerKey = provider.id.toString() + "/" + provider::class.simpleName + "/" + step.model.id
                    val queryKey = Key(library, providerKey, step.model.modelId, "", query)
                    val cue = queries.get(queryKey) ?: embed(listOf(query)).single().also { queries.put(queryKey, it) }
                    records.chunked(24).flatMap { batch ->
                        val keys = batch.map { Key(library, providerKey, step.model.modelId, it.id, it.statement.take(4096)) }
                        val missing = keys.filter { vectors.get(it) == null }
                        if (missing.isNotEmpty()) {
                            missing.zip(embed(missing.map { it.text })).forEach { (key, value) -> vectors.put(key, value) }
                        }
                        batch.zip(keys).mapNotNull { (atom, key) ->
                            vectors.get(key)?.let { vec -> atom to cosine(cue, vec) }
                        }
                    }.filter { it.second >= .40 }.sortedByDescending { it.second }
                },
            )
            listOf(UIMessagePart.Text(buildJsonArray {
                val latestScopes = atoms.recallScopes(library)
                val latestKeys = scopeKeys()
                val current = focus()
                val blocked = atoms.excludedSources(library, current)
                var budget = current.budget
                val used = mutableMapOf<String, Int>()
                val seen = mutableListOf<String>()
                result.forEach { (atom, score) ->
                    val source = atom.sourceRef.orEmpty().substringBefore('#')
                    if (seen.size >= current.limit || atom.id in blocked || current.personal(atom) || (used[source] ?: 0) >= current.sourceLimit ||
                        seen.any { me.rerere.rikkahub.data.ai.sameRecallEvidence(it, atom.statement) }) return@forEach
                    if (atoms.getAtom(library, atom.id) != atom || latestScopes[atom.id]?.let { it !in latestKeys } == true) return@forEach
                    val item = buildJsonObject {
                        val excerpt = atom.statement.take(if (current.short) 96 else 360).dropLastWhile { it.isHighSurrogate() }
                        put("id", atom.id); put("statement", excerpt); put("score", score); put("source", atom.sourceRef)
                        if (excerpt.length < atom.statement.length) put("truncated", true)
                    }
                    val cost = me.rerere.rikkahub.data.ai.ContextComposer.estimateTextTokens(item.toString()) + 2
                    if (cost <= budget) {
                        add(item)
                        used[source] = (used[source] ?: 0) + 1
                        seen.add(atom.statement)
                        budget -= cost
                    }
                }
            }.toString()))
        },
    )
}

internal fun cosine(a: List<Float>, b: List<Float>): Double {
    require(a.size == b.size)
    var dot = 0.0; var left = 0.0; var right = 0.0
    for (i in a.indices) {
        val x = a[i].toDouble(); val y = b[i].toDouble()
        dot += x * y; left += x * x; right += y * y
    }
    return if (left == 0.0 || right == 0.0) 0.0 else dot / sqrt(left * right)
}

internal fun ledgerTool(
    assistant: Assistant,
    github: GitHubHomeGateway,
    home: DaddyHomeRepository,
    files: MemoryRepository,
    ledger: AireLedger,
) = Tool(
    name = "memory_ledger",
    description = "查看长期记忆账本绑定状态，或刷新用户已接入的 Aire-memory 账本并归类。只读 GitHub，返回本机版本和数量，不返回原文。",
    parameters = { InputSchema.Obj(properties = buildJsonObject {
        put("action", buildJsonObject {
            put("type", "string")
            put("enum", buildJsonArray { add("status"); add("refresh") })
        })
    }, required = listOf("action")) },
    execute = { args ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.MEMORY_READ)
        val library = assistant.memoryId
        require(args.jsonObject.keys == setOf("action"))
        val action = args.jsonObject.getValue("action").jsonPrimitive.content
        require(action == "status" || action == "refresh")
        val receipt = if (action == "refresh") {
            home.requireCapability(DaddyCapability.MEMORY_WRITE)
            ledger.refresh(library, github,
                me.rerere.rikkahub.data.memory.universe.UniverseActor.Aire(assistant.id.toString()))
        } else null
        val revision = receipt?.revision ?: files.getFile(library, AIRE_LEDGER_LOCAL)?.ledgerRevision()
        listOf(UIMessagePart.Text(buildJsonObject {
            put("connected", revision != null)
            put("revision", revision)
            put("path", AIRE_LEDGER_REMOTE)
            put("writeback", false)
            receipt?.let {
                put("total", it.total)
                put("added", it.added)
                put("retired", it.retired)
                put("placed", it.placed)
                put("unchanged", it.unchanged)
            }
        }.toString()))
    },
)

/** The UI and Aire share a serial lane and the same evidence-checked publisher. */
internal fun memoryReviewTool(
    assistant: Assistant, store: SettingsStore, home: DaddyHomeRepository,
    scheduler: Lazy<me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler>,
) = Tool(
    name = "memory_review",
    description = "查看当前库整理状态。ledger 用星系 ID 更新该星系长期账本。decide 汇总各星系，更新聊天及记忆处理使用的常驻内容。写入会调用忆脉模型，按已有设置同步。仅返回计数和状态。",
    parameters = { InputSchema.Obj(properties = buildJsonObject {
        put("action", buildJsonObject {
            put("type", "string")
            put("enum", buildJsonArray { add("status"); add("ledger"); add("decide") })
        })
        put("galaxy_id", buildJsonObject {
            put("type", "string")
            put("description", "仅 ledger 必填，从 memory_galaxy_manage 的 list 取得。")
        })
    }, required = listOf("action")) },
    needsApproval = { it.jsonObject["action"] != JsonPrimitive("status") },
    execute = { raw ->
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        require(action in setOf("status", "ledger", "decide"))
        val galaxy = args["galaxy_id"]?.jsonPrimitive?.takeIf { it.isString }?.content
        if (action == "ledger") require(args.keys == setOf("action", "galaxy_id") && !galaxy.isNullOrBlank())
        else require(args.keys == setOf("action"))
        val library = assistant.memoryId
        val owner = assistant.id
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.MEMORY_READ)
        if (action != "status") home.requireCapability(DaddyCapability.MEMORY_WRITE)
        val settings = store.awaitLoaded()
        val actor = requireNotNull(settings.getAssistantById(owner))
        check(settings.assistantId == owner && actor.enableMemory && actor.memoryId == library) { "处理助手或记忆库已变化" }
        val worker = scheduler.value
        val active = worker.statusOf(library).first().running
        if (action != "status") {
            check(actor.atomizationModelEnabled) { "请先在原子提取里开启模型处理" }
            check(!active) { "当前记忆库正在整理，待本轮结束后再更新" }
        }
        val count = when (action) {
            "ledger" -> worker.refreshLedger(library, owner, requireNotNull(galaxy))
            "decide" -> worker.decideMemory(library, owner)
            else -> null
        }
        val sync = store.awaitLoaded().memorySync[library]
        listOf(UIMessagePart.Text(buildJsonObject {
            put("action", action)
            put("status", if (count != null) "completed" else if (active) "running" else "idle")
            count?.let { put(if (action == "ledger") "ledgers" else "selected", it) }
            put("model_enabled", actor.atomizationModelEnabled)
            put("ledger_sync_enabled", sync?.enabled == true && MemorySyncCategory.LEDGER in sync.categories)
        }.toString()))
    },
)
