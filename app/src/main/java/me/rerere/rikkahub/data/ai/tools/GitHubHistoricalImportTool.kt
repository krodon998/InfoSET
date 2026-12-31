package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.gifts.MonthlyLifeLettersArchiveParser
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

private val githubHistoryActions = listOf("discover", "scan", "import", "verify", "rollback")
private const val monthlySource = "monthly_life_letters"
private const val historyPageSize = 12

internal fun githubHistoricalImportTool(
    assistant: Assistant, github: GitHubHomeGateway, home: DaddyHomeRepository,
    history: HistoricalImportService, scheduler: RecoverySchedulerRepository,
    preflight: MonthlyPreflight = MonthlyPreflight(),
) = Tool(
    name = "historical_import_github",
    description = "批量迁入已绑定 GitHub 的生活信、未来信、旧动态。十二封生活信用 source=monthly_life_letters 和 repository 或 bindingId，discover 定位，scan 预检，import 自动核验。可直接 scan 自动定位。按 nextAction 传回 bindingId、repository、branch、revision、path、blob，import 加 scanHash。勿逐封读写。verify 或 rollback 只需 operationId。其他 JSON 用 query、after 翻页。",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("import", "rollback") },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject {
            put("type", "string")
            put("enum", JsonArray(githubHistoryActions.map(::JsonPrimitive)))
        })
        put("source", buildJsonObject {
            put("type", "string")
            put("enum", JsonArray(listOf(JsonPrimitive(monthlySource))))
        })
        for (key in listOf("bindingId", "repository", "query", "revision", "branch", "path", "blob", "after",
            "scanHash", "operationId")) put(key, buildJsonObject { put("type", "string") })
    }, listOf("action")) },
    execute = { raw -> withContext(Dispatchers.IO) {
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.contentOrNull
        fun output(result: JsonObject) = listOf(UIMessagePart.Text(result.toString()))
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val action = args.getValue("action").jsonPrimitive.content
        require(action in githubHistoryActions)
        val actor = assistant.id.toString()
        if (action == "verify" || action == "rollback") {
            return@withContext output(githubMonthlyReceipt(args, history, scheduler, actor))
        }
        val typed = arg("source") == monthlySource
        val pinned = "scanHash" in args
        val requestedPath = arg("path")
        val requestedRepository = arg("repository")
        fun matchesRepository(owner: String, repository: String) = requestedRepository == null ||
            "$owner/$repository".equals(requestedRepository, true) ||
            (typed && action == "discover" && repository.equals(requestedRepository, true))
        if (action == "import" && (pinned || typed) &&
            (requestedPath?.substringAfterLast('/') != "manifest.json" || !pinned || arg("bindingId") == null)
        ) return@withContext output(monthlyFailure(MonthlyRescan()))

        val resolvedId = arg("bindingId") ?: run {
            require(action == "discover" || action == "scan" && typed)
            val bindings = github.readableArchiveBindings().filter {
                matchesRepository(it.owner, it.repository)
            }
            if (!typed || bindings.size != 1) return@withContext output(buildJsonObject {
                if (typed) put("status", if (bindings.isEmpty()) "binding_not_found" else "select_binding")
                put("bindings", buildJsonArray {
                    bindings.forEach { item -> add(buildJsonObject {
                        put("bindingId", item.id)
                        put("repository", "${item.owner}/${item.repository}")
                        put("branch", item.defaultBranch ?: "main")
                    }) }
                })
            })
            bindings.single().id
        }
        val binding = home.getRepositoryBinding(resolvedId)
            ?: return@withContext output(buildJsonObject { put("status", "binding_not_found") })
        val repository = "${binding.owner}/${binding.repository}"
        val branch = arg("branch") ?: binding.defaultBranch ?: "main"
        val manifestPath = requestedPath?.substringAfterLast('/') == "manifest.json"
        val monthlyRequest = manifestPath || pinned || typed
        val revision = github.resolveRevision(binding.id, if (monthlyRequest) branch else arg("revision") ?: branch)
        if (!matchesRepository(binding.owner, binding.repository) ||
            monthlyRequest && arg("revision") != null && arg("revision") != revision
        ) return@withContext output(monthlyFailure(MonthlyRescan()))

        val root = buildJsonObject {
            put("bindingId", binding.id)
            put("repository", repository)
            put("branch", branch)
            put("revision", revision)
        }
        val found = if (action == "discover" || action == "scan" && typed && requestedPath == null) {
            val page = discoverGithubHistory(
                args, root, github.listSyncFiles(binding.id, "", revision),
            ) { path -> github.readTextFile(binding.id, path, revision) }
            if (action == "discover" || page.file == null) return@withContext output(page.result)
            page
        } else null
        val path = requestedPath ?: requireNotNull(found?.result?.get("path")?.jsonPrimitive?.content)
        val file = try {
            found?.file ?: github.readTextFile(binding.id, path, revision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!monthlyRequest) throw failure
            return@withContext output(monthlyFailure(failure))
        }
        val monthly = MonthlyLifeLettersArchiveParser.isMonthlyManifest(file.text)
        val collection = manifestPath && !monthly && runCatching {
            "collection" in Json.parseToJsonElement(file.text).jsonObject
        }.getOrDefault(false)
        val result = if (monthly || pinned || typed || (manifestPath && !collection)) {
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
                    preflight = preflight,
                    resolvedRevision = revision,
                )
                if (action == "scan") {
                    monthlyScanResult(selected, history.countExistingMonthly(selected.rows))
                } else {
                    home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                    home.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, repository)
                    val saved = history.apply(actor, emptyList(), selected.rows, monthlyPin = selected.pin.toString())
                    val receipt = checkNotNull(saved.monthlyReceipt)
                    buildJsonObject {
                        selected.pin.forEach { (key, value) -> put(key, value) }
                        put("status", "committed")
                        put("operationId", saved.operationId)
                        put("total", receipt.total)
                        put("inserted", receipt.inserted)
                        put("existing", receipt.existing)
                        put("verified", receipt.verified)
                        put("failed", 0)
                        put("rollbackAvailable", receipt.rollbackAvailable)
                        if (saved.inserted > 0 && !scheduler.syncMonthlySchedule()) put("schedulePending", true)
                    }
                }
            }
        } else {
            val batch = try {
                parseHistoricalJson(file.text, assistant)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withContext output(buildJsonObject {
                    put("status", "invalid_history")
                    put("error", "请选择历史动态或信件 JSON，生活信请指定 source=monthly_life_letters。")
                })
            }
            buildJsonObject {
                put("revision", revision)
                put("blob", file.sha)
                put("path", path)
                put("inspection", JsonObject(batch.summary() - "sample"))
                if (action == "import") {
                    require(arg("revision") == revision && arg("blob") == file.sha) { "Scan the selected revision and file first" }
                    home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                    home.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, repository)
                    put("receipt", batch.apply(assistant, history, scheduler))
                }
            }
        }
        output(result)
    } },
)

internal class HistoryDiscovery(val result: JsonObject, val file: GitHubTextFile?)

/** Only manifest headers are inspected here. An ambiguous or incomplete search never picks a source. */
internal suspend fun discoverGithubHistory(
    args: JsonObject,
    root: JsonObject,
    paths: Map<String, String>,
    read: suspend (String) -> GitHubTextFile,
): HistoryDiscovery {
    fun arg(key: String) = args[key]?.jsonPrimitive?.contentOrNull
    val typed = arg("source") == monthlySource
    val blob = arg("blob")
    val query = arg("query").orEmpty()
    val after = arg("after").orEmpty()
    val matches = paths.keys.filter { path ->
        (blob == null || paths[path] == blob) &&
            (if (typed) path.substringAfterLast('/') == "manifest.json" else blob != null || path.endsWith(".json", true)) &&
            path.contains(query, ignoreCase = true) && path > after &&
            (!typed || arg("path") == null || arg("path") == path)
    }.sorted()
    val page = matches.take(historyPageSize)
    val more = matches.size > page.size
    val inspected = if (typed) coroutineScope {
        page.chunked(3).flatMap { group ->
            group.map { path ->
                async {
                    val file = try {
                        read(path).takeIf { it.sha == paths[path] }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    path to file
                }
            }.awaitAll()
        }.toMap()
    } else emptyMap()
    val unreadable = inspected.values.count { it == null }
    val candidates = if (typed) page.filter { path ->
        inspected[path]?.let { MonthlyLifeLettersArchiveParser.isMonthlyManifest(it.text) } == true
    } else page
    val exact = typed && candidates.size == 1 && !more && unreadable == 0 && after.isEmpty()
    val result = buildJsonObject {
        root.forEach { (key, value) -> put(key, value) }
        if (exact) {
            val path = candidates.single()
            put("status", "found")
            put("nextAction", "scan")
            put("path", path)
            put("blob", paths.getValue(path))
        } else {
            if (typed) put("status", when {
                more || unreadable > 0 -> "incomplete"
                candidates.isEmpty() -> "not_found"
                else -> "select_manifest"
            })
            if (unreadable > 0) put("unreadable", unreadable)
            put("candidates", buildJsonArray {
                candidates.forEach { path -> add(buildJsonObject {
                    put("path", path)
                    put("blob", paths.getValue(path))
                }) }
            })
            if (more) put("next", page.last())
        }
    }
    return HistoryDiscovery(result, if (exact) inspected[candidates.single()] else null)
}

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
