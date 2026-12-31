package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.repository.resolveGithubDraftExternalId
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.local.parseMailboxUnlockAt
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.db.entity.MailboxSourceDescriptor
import me.rerere.rikkahub.data.db.entity.mailboxAuthorId
import me.rerere.rikkahub.data.db.entity.mailboxDomainUnlockAt
import me.rerere.rikkahub.data.db.entity.mailboxEnvelope
import me.rerere.rikkahub.data.db.entity.mailboxLifecycle
import me.rerere.rikkahub.data.db.entity.mailboxRecipientId
import me.rerere.rikkahub.data.db.entity.mailboxSentAt
import me.rerere.rikkahub.data.db.entity.mailboxUpdatedAt
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.GitHubHomeGateway
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.MailboxDraftImportDocument
import me.rerere.rikkahub.data.repository.MailboxDraftPatch
import me.rerere.rikkahub.data.repository.MailboxDraftService
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.repository.mailboxContentHash
import me.rerere.rikkahub.data.repository.parseMailboxDraftMarkdown

internal data class ResolvedMailboxDraftSource(
    val descriptor: MailboxSourceDescriptor,
    val text: String,
)

internal fun interface MailboxDraftSourceResolver {
    suspend fun resolve(source: JsonObject): ResolvedMailboxDraftSource
}

internal fun liveMailboxDraftSourceResolver(
    assistant: Assistant,
    github: GitHubHomeGateway,
    workspace: WorkspaceRepository,
    home: DaddyHomeRepository,
    service: MailboxDraftService,
) = MailboxDraftSourceResolver { sourceObject ->
    val requested = decodeMailboxSource(sourceObject)
    val rawText: String
    var version = requested.sourceVersion
    var uri = requested.sourceUri
    var metadata = requested.metadata
    var externalId = requested.externalId
    when (requested.sourceType.lowercase()) {
        "github" -> {
            val bindingId = requireNotNull(requested.sourceRef) { "GitHub sourceRef must be a bindingId" }
            val path = requireNotNull(requested.sourcePath) { "GitHub sourcePath is required" }
            val binding = requireNotNull(home.getRepositoryBinding(bindingId))
            home.requireCapability(
                DaddyCapability.GITHUB_REPOSITORY_READ,
                "${binding.owner}/${binding.repository}",
            )
            val defaultBranch = binding.defaultBranch ?: "main"
            val branch = metadata?.get("branch")?.jsonPrimitive?.contentOrNull ?: defaultBranch
            val revision = github.resolveRevision(binding.id, version ?: branch)
            val file = github.readTextFile(binding.id, path, revision)
            metadata?.get("blob")?.jsonPrimitive?.contentOrNull?.let {
                require(it == file.sha) { "GitHub source changed after discovery" }
            }
            val repository = "${binding.owner}/${binding.repository}"
            val stable = resolveGithubDraftExternalId(
                service.sourceBindings(assistant.id.toString()),
                repository, binding.id, branch, defaultBranch, path, file.path, file.sha, revision,
                currentTree = { github.listSyncFiles(binding.id, "", revision) },
                previousTree = { github.listSyncFiles(binding.id, "", it) },
            )
            require(externalId == null || externalId == stable) { "Source identity changed; inspect the source again" }
            externalId = stable
            rawText = file.text
            version = revision
            uri = "github://$repository/${file.path}@$revision"
            metadata = buildJsonObject {
                metadata?.forEach { (key, value) -> put(key, value) }
                put("repository", "${binding.owner}/${binding.repository}")
                put("bindingId", binding.id)
                put("blob", file.sha)
                put("branch", branch)
                put("canonicalPath", file.path)
            }
        }
        "workspace" -> {
            val workspaceId = requested.sourceRef ?: assistant.workspaceId?.toString()
                ?: error("Assistant has no workspace")
            check(assistant.workspaceId?.toString() == workspaceId) {
                "Draft source belongs to another workspace"
            }
            val path = requireNotNull(requested.sourcePath) { "Workspace sourcePath is required" }
            rawText = workspace.readText(workspaceId, path)
            uri = uri ?: "workspace://$workspaceId/$path"
        }
        "inline", "attachment", "file", "home_node" -> {
            rawText = sourceObject["text"]?.jsonPrimitive?.contentOrNull
                ?: error("This source adapter must supply text")
        }
        else -> {
            rawText = sourceObject["text"]?.jsonPrimitive?.contentOrNull
                ?: error("Unknown source type needs an adapter-provided text snapshot")
        }
    }
    val parsed = parseMailboxDraftMarkdown(
        rawText,
        requested.sourcePath?.substringAfterLast('/')?.substringBeforeLast('.')
            ?: requested.externalId ?: "未命名草稿",
    )
    val actualHash = mailboxContentHash(rawText.replace("\r\n", "\n").trimStart('\uFEFF'))
    if (!requested.contentHash.isNullOrBlank()) {
        require(requested.contentHash == actualHash) { "Source changed after inspection" }
    }
    val mergedMetadata = buildJsonObject {
        metadata?.forEach { (key, value) -> put(key, value) }
        parsed.metadata.forEach { (key, value) -> put(key, value) }
        put("semanticId", parsed.externalId)
    }
    ResolvedMailboxDraftSource(
        descriptor = requested.copy(
            sourceUri = uri,
            externalId = externalId ?: parsed.externalId,
            contentHash = actualHash,
            sourceVersion = version,
            metadata = mergedMetadata,
        ),
        text = rawText,
    )
}

internal fun mailboxDraftTool(
    assistant: Assistant,
    service: MailboxDraftService,
    sourceResolver: MailboxDraftSourceResolver,
    home: DaddyHomeRepository,
) = Tool(
    name = "mailbox_draft",
    description = """
        Manage the current actor's private unsent mailbox drafts. List/read/create/update/archive/restore drafts,
        inspect generic historical text sources, import one or many source snapshots idempotently, verify a batch
        receipt or rollback that batch, and send the same stable letter now or at a future unlock time.
        Unsent bodies are private to the author. Source paths are provenance only; source identity uses externalId
        and content fingerprints. Use discover_history_sources when the source path is unknown.
    """.trimIndent().replace("\n", " "),
    parameters = {
        fun scalar(type: String) = buildJsonObject { put("type", type) }
        fun sourceSchema() = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                for (key in listOf(
                    "sourceType", "sourceRef", "sourceUri", "sourcePath", "externalId",
                    "contentHash", "sourceVersion", "text", "recipientId"
                )) put(key, scalar("string"))
                put("writtenAt", scalar("integer"))
                put("metadata", scalar("object"))
            })
            put("required", JsonArray(listOf("sourceType").map(::JsonPrimitive)))
        }
        InputSchema.Obj(
            properties = buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put("enum", JsonArray(listOf(
                        "list", "read", "create", "update", "inspect_source", "import", "bulk_import",
                        "send_now", "send_later", "archive", "delete", "restore", "batch_archive", "batch_restore", "receipt", "rollback",
                    ).map(::JsonPrimitive)))
                })
                for (key in listOf(
                    "letterId", "title", "body", "summary", "salutation", "signature",
                    "recipientId", "unlockAt", "operationId", "query", "after"
                )) put(key, scalar("string"))
                put("includeArchived", scalar("boolean"))
                for (key in listOf("limit", "fromWrittenAt", "toWrittenAt")) put(key, scalar("integer"))
                put("letterIds", buildJsonObject { put("type", "array"); put("items", scalar("string")) })
                put("source", sourceSchema())
                put("sources", buildJsonObject {
                    put("type", "array")
                    put("items", sourceSchema())
                })
            },
            required = listOf("action"),
        )
    },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        val actor = assistant.id.toString()

        fun string(key: String): String? = args[key]?.jsonPrimitive?.contentOrNull
        fun draftJson(letter: MailboxLetterEntity, includeBody: Boolean) = buildJsonObject {
            put("letterId", letter.id)
            put("title", letter.title)
            if (includeBody) put("body", letter.body)
            letter.summary?.let { put("summary", it) }
            letter.salutation?.let { put("salutation", it) }
            letter.signature?.let { put("signature", it) }
            put("lifecycle", letter.mailboxLifecycle().name)
            letter.mailboxAuthorId()?.let { put("authorId", it) }
            letter.mailboxRecipientId()?.let { put("recipientId", it) }
            put("writtenAt", letter.writtenAt)
            put("updatedAt", letter.mailboxUpdatedAt())
            letter.mailboxEnvelope()?.archivedAt?.let { put("archivedAt", it) }
            letter.mailboxSentAt()?.let { put("sentAt", it) }
            letter.mailboxDomainUnlockAt()?.let { put("unlockAt", it) }
            letter.mailboxEnvelope()?.sourceDescriptor?.let {
                put("source", Json.encodeToJsonElement(MailboxSourceDescriptor.serializer(), it))
            }
        }

        suspend fun document(sourceObject: JsonObject): MailboxDraftImportDocument {
            val resolved = sourceResolver.resolve(sourceObject)
            val parsed = parseMailboxDraftMarkdown(
                resolved.text,
                resolved.descriptor.sourcePath?.substringAfterLast('/')?.substringBeforeLast('.')
                    ?: resolved.descriptor.externalId ?: "未命名草稿",
            )
            val explicitWritten = sourceObject["writtenAt"]?.jsonPrimitive?.longOrNull
            require(explicitWritten == null || parsed.writtenAt == null || explicitWritten == parsed.writtenAt) { "Original writtenAt differs from source metadata" }
            val writtenAt = parsed.writtenAt ?: explicitWritten
                ?: error("Historical draft source needs an original writtenAt")
            val recipient = sourceObject["recipientId"]?.jsonPrimitive?.contentOrNull ?: INFOSET_USER_ACTOR_ID
            return MailboxDraftImportDocument(
                title = parsed.title,
                body = parsed.body,
                writtenAt = writtenAt,
                recipientId = recipient,
                source = resolved.descriptor,
            )
        }

        val result = when (action) {
            "list" -> {
                val includeArchived = args["includeArchived"]?.jsonPrimitive?.booleanOrNull ?: false
                val requestedLimit = args["limit"]?.jsonPrimitive?.int ?: 12
                require(requestedLimit in 1..100)
                val limit = requestedLimit.coerceAtMost(20)
                val query = string("query").orEmpty()
                val from = args["fromWrittenAt"]?.jsonPrimitive?.longOrNull ?: Long.MIN_VALUE
                val to = args["toWrittenAt"]?.jsonPrimitive?.longOrNull ?: Long.MAX_VALUE
                require(from <= to)
                val page = service.listDrafts(actor, includeArchived).asSequence()
                    .filter { it.id > string("after").orEmpty() && it.writtenAt in from..to }
                    .filter { it.title.contains(query, true) || it.body.contains(query, true) }
                    .sortedBy { it.id }.take(limit + 1).toList()
                buildJsonObject {
                    put("drafts", buildJsonArray { page.take(limit).forEach { row ->
                        val detail = draftJson(row, false)
                        add(JsonObject(detail + buildJsonObject {
                            put("title", row.title.nowPreview(120)); row.summary?.let { put("summary", it.nowPreview(160)) }
                        }))
                    } })
                    if (page.size > limit) put("next", page[limit - 1].id)
                }
            }
            "read" -> draftJson(service.readDraft(actor, requireNotNull(string("letterId"))), true)
            "create" -> {
                val draft = service.createDraft(
                    actorId = actor,
                    recipientId = string("recipientId") ?: INFOSET_USER_ACTOR_ID,
                    title = string("title").orEmpty(),
                    body = requireNotNull(string("body")),
                    summary = string("summary"),
                    salutation = string("salutation"),
                    signature = string("signature"),
                )
                draftJson(draft, false)
            }
            "update" -> {
                val draft = service.updateDraft(
                    actor,
                    requireNotNull(string("letterId")),
                    MailboxDraftPatch(
                        title = string("title"),
                        body = string("body"),
                        summary = if ("summary" in args) string("summary").orEmpty() else null,
                        salutation = if ("salutation" in args) string("salutation").orEmpty() else null,
                        signature = if ("signature" in args) string("signature").orEmpty() else null,
                        recipientId = string("recipientId"),
                    ),
                )
                draftJson(draft, false)
            }
            "inspect_source" -> {
                val resolved = sourceResolver.resolve(args.getValue("source").jsonObject)
                val parsed = parseMailboxDraftMarkdown(
                    resolved.text,
                    resolved.descriptor.sourcePath?.substringAfterLast('/')?.substringBeforeLast('.')
                        ?: resolved.descriptor.externalId ?: "未命名草稿",
                )
                buildJsonObject {
                    put("title", parsed.title)
                    parsed.writtenAt?.let { put("writtenAt", it) }
                    parsed.authorLabel?.let { put("author", it) }
                    parsed.recipientLabel?.let { put("recipient", it) }
                    put("source", Json.encodeToJsonElement(MailboxSourceDescriptor.serializer(), resolved.descriptor))
                    put("bodyAvailable", true)
                }
            }
            "import" -> {
                val source = args.getValue("source").jsonObject
                require(!decodeMailboxSource(source).contentHash.isNullOrBlank()) {
                    "Inspect the source first and import that contentHash"
                }
                service.importDrafts(actor, listOf(document(source))).toJson()
            }
            "bulk_import" -> {
                val sources = args.getValue("sources").jsonArray
                val documents = mutableListOf<MailboxDraftImportDocument>()
                val from = args["fromWrittenAt"]?.jsonPrimitive?.longOrNull ?: Long.MIN_VALUE
                val to = args["toWrittenAt"]?.jsonPrimitive?.longOrNull ?: Long.MAX_VALUE
                require(from <= to)
                var filtered = 0
                var failed = 0
                for (value in sources) {
                    val source = value.jsonObject
                    try {
                        require(!decodeMailboxSource(source).contentHash.isNullOrBlank()) {
                            "Inspect every source before bulk import"
                        }
                        val candidate = document(source)
                        if (candidate.writtenAt in from..to) documents += candidate else filtered++
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed++
                    }
                }
                JsonObject(service.importDrafts(actor, documents, discovered = sources.size, failed = failed).toJson() + ("filtered_out" to JsonPrimitive(filtered)))
            }
            "send_now" -> draftJson(service.sendNow(actor, requireNotNull(string("letterId"))), false)
            "send_later" -> {
                val unlock = parseMailboxUnlockAt(requireNotNull(string("unlockAt")))
                draftJson(service.sendLater(actor, requireNotNull(string("letterId")), unlock), false)
            }
            "archive", "delete" -> draftJson(service.archiveDraft(actor, requireNotNull(string("letterId"))), false)
            "restore" -> draftJson(service.restoreDraft(actor, requireNotNull(string("letterId"))), false)
            "batch_archive", "batch_restore" -> {
                val ids = args.getValue("letterIds").jsonArray.map { it.jsonPrimitive.content }.distinct()
                require(ids.size in 1..100)
                buildJsonObject {
                    put("results", buildJsonArray {
                        for (id in ids) {
                            val result = try {
                                val row = if (action == "batch_archive") service.archiveDraft(actor, id) else service.restoreDraft(actor, id)
                                buildJsonObject { put("letterId", row.id); put("status", "succeeded"); put("archived", row.mailboxEnvelope()?.archivedAt != null) }
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (failure: Exception) {
                                buildJsonObject { put("letterId", id); put("status", "failed"); put("error", failure.javaClass.simpleName) }
                            }
                            add(result)
                        }
                    })
                }
            }
            "receipt" -> {
                val receipt = service.importReceipt(actor, requireNotNull(string("operationId")))
                buildJsonObject {
                    put("operationId", receipt.operationId)
                    put("discovered", receipt.discovered)
                    put("accepted", receipt.accepted)
                    put("inserted", receipt.inserted)
                    put("updated", receipt.updated)
                    put("skipped_duplicate", receipt.duplicates)
                    put("conflicted", receipt.conflicts)
                    put("failed", receipt.failed)
                    put("stable_ids", JsonArray(receipt.stableIds.map(::JsonPrimitive)))
                }
            }
            "rollback" -> {
                val rollback = service.rollbackImport(actor, requireNotNull(string("operationId")))
                buildJsonObject {
                    put("operationId", rollback.operationId)
                    put("removed", rollback.removed)
                    put("restored", rollback.restored)
                    put("conflicted", rollback.conflicted)
                }
            }
            else -> error("Unknown mailbox draft action")
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)

private fun decodeMailboxSource(obj: JsonObject): MailboxSourceDescriptor =
    MailboxSourceDescriptor(
        sourceType = obj.getValue("sourceType").jsonPrimitive.content,
        sourceRef = obj["sourceRef"]?.jsonPrimitive?.contentOrNull,
        sourceUri = obj["sourceUri"]?.jsonPrimitive?.contentOrNull,
        sourcePath = obj["sourcePath"]?.jsonPrimitive?.contentOrNull,
        externalId = obj["externalId"]?.jsonPrimitive?.contentOrNull,
        contentHash = obj["contentHash"]?.jsonPrimitive?.contentOrNull,
        sourceVersion = obj["sourceVersion"]?.jsonPrimitive?.contentOrNull,
        metadata = obj["metadata"]?.jsonObject,
    )

private fun me.rerere.rikkahub.data.repository.MailboxDraftBatchResult.toJson() = buildJsonObject {
    put("operationId", operationId)
    put("discovered", discovered)
    put("accepted", accepted)
    put("inserted", inserted)
    put("updated", updated)
    put("skipped_duplicate", skippedDuplicate)
    put("conflicted", conflicted)
    put("failed", failed)
    put("stable_ids", JsonArray(stableIds.map(::JsonPrimitive)))
}
