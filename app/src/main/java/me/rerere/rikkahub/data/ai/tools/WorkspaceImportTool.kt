package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.entity.MailboxSourceDescriptor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.importer.archiveSha256
import me.rerere.workspace.WorkspaceStorageArea

internal fun workspaceImportTool(
    id: String, approval: Boolean, assistant: Assistant, workspaces: WorkspaceRepository, store: SettingsStore,
    archive: ConversationRepository, home: DaddyHomeRepository, history: HistoricalImportService,
    scheduler: RecoverySchedulerRepository, mailboxDrafts: MailboxDraftService,
) = Tool(
    name = "workspace_historical_import",
    description = "从已绑定工作区发现旧聊天、旧动态、历史信件或待寄出草稿并导入。List starts at files root, use path to inspect a subdirectory and after to page. Scan selected RikkaHub Markdown, private draft Markdown, or posts/letters JSON. Import with scan's sha256. Paths are provenance only.",
    needsApproval = { approval || it.jsonObject["action"]?.jsonPrimitive?.content == "import" },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("list","scan","import").map(::JsonPrimitive))) })
        for (key in listOf("path", "after", "sha256", "timezone", "locale", "domain"))
            put(key, buildJsonObject { put("type", "string") })
    }, listOf("action")) },
    execute = { raw -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.content
        val action = arg("action")
        val path = arg("path").orEmpty()
        require(!path.startsWith("/") && path.split('/').none { it == ".." || it == "." })
        val result = if (action == "list") {
            val entries = workspaces.listFiles(id, WorkspaceStorageArea.FILES, path)
                .filter { it.path > arg("after").orEmpty() }.sortedBy { it.path }.take(51)
            buildJsonObject {
                put("entries", buildJsonArray { for (item in entries.take(50)) add(buildJsonObject {
                    put("path", item.path); put("directory", item.isDirectory)
                    put("size", item.sizeBytes); put("updatedAt", item.updatedAt)
                }) })
                if (entries.size > 50) put("next", entries[49].path)
            }
        } else {
            require(action in setOf("scan","import") && path.isNotBlank())
            val jsonFile = path.endsWith(".json", true)
            if (!jsonFile) home.requireCapability(DaddyCapability.ARCHIVE_READ)
            val content = workspaces.readText(id, path)
            val bytes = content.toByteArray(Charsets.UTF_8)
            if (arg("domain") == "mailbox-draft") {
                require(assistant.localTools.contains(me.rerere.rikkahub.data.ai.tools.local.LocalToolOption.Mailbox)) {
                    "Mailbox tool is disabled for this assistant"
                }
                val text = bytes.decodeToString(throwOnInvalidSequence = true)
                val parsed = parseMailboxDraftMarkdown(text, path.substringAfterLast('/').substringBeforeLast('.'))
                val sha = mailboxContentHash(text.replace("\r\n", "\n").trimStart('\uFEFF'))
                val descriptor = MailboxSourceDescriptor(
                    sourceType = "workspace",
                    sourceRef = id,
                    sourceUri = "workspace://$id/$path",
                    sourcePath = path,
                    externalId = parsed.externalId,
                    contentHash = sha,
                    sourceVersion = sha,
                    metadata = buildJsonObject {
                        parsed.authorLabel?.let { put("author", it) }
                    },
                )
                buildJsonObject {
                    put("title", parsed.title)
                    parsed.writtenAt?.let { put("writtenAt", it) }
                    parsed.authorLabel?.let { put("author", it) }
                    put("sha256", sha)
                    put("bodyAvailable", true)
                    put("source", Json.encodeToJsonElement(MailboxSourceDescriptor.serializer(), descriptor))
                    if (action == "import") {
                        require(arg("sha256") == sha) { "工作区文件已变化，请重新扫描" }
                        val written = parsed.writtenAt ?: error("历史待寄出需要原写作时间")
                        val imported = mailboxDrafts.importDrafts(
                            actorId = assistant.id.toString(),
                            documents = listOf(MailboxDraftImportDocument(
                                title = parsed.title,
                                body = parsed.body,
                                writtenAt = written,
                                source = descriptor,
                            )),
                        )
                        put("operationId", imported.operationId)
                        put("inserted", imported.inserted)
                        put("updated", imported.updated)
                        put("skipped_duplicate", imported.skippedDuplicate)
                        put("conflicted", imported.conflicted)
                        put("stable_ids", JsonArray(imported.stableIds.map(::JsonPrimitive)))
                    }
                }
            } else if (jsonFile) {
                val sha = archiveSha256(bytes)
                val batch = parseHistoricalJson(content, assistant)
                buildJsonObject {
                    put("sha256", sha); put("inspection", batch.summary())
                    if (action == "import") {
                        require(arg("sha256") == sha) { "工作区文件已变化，请重新扫描" }
                        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                        put("receipt", batch.apply(assistant, history, scheduler))
                    }
                }
            } else importRikkaSource(bytes, path.substringAfterLast('/'), "workspace:$id/$path", arg("timezone"), arg("locale"),
                action == "import", arg("sha256"), assistant, store, archive, home)
        }
        listOf(UIMessagePart.Text(result.toString()))
    } },
)
