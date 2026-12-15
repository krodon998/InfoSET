package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.gifts.MonthlyLifeLettersArchiveParser
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

private val githubHistoryActions = listOf("discover", "scan", "import", "verify", "rollback")

internal fun githubHistoricalImportTool(
    assistant: Assistant, github: GitHubHomeGateway, home: DaddyHomeRepository,
    history: HistoricalImportService, scheduler: RecoverySchedulerRepository,
) = Tool(
    name = "historical_import_github",
    description = "从已绑定 GitHub 批量导入十二封生活信、未来信、旧动态。discover 用 bindingId 和 query=manifest.json 或 blob 定位，after 翻页。生活信只需 scan 一份 manifest.json，原样传回 bindingId、repository、branch、revision、path、blob、scanHash 一次 import，勿逐封读写。verify 或 rollback 只需 operationId。普通历史 JSON 沿用 revision、path、blob。",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("import", "rollback") },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject {
            put("type", "string")
            put("enum", JsonArray(githubHistoryActions.map(::JsonPrimitive)))
        })
        for (key in listOf("bindingId", "repository", "query", "revision", "branch", "path", "blob", "after",
            "scanHash", "operationId")) put(key, buildJsonObject { put("type", "string") })
    }, listOf("action")) },
    execute = { raw -> withContext(Dispatchers.IO) {
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.contentOrNull
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val action = args.getValue("action").jsonPrimitive.content
        require(action in githubHistoryActions)
        val actor = assistant.id.toString()
        if (action == "verify" || action == "rollback") {
            val receipt = githubMonthlyReceipt(args, history, scheduler, actor)
            return@withContext listOf(UIMessagePart.Text(receipt.toString()))
        }
        if (action == "discover" && arg("bindingId") == null) {
            val bindings = github.readableArchiveBindings()
            return@withContext listOf(UIMessagePart.Text(buildJsonObject {
                put("bindings", buildJsonArray {
                    bindings.forEach { item -> add(buildJsonObject {
                        put("bindingId", item.id)
                        put("repository", "${item.owner}/${item.repository}")
                        put("branch", item.defaultBranch ?: "main")
                    }) }
                })
            }.toString()))
        }
        val binding = requireNotNull(home.getRepositoryBinding(requireNotNull(arg("bindingId"))))
        val repository = "${binding.owner}/${binding.repository}"
        val branch = arg("branch") ?: binding.defaultBranch ?: "main"
        val manifestPath = arg("path")?.substringAfterLast('/') == "manifest.json"
        val pinned = "scanHash" in args
        val revision = github.resolveRevision(binding.id, if (manifestPath || pinned) branch else arg("revision") ?: branch)
        if (pinned && !manifestPath ||
            manifestPath && arg("revision") != null && arg("revision") != revision
        ) {
            return@withContext listOf(UIMessagePart.Text(monthlyFailure(MonthlyRescan()).toString()))
        }
        val result = if (action == "discover") {
            val paths = github.listSyncFiles(binding.id, "", revision)
            val candidates = paths.keys.filter { path ->
                val blob = arg("blob")
                (if (blob == null) path.endsWith(".json", ignoreCase = true) else paths[path] == blob) &&
                    path.contains(arg("query").orEmpty(), ignoreCase = true) && path > arg("after").orEmpty()
            }.sorted().take(51)
            buildJsonObject {
                put("bindingId", binding.id)
                put("repository", repository)
                put("branch", branch)
                put("revision", revision)
                put("candidates", buildJsonArray {
                    candidates.take(50).forEach { path -> add(buildJsonObject {
                        put("path", path)
                        put("blob", paths.getValue(path))
                    }) }
                })
                if (candidates.size > 50) put("next", candidates[49])
            }
        } else {
            val path = requireNotNull(arg("path"))
            val file = try {
                github.readTextFile(binding.id, path, revision)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!manifestPath) throw failure
                return@withContext listOf(UIMessagePart.Text(monthlyFailure(failure).toString()))
            }
            val monthly = MonthlyLifeLettersArchiveParser.isMonthlyManifest(file.text)
            val collection = manifestPath && runCatching {
                "collection" in Json.parseToJsonElement(file.text).jsonObject
            }.getOrDefault(false)
            if (monthly || pinned || (manifestPath && !collection)) {
                safeMonthlyRead {
                    val source = MonthlyManifestSource(binding.id, repository, branch, revision, path, file.sha,
                        binding.pathPrefix, binding.accountId)
                    if (file.path != source.canonical(path) || pinned && !monthly) throw MonthlyRescan()
                    require(monthly)
                    val selected = loadMonthlySelection(actor, source, args, file.text,
                        read = { relative, ref -> github.readFileBytes(binding.id, relative, ref) },
                        currentRevision = {
                            if (home.getRepositoryBinding(binding.id) != binding) throw MonthlyRescan()
                            github.resolveRevision(binding.id, branch)
                        },
                    )
                    if (action == "scan") {
                        monthlyScanResult(selected, history.countExistingMonthly(selected.rows))
                    } else {
                        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                        home.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, repository)
                        val saved = history.apply(actor, emptyList(), selected.rows, monthlyPin = selected.pin.toString())
                        buildJsonObject {
                            selected.pin.forEach { (key, value) -> put(key, value) }
                            put("status", "committed")
                            put("operationId", saved.operationId)
                            put("total", selected.rows.size)
                            put("inserted", saved.inserted)
                            put("existing", saved.duplicates)
                            put("failed", 0)
                            put("unlockAt", JsonArray(selected.rows.map { JsonPrimitive(it.unlockAt) }))
                            put("rollbackAvailable", saved.inserted > 0)
                            if (!scheduler.syncMonthlySchedule()) put("schedulePending", true)
                        }
                    }
                }
            } else {
                val batch = parseHistoricalJson(file.text, assistant)
                buildJsonObject {
                    put("revision", revision)
                    put("blob", file.sha)
                    put("path", path)
                    put("inspection", batch.summary())
                    if (action == "import") {
                        require(arg("revision") == revision && arg("blob") == file.sha) { "Scan the selected revision and file first" }
                        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                        home.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, repository)
                        put("receipt", batch.apply(assistant, history, scheduler))
                    }
                }
            }
        }
        listOf(UIMessagePart.Text(result.toString()))
    } },
)

// A committed receipt must remain usable even if Android deferred reminder scheduling.
private suspend fun RecoverySchedulerRepository.syncMonthlySchedule() = try {
    reconcile(RecoveryReconcileReason.APP_START)
    true
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    false
}

private suspend fun githubMonthlyReceipt(
    args: JsonObject,
    history: HistoricalImportService,
    scheduler: RecoverySchedulerRepository,
    actor: String,
): JsonObject {
    val operationId = args.getValue("operationId").jsonPrimitive.content
    val rollback = args["action"] == JsonPrimitive("rollback")
    val initial = history.verifyMonthly(actor, operationId)
    val pin = Json.parseToJsonElement(initial.pin).jsonObject
    require(pin.all { (key, value) -> key !in args || args[key] == value }) { "回执与所选来源不一致" }
    val undo = rollback && initial.rollbackAvailable && !initial.rolledBack
    val removed = if (undo) history.rollback(actor, operationId) else 0
    val receipt = if (undo) history.verifyMonthly(actor, operationId) else initial
    val expected = if (receipt.rolledBack) receipt.existing else receipt.total
    return buildJsonObject {
        pin.forEach { (key, value) -> put(key, value) }
        put("operationId", operationId)
        put("status", when {
            receipt.rolledBack -> "rolled_back"
            rollback -> "rollback_unavailable"
            receipt.verified != expected -> "verification_failed"
            else -> "verified"
        })
        put("total", receipt.total)
        put("inserted", receipt.inserted)
        put("existing", receipt.existing)
        put("verified", receipt.verified)
        put("failed", (expected - receipt.verified).coerceAtLeast(0))
        put("unlockAt", JsonArray(receipt.unlockAt.map(::JsonPrimitive)))
        put("rolledBack", receipt.rolledBack)
        put("rollbackAvailable", receipt.rollbackAvailable)
        if (rollback) put("removed", removed)
        if (undo && !scheduler.syncMonthlySchedule()) put("schedulePending", true)
    }
}
