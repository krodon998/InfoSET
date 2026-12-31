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
    description = "Inspect memory-stage model pools and rank already-authorized candidates. priority only reorders the current authorized pool; add or remove candidates in memory settings or with model_routing action=set. GitHub category mirroring is retired; use memory_ledger for the single canonical ledger.",
    parameters = { InputSchema.Obj(properties = buildJsonObject {
        put("stage", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { memoryStages.forEach { add(it.name) } }) })
        put("priority", buildJsonObject {
            put("type", "array")
            put("description", "Reorder already-authorized candidates only. It cannot add or remove candidates.")
            put("items", buildJsonObject { put("type", "string") })
        })
    }, required = emptyList()) },
    execute = { args ->
        val obj = args.jsonObject
        require(obj.keys.none { it.startsWith("sync_") }) { "旧分项同步已停止，请使用长期记忆总账本入口" }
        obj["priority"]?.jsonArray?.let { list ->
            home.requireCapability(DaddyCapability.SETTINGS_WRITE)
            val stage = ModelOperation.valueOf(obj.getValue("stage").jsonPrimitive.content)
            store.update { it.rankMemoryStage(stage, list.map { id -> id.jsonPrimitive.content }) }
        }
        val settings = store.awaitLoaded()
        listOf(UIMessagePart.Text(buildJsonObject {
            put("sync_enabled", settings.memorySync[library]?.canonicalWriteEnabled == true)
            put("sync_mode", "canonical_ledger_single_file")
            put("sync_path", AIRE_LEDGER_REMOTE)
            put("sync_writeback", settings.memorySync[library]?.canonicalWriteEnabled == true)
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

internal data class VectorRebindPlan(
    val owner: Uuid, val library: String, val atomId: String, val version: Long, val evidence: String,
    val sourceVersion: String, val candidate: ModelCandidateRef, val model: String, val route: String,
    val reservedMicros: Long,
)

internal class MemoryVectorRecall(
    context: android.content.Context,
    private val atoms: AtomicMemoryRepository,
    private val runtime: RuntimeModelExecutor,
    private val archive: ConversationRepository,
    private val records: MemoryRepository,
    private val store: SettingsStore,
    private val meter: me.rerere.rikkahub.data.runtime.MemoryMeter,
) {
    private val index = MemorySemanticIndex(context)
    private val queries = android.util.LruCache<String, List<Float>>(32)
    private fun route(step: me.rerere.rikkahub.data.runtime.RuntimePreparedModelStep): String {
        return route(step.providerSetting, step.model)
    }
    private fun route(provider: me.rerere.ai.provider.ProviderSetting, model: me.rerere.ai.provider.Model): String {
        val location = (provider as? me.rerere.ai.provider.ProviderSetting.ApiKey)?.baseUrl.orEmpty()
        return me.rerere.rikkahub.data.ai.memoryStamp(
            listOf(provider.id, provider::class.simpleName, location, model.id, model.modelId,
                model.customBodies).joinToString("\u0000"))
    }

    /** A selected atom must still belong to the current owner, with the exact
     * source proof shown at confirmation. No scoped sibling/private evidence is sent. */
    private suspend fun rebindAtom(owner: Uuid, library: String, atomId: String, version: Long):
        Triple<me.rerere.rikkahub.data.model.MemoryAtom, String, String> {
        val settings = store.awaitLoaded()
        val actor = requireNotNull(settings.getAssistantById(owner)) { "Agent 已变化" }
        check(settings.assistantId == owner && actor.memoryId == library && actor.enableMemory && !actor.isSecretary) {
            "当前 Agent 或记忆库已切换"
        }
        val archived = settings.assistants.filter { it.memoryId == library }.flatMap { a ->
            archive.observeBranchMetadata(a.id).first().mapNotNull { it.join?.archiveId?.toString() }
        }.toSet()
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archived)
        val atom = requireNotNull(atoms.getAtom(library, atomId)) { "原子已不存在" }
        check(atom.updatedAt == version && atom.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED &&
            atom.negativeFeedbackCount == 0 && !guard.personal(atom) && atom.id !in atoms.excludedSources(library, guard)) {
            "记忆版本、来源或权限已变化，请重新打开原子"
        }
        val scope = atoms.recallScopes(library)[atom.id]
        check(scope == null || scope == "library" || scope == "assistant:$owner") { "此原子需在其授权范围内查看；保留字词召回" }
        check(atom.statement.isNotBlank() && atom.statement.length <= 4096) { "请先精炼此原子；不会截断原文重新绑定" }
        val sources = atoms.sourcesOf(library, atom.id).toSet()
        val sourceStamps = mutableListOf<String>()
        for ((kind, ref) in sources.sortedWith(compareBy({ it.first }, { it.second }))) {
            val contentVersion = when (kind) {
                AtomicMemoryRepository.CHAT_SOURCE -> {
                    val id = runCatching { Uuid.parse(ref.substringBefore('#')) }.getOrNull()
                        ?: error("原文来源无法核验")
                    val chat = archive.getConversationById(id) ?: error("原文已不存在")
                    val sourceOwner = settings.getAssistantById(chat.assistantId)
                    check(sourceOwner?.enableMemory == true && sourceOwner.memoryId == library && id.toString() !in archived) {
                        "原文已撤回或不再获准"
                    }
                    val text = requireNotNull(AtomQueue.sourceText(chat, ref)) { "原文已撤回或不再获准" }
                    me.rerere.rikkahub.data.ai.memoryStamp(text)
                }
                AtomicMemoryRepository.MARKDOWN_SOURCE -> requireNotNull(records.getFile(library, ref)) {
                    "来源账本已不存在"
                }.version
                else -> "" // manually entered source labels are not fabricated archive evidence
            }
            sourceStamps += me.rerere.rikkahub.data.ai.memoryStamp("$kind/$ref/$contentVersion")
        }
        // Match exactly the key the live hybrid retrieval uses. The extra live
        // source-version stamp is required for confirmation, not stored as a fake vector key.
        val evidence = semanticEvidence(atom, atoms.ledgerSourceEdges(library)[atom.id].orEmpty(), scope)
        return Triple(atom, evidence, me.rerere.rikkahub.data.ai.memoryStamp(sourceStamps.joinToString("/")))
    }

    suspend fun prepareRebind(owner: Uuid, library: String, atomId: String, version: Long): VectorRebindPlan {
        val (atom, evidence, sourceVersion) = rebindAtom(owner, library, atomId, version)
        val effective = store.awaitLoaded().routingForTaskProfile(owner, ModelOperation.MEMORY_EMBED, "向量", "")
        val priority = effective.effectiveModelPool(ModelOperation.MEMORY_EMBED)?.priority.orEmpty()
        val candidate = effective.enabledModelCandidates(ModelOperation.MEMORY_EMBED).sortedBy {
            priority.indexOf(it.ref).takeIf { i -> i >= 0 } ?: Int.MAX_VALUE
        }.firstOrNull() ?: error("尚未配置可用的记忆向量模型；仍可使用字词召回")
        val provider = requireNotNull(effective.providers.firstOrNull { it.id == candidate.ref.providerId })
        val limits = meter.load().limits
        check(limits.enabled && !limits.paused) { "请先启用记忆费用预算，并确认记忆模型未暂停" }
        val meterKey = "${provider.id}/${candidate.model.id}/${candidate.model.modelId}"
        val price = limits.prices[meterKey]?.takeIf { it.valid() } ?: error("请先填写当前向量模型的人民币单价")
        val reserve = me.rerere.rikkahub.data.runtime.MemoryCostPolicy().reserve(price,
            atom.statement.toByteArray().size + 16, 0) ?: error("无法安全估算本次向量费用")
        return VectorRebindPlan(owner, library, atomId, version, evidence, sourceVersion, candidate.ref, candidate.model.modelId,
            route(provider, candidate.model), reserve)
    }

    /** One explicitly approved request on the same route and evidence. The Runtime
     * wrapping provider reserves budget atomically; do not retry/fallback on failure. */
    suspend fun rebind(plan: VectorRebindPlan) {
        check(prepareRebind(plan.owner, plan.library, plan.atomId, plan.version) == plan) {
            "向量模型、费用或原子证据已变化，请重新确认"
        }
        val task = "memory-vector-rebind:" + Uuid.random()
        var step: me.rerere.rikkahub.data.runtime.RuntimePreparedModelStep? = null
        var completed = false
        try {
            val active = runtime.prepareStep(task, ModelOperation.MEMORY_EMBED, "model:0", task,
                UsageTag(UsageSource.MEMORY, plan.owner, memoryTask = task, memoryStage = "向量"),
                preferredCandidate = plan.candidate)
            step = active
            check(ModelCandidateRef(active.providerSetting.id, active.model.id) == plan.candidate && route(active) == plan.route) {
                "原向量模型当前不可用；没有发送替代请求"
            }
            val (atom, evidence, sourceVersion) = rebindAtom(plan.owner, plan.library, plan.atomId, plan.version)
            check(evidence == plan.evidence && sourceVersion == plan.sourceVersion && prepareRebind(plan.owner, plan.library, plan.atomId, plan.version) == plan) {
                "权限、模型或预算已变化；未发送"
            }
            val values = active.provider.generateEmbedding(active.providerSetting,
                EmbeddingGenerationParams(active.model, listOf(atom.statement))).embeddings.single()
            require(values.size in 1..4096 && values.all(Float::isFinite)) { "向量返回无效" }
            runtime.finishSingleStepSucceeded(task, active.attempt.id)
            completed = true
            val (_, liveProof, liveSourceVersion) = rebindAtom(plan.owner, plan.library, plan.atomId, plan.version)
            check(liveProof == evidence && liveSourceVersion == sourceVersion && prepareRebind(plan.owner, plan.library, plan.atomId, plan.version).route == plan.route) {
                "模型或证据已变化，未写入旧向量"
            }
            index.put(plan.library, listOf(IndexedSemanticVector(plan.route, plan.atomId, evidence, values)))
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                if (!completed) runCatching { runtime.abandonTask(task, "vector_rebind_interrupted") }
            }
            throw cancel
        } catch (failure: Exception) {
            if (!completed) {
                step?.let { runCatching { runtime.finishFailed(it.attempt.id, failure) } }
                runCatching { runtime.abandonTask(task, "vector_rebind_failed") }
            }
            throw failure
        }
    }

    private suspend fun focus(assistant: Assistant, query: String): me.rerere.rikkahub.data.ai.RecallIntent {
        val windows = archive.observeBranchMetadata(assistant.id).first()
            .mapNotNull { it.join?.archiveId?.toString() }.toSet()
        return me.rerere.rikkahub.data.ai.RecallIntent(query, windows)
    }

    private suspend fun rank(
        assistant: Assistant, query: String, keys: Set<String>, coldIndex: Boolean, allowQuery: Boolean,
    ): Map<String, SemanticRecallHit> {
        val library = assistant.memoryId
        val intent = focus(assistant, query)
        if (intent.quiet || intent.short || intent.sensitive(query)) return emptyMap()
        val scopes = atoms.recallScopes(library)
        val excluded = atoms.excludedSources(library, intent)
        val edges = atoms.ledgerSourceEdges(library)
        val eligible = atoms.getAtoms(library).filter { it.id !in excluded &&
            scopes[it.id]?.let { scope -> scope !in keys } != true && intent.accepts(it) && !intent.personal(it) &&
            it.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED }
        if (eligible.isEmpty()) return emptyMap()
        val task = "memory-vector:" + Uuid.random()
        if (!coldIndex && (!index.hasAny(library) || !allowQuery && queries.size() == 0)) return emptyMap()
        var prepared: me.rerere.rikkahub.data.runtime.RuntimePreparedModelStep? = null
        var sent = false
        try {
            val step = runtime.prepareStep(task, ModelOperation.MEMORY_EMBED, "model:0", task,
                UsageTag(UsageSource.MEMORY, assistant.id, memoryStage = "向量"))
            prepared = step
            val lane = route(step)
            val stamps = eligible.associate { it.id to semanticEvidence(it, edges[it.id].orEmpty(), scopes[it.id]) }
            var cached = index.rows(library, lane)
            if (coldIndex) {
                // A manual vector request may index at most 48 locally relevant candidates.
                // Already indexed candidates from the entire authorized library then join.
                val missing = vectorCandidates(query, eligible, intent.excludedWindows).filter {
                    cached[it.id]?.evidence != stamps[it.id]
                }
                for (batch in missing.chunked(24)) {
                    sent = true
                    val vectors = step.provider.generateEmbedding(step.providerSetting,
                        EmbeddingGenerationParams(step.model, batch.map { it.statement.take(4096) })).embeddings
                    require(vectors.size == batch.size)
                    index.put(library, batch.zip(vectors).map { (atom, vec) ->
                        IndexedSemanticVector(lane, atom.id, stamps.getValue(atom.id), vec)
                    })
                }
                cached = index.rows(library, lane)
            }
            val available = eligible.mapNotNull { atom ->
                cached[atom.id]?.takeIf { it.evidence == stamps[atom.id] }?.let { atom to it }
            }
            val queryKey = me.rerere.rikkahub.data.ai.memoryStamp(library + "/" + lane + "/" +
                keys.sorted().joinToString(",") + "/" + query)
            val cue = if (available.isEmpty()) null else queries.get(queryKey) ?: if (!allowQuery) null else {
                sent = true
                step.provider.generateEmbedding(step.providerSetting, EmbeddingGenerationParams(step.model, listOf(query)))
                    .embeddings.single().also { values ->
                        require(values.isNotEmpty() && values.all(Float::isFinite))
                        queries.put(queryKey, values)
                    }
            }
            if (sent) runtime.finishSingleStepSucceeded(task, step.attempt.id)
            else runtime.abandonTask(task, "semantic_cache_only")
            prepared = null
            if (cue == null) return emptyMap()
            // Re-check authorization and evidence after the actual provider call.
            val nowScopes = atoms.recallScopes(library)
            val nowIntent = focus(assistant, query)
            val nowBlocked = atoms.excludedSources(library, nowIntent)
            val nowEdges = atoms.ledgerSourceEdges(library)
            val nowAtoms = atoms.getAtoms(library).associateBy { it.id }
            return available.mapNotNull { (atom, vector) ->
                val live = nowAtoms[atom.id] ?: return@mapNotNull null
                if (live.id in nowBlocked || nowScopes[live.id]?.let { it !in keys } == true ||
                    !nowIntent.accepts(live) || nowIntent.personal(live) ||
                    semanticEvidence(live, nowEdges[live.id].orEmpty(), nowScopes[live.id]) != vector.evidence ||
                    cue.size != vector.values.size) return@mapNotNull null
                val score = cosine(cue, vector.values)
                if (!score.isFinite()) null else live.id to SemanticRecallHit(score, vector.evidence)
            }.toMap()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                runCatching { runtime.abandonTask(task, "semantic_recall_interrupted") }
            }
            throw cancel
        } catch (failure: Exception) {
            // One candidate, one request lane: no automatic paid fallback. Local rank
            // remains available when the embedding endpoint or budget is unavailable.
            prepared?.let { runCatching { runtime.finishFailed(it.attempt.id, failure) } }
            runCatching { runtime.abandonTask(task, "semantic_recall_fallback") }
            return emptyMap()
        }
    }

    /** No cold indexing or mandatory paid embedding on normal chat. */
    suspend fun passive(assistant: Assistant, query: String, keys: Set<String>, allowPaidQuery: Boolean): Map<String, SemanticRecallHit> =
        kotlinx.coroutines.withTimeoutOrNull(6_000) { rank(assistant, query, keys, false, allowPaidQuery) }.orEmpty()

    fun tool(assistant: Assistant, scopeKeys: suspend () -> Set<String>) = Tool(
        name = "memory_vector_recall",
        description = "Hybrid memory recall using bounded authorized local matches and already indexed semantic evidence; lexical fallback when embeddings are unavailable.",
        parameters = { InputSchema.Obj(properties = buildJsonObject {
            put("query", buildJsonObject { put("type", "string") })
        }, required = listOf("query")) },
        execute = { args ->
            val query = args.jsonObject.getValue("query").jsonPrimitive.content.trim()
            require(query.isNotEmpty() && query.length <= 4096)
            val library = assistant.memoryId
            val active = scopeKeys()
            val semantic = rank(assistant, query, active, true, true)
            val current = focus(assistant, query)
            val blocked = atoms.excludedSources(library, current)
            val scopes = atoms.recallScopes(library)
            val keysNow = scopeKeys()
            val edges = atoms.ledgerSourceEdges(library)
            val ranked = atoms.getAtoms(library).filter {
                it.id !in blocked && scopes[it.id]?.let { scope -> scope !in keysNow } != true &&
                    current.accepts(it) && !current.personal(it) &&
                    it.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED
            }.mapNotNull { atom ->
                val hit = semantic[atom.id]?.takeIf {
                    it.evidence == semanticEvidence(atom, edges[atom.id].orEmpty(), scopes[atom.id]) &&
                        it.similarity >= assistant.recallPolicy.current.semanticThreshold
                }
                val lexical = current.relevance(atom)
                val score = me.rerere.rikkahub.data.ai.hybridRelevance(lexical, hit?.similarity,
                    assistant.recallPolicy.current.semanticThreshold, current)
                if (score <= 0) null else Triple(atom, score, hit)
            }.sortedByDescending { it.second }
            listOf(UIMessagePart.Text(buildJsonArray {
                var budget = current.budget
                val used = mutableMapOf<String, Int>()
                val seen = mutableListOf<String>()
                ranked.forEach { (atom, score, hit) ->
                    val source = atom.sourceRef.orEmpty().substringBefore('#')
                    if (seen.size >= current.limit || (used[source] ?: 0) >= current.sourceLimit ||
                        seen.any { me.rerere.rikkahub.data.ai.sameRecallEvidence(it, atom.statement) }) return@forEach
                    val item = buildJsonObject {
                        val excerpt = atom.statement.take(if (current.short) 96 else 360).dropLastWhile { it.isHighSurrogate() }
                        put("id", atom.id); put("statement", excerpt); put("score", score); put("source", atom.sourceRef)
                        put("ranking", if (hit != null) "hybrid" else "lexical")
                        hit?.let { put("semantic", it.similarity); put("evidence_version", it.evidence) }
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
        listOf(UIMessagePart.Text(buildJsonObject {
            put("action", action)
            put("status", if (count != null) "completed" else if (active) "running" else "idle")
            count?.let { put(if (action == "ledger") "ledgers" else "selected", it) }
            put("model_enabled", actor.atomizationModelEnabled)
            put("ledger_sync_enabled", settings.memorySync[library]?.canonicalWriteEnabled == true)
            put("ledger_sync_mode", "canonical_ledger_single_file")
        }.toString()))
    },
)
