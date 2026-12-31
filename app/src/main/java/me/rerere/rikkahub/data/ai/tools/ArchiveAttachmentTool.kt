package me.rerere.rikkahub.data.ai.tools

import android.net.Uri
import java.io.File
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.entity.MailboxSourceDescriptor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.importer.*
import me.rerere.rikkahub.data.vault.forOrdinaryChat

internal fun archiveAttachmentTool(
    assistant: Assistant, conversationId: Uuid, uploads: File, store: SettingsStore,
    archive: ConversationRepository, home: DaddyHomeRepository,
    history: HistoricalImportService, scheduler: RecoverySchedulerRepository, chatGpt: ChatGptExportMigrator,
    mailboxDrafts: MailboxDraftService,
) = Tool(
    name = "archive_import_attachment",
    description = "Find official ChatGPT export ZIPs (domain=chatgpt), RikkaHub Markdown exports, historical mailbox ZIPs (domain=mailbox), private unsent draft Markdown (domain=mailbox-draft), historical post JSON, or incoming letter JSON attached by the user in this chat. Use list, scan the chosen attachmentId, then import with the returned sha256. For timestamps use the original locale (BCP 47) and timezone (IANA) when known. Returns counts and a reversible archive operationId.",
    needsApproval = { it.jsonObject["domain"]?.jsonPrimitive?.content in setOf("chatgpt", "mailbox", "mailbox-draft", "mailbox-json", "posts-json") &&
        it.jsonObject["action"]?.jsonPrimitive?.content == "import" },
    parameters = { InputSchema.Obj(properties = buildJsonObject {
        put("action", buildJsonObject {
            put("type", "string")
            put("enum", JsonArray(listOf("list", "scan", "import").map(::JsonPrimitive)))
        })
        for (key in listOf("attachmentId", "sha256", "locale", "timezone", "domain")) {
            put(key, buildJsonObject { put("type", "string") })
        }
    }, required = listOf("action")) },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_READ)
        val documents = sourceDocuments(assistant, conversationId, archive)
        fun arg(key: String) = args.jsonObject[key]?.jsonPrimitive?.content
        val action = arg("action")
        if (action == "list") return@withContext listOf(UIMessagePart.Text(buildJsonArray {
            documents.forEach { (id, part) -> add(buildJsonObject {
                put("attachmentId", id)
                put("filename", part.fileName)
            }) }
        }.toString()))
        require(action in setOf("scan", "import"))
        val doc = documents.getValue(requireNotNull(arg("attachmentId")))
        val file = sourceDocumentFile(doc, uploads)
        if (arg("domain") == "mailbox-draft") {
            require(assistant.localTools.contains(me.rerere.rikkahub.data.ai.tools.local.LocalToolOption.Mailbox)) {
                "Mailbox tool is disabled for this assistant"
            }
            require(file.length() in 1L..4L * 1024 * 1024)
            val text = file.readText(Charsets.UTF_8)
            val parsed = parseMailboxDraftMarkdown(text, doc.fileName.substringBeforeLast('.'))
            val hash = mailboxContentHash(text.replace("\r\n", "\n").trimStart('\uFEFF'))
            val descriptor = MailboxSourceDescriptor(
                sourceType = "attachment",
                sourceRef = requireNotNull(arg("attachmentId")),
                sourceUri = doc.url,
                sourcePath = doc.fileName,
                externalId = parsed.externalId,
                contentHash = hash,
                sourceVersion = hash,
                metadata = buildJsonObject {
                    put("filename", doc.fileName)
                    parsed.authorLabel?.let { put("author", it) }
                },
            )
            val result = buildJsonObject {
                put("title", parsed.title)
                parsed.writtenAt?.let { put("writtenAt", it) }
                parsed.authorLabel?.let { put("author", it) }
                put("sha256", hash)
                put("bodyAvailable", true)
                put("source", Json.encodeToJsonElement(MailboxSourceDescriptor.serializer(), descriptor))
                if (action == "import") {
                    require(arg("sha256") == hash) { "请重新扫描附件" }
                    val written = parsed.writtenAt ?: error("历史待寄出需要原写作时间")
                    val imported = mailboxDrafts.importDrafts(
                        actorId = assistant.id.toString(),
                        documents = listOf(
                            MailboxDraftImportDocument(
                                title = parsed.title,
                                body = parsed.body,
                                writtenAt = written,
                                source = descriptor,
                            )
                        ),
                    )
                    put("operationId", imported.operationId)
                    put("inserted", imported.inserted)
                    put("updated", imported.updated)
                    put("skipped_duplicate", imported.skippedDuplicate)
                    put("conflicted", imported.conflicted)
                    put("stable_ids", JsonArray(imported.stableIds.map(::JsonPrimitive)))
                }
            }
            return@withContext listOf(UIMessagePart.Text(result.toString()))
        }
        if (arg("domain") == "chatgpt") {
            val staged = chatGpt.stage(Uri.fromFile(file))
            try {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                staged.file.inputStream().buffered().use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val size = input.read(buffer)
                        if (size < 0) break
                        digest.update(buffer, 0, size)
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                val result = buildJsonObject {
                    put("sha256", hash); put("windows", staged.scan.conversations); put("messages", staged.scan.messages)
                    put("unknownOrApproximateTime", staged.scan.messagesWithoutExactTimestamp)
                    put("attachments", staged.scan.attachments)
                    if (action == "import") {
                        require(arg("sha256") == hash) { "请重新扫描附件" }
                        home.requireCapability(DaddyCapability.ARCHIVE_APPEND)
                        val imported = chatGpt.import(
                            staged = staged,
                            selectedConversationIds = staged.scan.sourceConversationIds.toSet(),
                            owner = assistant.id,
                        )
                        put("inserted", imported.newMessages); put("existing", imported.existingMessages)
                        put("newWindows", imported.newConversations); put("missingAttachments", imported.missingAttachments)
                        home.recordAudit("chatgpt_zip_import", DaddyCapability.ARCHIVE_APPEND, assistant.id.toString(),
                            hash, "SUCCEEDED", "inserted=" + imported.newMessages, "CHAT_TOOL")
                    }
                }
                return@withContext listOf(UIMessagePart.Text(result.toString()))
            } finally {
                chatGpt.discard(staged)
            }
        }
        if (arg("domain") in setOf("mailbox-json", "posts-json")) {
            require(file.length() in 1L..32L * 1024 * 1024)
            val bytes = file.readBytes()
            val fingerprint = archiveSha256(bytes)
            val batch = parseHistoricalJson(bytes.decodeToString(throwOnInvalidSequence = true), assistant)
            require((arg("domain") == "posts-json") == batch.posts.isNotEmpty()) { "Wrong document domain" }
            val result = buildJsonObject {
                put("sha256", fingerprint)
                batch.summary().forEach { (key, value) -> put(key, value) }
                put("ignored", 0)
                if (action == "import") {
                    require(arg("sha256") == fingerprint) { "请重新扫描附件" }
                    home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                    batch.apply(assistant, history, scheduler).forEach { (key, value) -> put(key, value) }
                }
            }
            return@withContext listOf(UIMessagePart.Text(result.toString()))
        }
        val mail = arg("domain") == "mailbox"
        if (mail) {
            val importer = me.rerere.rikkahub.data.gifts.MailboxArchiveImporter(history)
            require(file.length() in 1L..128L * 1024 * 1024)
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val parsed = file.inputStream().use { stream ->
                java.security.DigestInputStream(stream, digest).use { input ->
                    importer.parse(input)
                }
            }
            val fingerprint = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
            val counts = buildJsonObject {
                put("sha256", fingerprint)
                put("letters", parsed.first.size)
                put("ignored", parsed.second)
                if (action == "import") {
                    require(arg("sha256") == fingerprint && parsed.first.isNotEmpty())
                    home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                    val result = history.apply(assistant.id.toString(), emptyList(), parsed.first)
                    put("operationId", result.operationId)
                    put("inserted", result.inserted)
                    put("existing", result.duplicates)
                    scheduler.reconcile(RecoveryReconcileReason.APP_START)
                }
            }
            return@withContext listOf(UIMessagePart.Text(counts.toString()))
        }
        require(file.length() in 1L..32L * 1024 * 1024) { "支持 32 MiB 以内的聊天 Markdown" }
        val bytes = file.readBytes()
        val output = importRikkaSource(bytes, doc.fileName, "attachment:${doc.fileName}", arg("timezone"), arg("locale"),
            action == "import", arg("sha256"), assistant, store, archive, home)
        listOf(UIMessagePart.Text(output.toString()))
    } },
)

internal suspend fun importRikkaSource(
    bytes: ByteArray, filename: String, location: String, timezone: String?, language: String?,
    write: Boolean, expectedSha: String?, assistant: Assistant, store: SettingsStore,
    archive: ConversationRepository, home: DaddyHomeRepository,
): JsonObject {
    val hash = archiveSha256(bytes)
    val zone = timezone?.let(ZoneId::of) ?: ZoneId.systemDefault()
    val locale = language?.let(Locale::forLanguageTag) ?: Locale.getDefault()
    val parsed = parseRikkaMarkdown(bytes.decodeToString(throwOnInvalidSequence = true), filename, hash, zone, locale)
    return buildJsonObject {
        put("title", parsed.title)
        put("window", parsed.window)
        put("messages", parsed.rows.size)
        put("sha256", hash)
        put("timezone", zone.id)
        put("firstTime", parsed.rows.first().sourceTime)
        put("lastTime", parsed.rows.last().sourceTime)
        if (write) {
            require(expectedSha == hash) { "请重新扫描附件" }
            val op = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            val rows = parsed.rows.map { row ->
                row.copy(metadata = JsonObject(row.metadata.orEmpty() + ("observedLocation" to JsonPrimitive(location))))
            }
            val window = archiveInputWindow(assistant.id, "RikkaHub", parsed.window, parsed.title, rows, op, now)
                .bindConfig(store.awaitLoaded())
            home.requireCapability(DaddyCapability.ARCHIVE_APPEND)
            val result = archive.appendArchiveToolBatch(window, op, now)
            put("operationId", op)
            put("inserted", result.newMessages)
            put("existing", result.existingMessages)
        }
    }
}

internal suspend fun sourceDocuments(assistant: Assistant, conversationId: Uuid, archive: ConversationRepository): Map<String, UIMessagePart.Document> {
    val chat = requireNotNull(archive.getConversationById(conversationId))
    check(chat.assistantId == assistant.id)
    return buildMap {
        for (raw in chat.currentMessages) {
            if (raw.role != MessageRole.USER || raw.isHiddenFromTimeline || raw.isPermanentlyDeleted) continue
            raw.forOrdinaryChat().parts.forEachIndexed { i, part ->
                if (part is UIMessagePart.Document) put("${raw.id}/$i", part)
            }
        }
    }
}

internal fun sourceDocumentFile(doc: UIMessagePart.Document, uploads: File): File {
    val uri = Uri.parse(doc.url)
    require(uri.scheme == "file")
    val file = File(requireNotNull(uri.path)).canonicalFile
    require(file.parentFile == uploads.canonicalFile && file.isFile) { "附件已移动或不可读取" }
    return file
}
