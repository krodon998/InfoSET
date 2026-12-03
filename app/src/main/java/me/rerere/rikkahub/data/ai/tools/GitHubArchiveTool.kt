package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.importer.GitHubArchiveKind
import me.rerere.rikkahub.data.sync.importer.GitHubArchiveMarkdown

internal fun githubArchiveTool(assistant: Assistant, store: SettingsStore, conversations: ConversationRepository,
    github: GitHubHomeGateway, home: DaddyHomeRepository) = Tool(
    name = "memory_import_github_archive",
    description = "Scan or import the owner's existing DeepSeek or RikkaHub Markdown archive into this assistant's Conversation Archive. Returns counts only.",
    parameters = { InputSchema.Obj(properties = buildJsonObject {
        fun choices(vararg values: String) = buildJsonObject {
            put("type", "string"); put("enum", buildJsonArray { values.forEach { add(it) } })
        }
        put("source", choices("DEEPSEEK", "RIKKAHUB"))
        put("action", choices("scan", "import"))
    }, required = listOf("action", "source")) },
    execute = { args -> withContext(Dispatchers.IO) {
        val kind = GitHubArchiveKind.valueOf(args.jsonObject.getValue("source").jsonPrimitive.content)
        val action = args.jsonObject.getValue("action").jsonPrimitive.content
        require(action == "scan" || action == "import")
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        if (action == "import") home.requireCapability(DaddyCapability.ARCHIVE_APPEND)
        val binding = github.memoryBinding()
        val folder = "档案馆/聊天记录/${kind.folder}"
        val prefix = binding.pathPrefix.orEmpty().trim('/')
        require(prefix.isEmpty() || folder == prefix || folder.startsWith("$prefix/")) { "归档目录超出已授权范围" }
        val directory = folder.removePrefix(prefix).trim('/')
        fun relative(name: String) = listOf(directory, name).filter { it.isNotEmpty() }.joinToString("/")
        val revision = github.resolveRevision(binding.id, binding.defaultBranch ?: "main")
        val windows = GitHubArchiveMarkdown.index(github.readTextFile(binding.id, relative("README.md"), revision).text)
        val settings = store.awaitLoaded()
        val parsed = windows.map { (number, paths) ->
            val files = paths.map { github.readTextFile(binding.id, relative(it), revision) }
            GitHubArchiveMarkdown.conversation(kind, number, files, assistant.id).bindConfig(settings)
        }
        val result = if (action == "import") {
            home.requireCapability(DaddyCapability.ARCHIVE_APPEND)
            conversations.mergeArchiveImport(parsed)
        } else null
        listOf(UIMessagePart.Text(buildJsonObject {
            put("action", action); put("revision", revision); put("windows", parsed.size)
            put("messages", parsed.sumOf { it.messageNodes.size })
            result?.let { put("new_windows", it.newConversations); put("new_messages", it.newMessages); put("existing_messages", it.existingMessages) }
        }.toString()))
    } },
)
