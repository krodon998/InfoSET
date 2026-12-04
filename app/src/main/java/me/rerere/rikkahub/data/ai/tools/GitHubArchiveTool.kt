package me.rerere.rikkahub.data.ai.tools

import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.archive.archiveOrigin
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.importer.GitHubArchiveKind
import me.rerere.rikkahub.data.sync.importer.GitHubArchiveMarkdown

internal fun githubArchiveTool(
    assistant: Assistant, store: SettingsStore, conversations: ConversationRepository,
    github: GitHubHomeGateway, home: DaddyHomeRepository,
) = Tool(
    name = "memory_import_github_archive",
    description = "List bound repositories (bindings), discover archive indexes in a binding (discover), scan the chosen index and inspect titles, then import with the same revision and index. Paths are relative to the authorized prefix. Optional window selects one source window. collectionId identifies the original collection across moves. Each imported window returns a rollback operationId.",
    parameters = { InputSchema.Obj(properties = buildJsonObject {
        fun choices(vararg values: String) = buildJsonObject {
            put("type", "string")
            put("enum", JsonArray(values.map(::JsonPrimitive)))
        }
        put("source", choices("DEEPSEEK", "RIKKAHUB"))
        put("action", choices("bindings", "discover", "scan", "import"))
        for (key in listOf("bindingId", "index", "revision", "window", "collectionId")) {
            put(key, buildJsonObject { put("type", "string") })
        }
    }, required = listOf("action")) },
    execute = { args -> withContext(Dispatchers.IO) {
        fun parameter(key: String) = args.jsonObject[key]?.jsonPrimitive?.content?.takeIf(String::isNotBlank)
        fun output(json: JsonElement) = listOf(UIMessagePart.Text(json.toString()))
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val action = parameter("action")
        if (action == "bindings") {
            val bindings = github.readableArchiveBindings()
            return@withContext output(buildJsonArray {
                bindings.forEach { add(buildJsonObject {
                    put("bindingId", it.id)
                    put("repository", "${it.owner}/${it.repository}")
                    put("prefix", it.pathPrefix.orEmpty())
                }) }
            })
        }
        require(action in setOf("scan", "discover", "import"))
        val binding = parameter("bindingId")?.let { requireNotNull(home.getRepositoryBinding(it)) } ?: github.memoryBinding()
        val repository = "${binding.owner}/${binding.repository}"
        val revision = github.resolveRevision(binding.id, parameter("revision") ?: binding.defaultBranch ?: "main")
        if (action == "discover") {
            val paths = github.listSyncFiles(binding.id, "", revision)
            return@withContext output(buildJsonObject {
                put("revision", revision)
                put("candidates", JsonArray(GitHubArchiveMarkdown.candidateIndexes(paths.keys).map(::JsonPrimitive)))
            })
        }
        home.requireCapability(DaddyCapability.ARCHIVE_READ)
        val kind = GitHubArchiveKind.valueOf(requireNotNull(parameter("source")))
        val index = parameter("index") ?: run {
            val path = "档案馆/聊天记录/${kind.folder}/README.md"
            val prefix = binding.pathPrefix.orEmpty().trim('/')
            require(prefix.isEmpty() || path.startsWith("$prefix/")) { "请先发现授权目录中的归档索引" }
            path.removePrefix(prefix).trimStart('/')
        }
        if (action == "import") {
            home.requireCapability(DaddyCapability.ARCHIVE_APPEND)
            if (parameter("index") != null) require(parameter("revision") == revision) { "请先扫描该索引并使用返回的提交版本" }
        }
        val indexFile = github.readTextFile(binding.id, index, revision)
        val windows = GitHubArchiveMarkdown.index(indexFile.text)
        val chosen = parameter("window")?.let { mapOf(it to windows.getValue(it)) } ?: windows
        val directory = index.substringBeforeLast('/', "")
        val settings = store.awaitLoaded()
        val now = System.currentTimeMillis()
        val parsed = chosen.map { (number, paths) ->
            val files = paths.map { path ->
                github.readTextFile(binding.id, listOf(directory, path).filter(String::isNotEmpty).joinToString("/"), revision)
            }
            val operation = UUID.randomUUID().toString()
            val legacyCollection = "$repository/${kind.folder}"
            val legacy = GitHubArchiveMarkdown.conversation(kind, number, files, assistant.id,
                repository, legacyCollection, revision, operation, now)
            val first = legacy.currentMessages.first()
            val identity = listOf(kind.name, number, legacy.title, first.role.name,
                first.archiveOrigin?.sourceTime.orEmpty(), (first.parts.single() as UIMessagePart.Text).text)
                .joinToString("") { "${it.length}:$it" }
            val canonical = parameter("collectionId") ?: when {
                indexFile.path == "档案馆/聊天记录/${kind.folder}/README.md" -> legacyCollection
                conversations.getConversationById(legacy.id)?.currentMessages?.any {
                    it.archiveOrigin?.metadata?.get("blob")?.jsonPrimitive?.content == files.first().sha
                } == true -> legacyCollection
                else -> "archive/" + me.rerere.rikkahub.data.sync.importer.archiveSha256(identity.toByteArray(Charsets.UTF_8))
            }
            val chat = (if (canonical == legacyCollection) legacy else GitHubArchiveMarkdown.conversation(
                kind, number, files, assistant.id, repository, canonical, revision, operation, now,
            )).bindConfig(settings)
            Triple(operation, canonical, chat)
        }
        val results = if (action == "import") {
            home.requireCapability(DaddyCapability.ARCHIVE_APPEND)
            conversations.appendArchiveWindows(parsed.associate { it.first to it.third }, now)
        } else emptyMap()
        output(buildJsonObject {
            put("revision", revision)
            put("index", indexFile.path)
            put("windows", parsed.size)
            put("messages", parsed.sumOf { it.third.messageNodes.size })
            if (action == "import") {
                put("new_windows", results.values.sumOf { it.newConversations })
                put("new_messages", results.values.sumOf { it.newMessages })
                put("existing_messages", results.values.sumOf { it.existingMessages })
            }
            put("details", buildJsonArray { parsed.forEachIndexed { i, (operation, collectionId, chat) ->
                add(buildJsonObject {
                    put("window", chosen.keys.elementAt(i))
                    put("title", chat.title)
                    put("collectionId", collectionId)
                    put("messages", chat.messageNodes.size)
                    if (operation in results) put("operationId", operation)
                })
            } })
        })
    } },
)
