package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.ChatReferenceKind
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.SourceMigrationRepository

internal fun sourceMigrationTool(
    repository: SourceMigrationRepository,
    home: DaddyHomeRepository,
) = Tool(
    name = "infoset_source_migration",
    description = """
        Ordinary documents: preflight_document(binding_id, query) finds a unique file, detects its format
        and returns pinned arguments for import_document. Import verifies bytes and returns operation_id for
        rollback_import. Never pass bodies. Use infoset_life_import for native letters, delayed boxes, novels, posts and pools; historical_import_github for monthly manifests.
        Lists use after and next. For reading shelf folders and series use infoset_reading list_items scope=directory. list_registry shows compact metadata in bounded pages; supply exact object_id or full infoset.source/document/ reference for detailed registry metadata. Moves, identity conflicts and rollback require separate decisions.
    """.trimIndent().replace("\n", " "),
    needsApproval = { raw ->
        raw.jsonObject["action"]?.jsonPrimitive?.content in setOf(
            "register_object",
            "reconcile_source",
            "import_document",
            "create_revision",
            "move",
            "rename",
            "resolve_conflict",
            "rollback_import",
        )
    },
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("action", buildJsonObject {
                    put("type", "string")
                    put(
                        "enum",
                        JsonArray(
                            listOf(
                                "list_sources",
                                "list_source_tree",
                                "inspect_source_ref",
                                "preflight_document",
                                "list_registry",
                                "register_object",
                                "reconcile_source",
                                "import_document",
                                "create_revision",
                                "move",
                                "rename",
                                "resolve_conflict",
                                "verify_hash",
                                "rollback_import",
                            ).map(::JsonPrimitive)
                        )
                    )
                })
                for (key in listOf(
                    "binding_id",
                    "path",
                    "revision",
                    "query",
                    "after",
                    "expected_blob",
                    "expected_sha256",
                    "object_id",
                    "target_kind",
                    "branch",
                    "expected_revision",
                    "destination_path",
                    "operation_id",
                )) {
                    put(key, buildJsonObject { put("type", "string") })
                }
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("minimum", 1)
                    put("maximum", 100)
                })
            },
            required = listOf("action"),
        )
    },
    execute = { raw -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        fun arg(key: String) = args[key]?.jsonPrimitive?.content
        fun required(key: String) = requireNotNull(arg(key)) { key + " is required" }
        val bindingActions = setOf(
            "list_source_tree",
            "inspect_source_ref",
            "preflight_document",
            "register_object",
            "reconcile_source",
            "import_document",
            "create_revision",
            "move",
            "rename",
            "resolve_conflict",
            "verify_hash",
        )
        val bindingId = if (action in bindingActions) required("binding_id") else arg("binding_id")
        val binding = bindingId?.let {
            requireNotNull(home.getRepositoryBinding(it)) { "GitHub source binding not found" }
        }
        val repositoryScope = binding?.let { it.owner + "/" + it.repository }

        if (action in bindingActions) {
            home.requireCapability(DaddyCapability.GITHUB_REPOSITORY_READ, requireNotNull(repositoryScope))
        }
        if (action in setOf("move", "rename")) {
            home.requireCapability(DaddyCapability.GITHUB_REPOSITORY_WRITE, requireNotNull(repositoryScope))
        }

        val result = when (action) {
            "list_sources" -> buildJsonObject {
                put("sources", buildJsonArray {
                    repository.sourceBindings().forEach { source ->
                        add(buildJsonObject {
                            put("binding_id", source.id)
                            put("label", source.label)
                            put("default_branch", source.defaultBranch)
                            source.pathPrefix?.let { put("path_prefix", it) }
                        })
                    }
                })
            }
            "preflight_document" -> {
                val id = required("binding_id")
                documentPreflight(
                    binding = id,
                    query = required("query"),
                    search = { query -> repository.listSourceTree(id, arg("revision"), query, limit = 4) },
                    inspect = { path, revision, blob -> repository.inspectSourceRef(id, path, revision, blob) },
                )
            }
            "list_source_tree" -> {
                val page = repository.listSourceTree(
                    bindingId = required("binding_id"),
                    revisionOrBranch = arg("revision"),
                    query = arg("query").orEmpty(),
                    after = arg("after").orEmpty(),
                    limit = arg("limit")?.toIntOrNull()?.coerceIn(1, 100) ?: 12,
                )
                buildJsonObject {
                    put("revision", page.revision)
                    put("entries", buildJsonArray {
                        page.entries.forEach { entry ->
                            add(buildJsonObject {
                                put("path", entry.path)
                                put("blob_sha", entry.blobSha)
                                entry.objectId?.let { put("object_id", it) }
                                entry.state?.let { put("state", it) }
                                entry.targetKind?.let { put("target_kind", it) }
                            })
                        }
                    })
                    page.next?.let { put("next", it) }
                }
            }
            "inspect_source_ref" -> {
                val inspection = repository.inspectSourceRef(
                    bindingId = required("binding_id"),
                    path = required("path"),
                    revisionOrBranch = arg("revision"),
                    expectedBlobSha = arg("expected_blob"),
                )
                inspectionJson(inspection)
            }
            "list_registry" -> buildJsonObject {
                val after = arg("after").orEmpty()
                val limit = arg("limit")?.toIntOrNull()?.coerceIn(1, 12) ?: 8
                val exactId = arg("object_id")?.let { ChatReferenceKind.SOURCE.id(it) }
                val rows = repository.allObjects().asSequence()
                    .filter { it.objectId > after && (bindingId == null || it.sourceBindingId == bindingId) }
                    .filter { exactId == null || it.objectId == exactId }
                    .filter { it.currentPath.contains(arg("query").orEmpty(), ignoreCase = true) }
                    .sortedBy { it.objectId }.take(limit + 1).toList()
                put("objects", JsonArray(rows.take(limit).map { row ->
                    if (exactId != null) registryJson(row) else buildJsonObject {
                        put("object_id", row.objectId); put("source_binding_id", row.sourceBindingId)
                        put("source_repo", row.sourceRepo); put("current_path", row.currentPath)
                        put("target_kind", row.targetKind); put("document_version", row.documentVersion)
                        put("state", row.state)
                    }
                }))
                put("has_more", rows.size > limit)
                if (rows.size > limit) put("next", rows[limit - 1].objectId)
                put("hint", "指定 object_id 查看完整迁移登记。查看实际书架目录请调用 infoset_reading list_items scope=directory。")
            }
            "register_object" -> {
                val row = repository.registerObject(
                    bindingId = required("binding_id"),
                    path = required("path"),
                    revisionOrBranch = arg("revision"),
                    objectId = arg("object_id"),
                    targetKind = arg("target_kind") ?: "document",
                    expectedBlobSha = arg("expected_blob"),
                )
                registryJson(row)
            }
            "reconcile_source" -> {
                val reconciled = repository.reconcileSource(
                    bindingId = required("binding_id"),
                    revisionOrBranch = arg("revision"),
                )
                buildJsonObject {
                    put("revision", reconciled.revision)
                    put("registered", reconciled.registered)
                    put("imported", reconciled.imported)
                    put("updates", reconciled.updates)
                    put("moved", reconciled.moved)
                    put("unavailable", reconciled.unavailable)
                    put("conflicts", reconciled.conflicts)
                }
            }
            "import_document" -> {
                val imported = repository.importDocument(
                    bindingId = required("binding_id"),
                    path = required("path"),
                    revisionOrBranch = arg("revision"),
                    expectedBlobSha = required("expected_blob"),
                    expectedContentSha256 = required("expected_sha256"),
                    objectId = arg("object_id"),
                    targetKind = arg("target_kind") ?: "document",
                )
                importJson(imported)
            }
            "create_revision" -> {
                val objectId = required("object_id")
                val row = repository.allObjects().firstOrNull { it.objectId == objectId }
                    ?: error("Source object not found")
                val inspection = repository.inspectSourceRef(
                    bindingId = required("binding_id"),
                    path = row.currentPath,
                    revisionOrBranch = arg("revision"),
                    expectedBlobSha = required("expected_blob"),
                )
                require(inspection.contentSha256.equals(required("expected_sha256"), ignoreCase = true)) {
                    "Source content hash mismatch before revision commit"
                }
                importJson(
                    repository.importDocument(
                        bindingId = required("binding_id"),
                        path = row.currentPath,
                        revisionOrBranch = inspection.revision,
                        expectedBlobSha = inspection.blobSha,
                        expectedContentSha256 = inspection.contentSha256,
                        objectId = objectId,
                        targetKind = row.targetKind,
                    )
                )
            }
            "move", "rename" -> {
                val next = if (action == "move") {
                    repository.move(
                        bindingId = required("binding_id"),
                        objectId = required("object_id"),
                        destinationPath = required("destination_path"),
                        branch = required("branch"),
                        expectedRevision = required("expected_revision"),
                    )
                } else {
                    repository.rename(
                        bindingId = required("binding_id"),
                        objectId = required("object_id"),
                        destinationPath = required("destination_path"),
                        branch = required("branch"),
                        expectedRevision = required("expected_revision"),
                    )
                }
                buildJsonObject { put("revision", next) }
            }
            "resolve_conflict" -> registryJson(
                repository.resolveConflict(
                    bindingId = required("binding_id"),
                    objectId = required("object_id"),
                    chosenPath = required("path"),
                    revisionOrBranch = arg("revision"),
                )
            )
            "verify_hash" -> inspectionJson(
                repository.verifyHash(
                    bindingId = required("binding_id"),
                    path = required("path"),
                    revisionOrBranch = arg("revision"),
                    expectedSha256 = required("expected_sha256"),
                )
            )
            "rollback_import" -> {
                val rolledBack = repository.rollbackImport(required("operation_id"))
                buildJsonObject {
                    put("operation_id", rolledBack.operationId)
                    put("object_id", rolledBack.objectId)
                    put("removed_version", rolledBack.removedVersion)
                    rolledBack.restoredVersion?.let { put("restored_version", it) }
                }
            }
            else -> error("Unknown source migration action: " + action)
        }

        if (action in setOf(
                "register_object",
                "reconcile_source",
                "import_document",
                "create_revision",
                "move",
                "rename",
                "resolve_conflict",
                "rollback_import",
            )
        ) {
            home.recordAudit(
                action = "SOURCE_MIGRATION_" + action.uppercase(),
                capability = if (action in setOf("move", "rename")) {
                    DaddyCapability.GITHUB_REPOSITORY_WRITE
                } else {
                    DaddyCapability.TOOL_EXECUTE
                },
                sourceRef = bindingId?.let { "github-binding:" + it },
                targetRef = arg("object_id")?.let { "infoset.source/document/" + it },
                result = "SUCCEEDED",
                executionSource = "CHAT_TOOL",
            )
        }
        listOf(UIMessagePart.Text(result.toString()))
    } },
)

private fun inspectionJson(
    inspection: me.rerere.rikkahub.data.repository.SourceInspection,
) = buildJsonObject {
    put("binding_id", inspection.bindingId)
    put("source_repo", inspection.sourceRepo)
    put("revision", inspection.revision)
    put("path", inspection.path)
    put("blob_sha", inspection.blobSha)
    put("content_sha256", inspection.contentSha256)
    put("byte_count", inspection.byteCount)
    put("source_kind", inspection.sourceKind)
    inspection.frontmatter?.infosetId?.let { put("infoset_id", it) }
    inspection.frontmatter?.kind?.let { put("kind", it) }
}

private fun registryJson(
    row: me.rerere.rikkahub.data.db.entity.SourceObjectEntity,
) = buildJsonObject {
    put("object_id", row.objectId)
    put("source_binding_id", row.sourceBindingId)
    put("source_repo", row.sourceRepo)
    put("current_path", row.currentPath)
    put("identity_kind", row.identityKind)
    put("source_kind", row.sourceKind)
    put("target_kind", row.targetKind)
    put("git_commit", row.gitCommit)
    put("blob_sha", row.blobSha)
    put("content_sha256", row.contentSha256)
    put("document_version", row.documentVersion)
    put("import_revision", row.importRevision)
    row.targetRef?.let { put("target_ref", it) }
    put("last_seen_commit", row.lastSeenCommit)
    put("state", row.state)
    row.conflictState?.let { put("conflict_state", it) }
    put("enrichment_state", row.enrichmentState)
}

private fun importJson(
    result: me.rerere.rikkahub.data.repository.SourceImportResult,
) = buildJsonObject {
    result.operationId?.let { put("operation_id", it) }
    put("object_id", result.objectId)
    put("source_ref", result.sourceRef)
    put("document_version", result.documentVersion)
    put("inserted", result.inserted)
    put("verified", true)
    put("rollbackAvailable", result.operationId != null)
    put("content_sha256", result.contentSha256)
}
