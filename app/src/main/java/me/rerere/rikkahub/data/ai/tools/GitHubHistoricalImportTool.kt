package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

internal fun githubHistoricalImportTool(
    assistant: Assistant, github: GitHubHomeGateway, home: DaddyHomeRepository,
    history: HistoricalImportService, scheduler: RecoverySchedulerRepository,
) = Tool(
    name = "historical_import_github",
    description = "Discover JSON sources for old posts or letters inside a bound repository. Get bindingId via memory_import_github_archive bindings. Optional query matches a path, blob finds identical content after a move. Page with after. Scan a candidate for collection, counts and sample. Import the same revision, path and blob. historical_import rollback accepts the receipt.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content == "import" },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("discover", "scan", "import").map(::JsonPrimitive))) })
        for (key in listOf("bindingId", "query", "revision", "branch", "path", "blob", "after")) put(key, buildJsonObject { put("type", "string") })
    }, listOf("action", "bindingId")) },
    execute = { raw -> withContext(Dispatchers.IO) {
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.content
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val action = args.getValue("action").jsonPrimitive.content
        require(action in listOf("discover", "scan", "import"))
        val binding = requireNotNull(home.getRepositoryBinding(args.getValue("bindingId").jsonPrimitive.content))
        val revision = github.resolveRevision(binding.id, arg("revision") ?: arg("branch") ?: binding.defaultBranch ?: "main")
        val result = buildJsonObject {
            put("revision", revision)
            if (action == "discover") {
                val paths = github.listSyncFiles(binding.id, "", revision)
                val candidates = paths.keys.filter { path ->
                    val blob = arg("blob")
                    (if (blob == null) path.endsWith(".json", ignoreCase = true) else paths[path] == blob) &&
                        path.contains(arg("query").orEmpty(), ignoreCase = true) && path > arg("after").orEmpty()
                }.sorted().take(51)
                put("candidates", buildJsonArray { candidates.take(50).forEach { path -> add(buildJsonObject {
                    put("path", path); put("blob", paths.getValue(path))
                }) } })
                if (candidates.size > 50) put("next", candidates[49])
            } else {
                val path = args.getValue("path").jsonPrimitive.content
                val file = github.readTextFile(binding.id, path, revision)
                val batch = parseHistoricalJson(file.text, assistant)
                put("blob", file.sha)
                put("path", path)
                put("inspection", batch.summary())
                if (action == "import") {
                    require(arg("revision") == revision && arg("blob") == file.sha) { "Scan the selected revision and file first" }
                    home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                    home.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, "${binding.owner}/${binding.repository}")
                    put("receipt", batch.apply(assistant, history, scheduler))
                }
            }
        }
        listOf(UIMessagePart.Text(result.toString()))
    } },
)
