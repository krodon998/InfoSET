package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.SourceMigrationDAO
import me.rerere.rikkahub.data.db.entity.GitHubRepositoryBindingEntity
import me.rerere.rikkahub.data.db.entity.SourceDocumentVersionEntity
import me.rerere.rikkahub.data.db.entity.SourceEnrichmentStates
import me.rerere.rikkahub.data.db.entity.SourceIdentityKinds
import me.rerere.rikkahub.data.db.entity.SourceImportReceiptEntity
import me.rerere.rikkahub.data.db.entity.SourceObjectEntity
import me.rerere.rikkahub.data.db.entity.SourceObjectStates
import me.rerere.rikkahub.utils.JsonInstant

data class SourceBinding(
    val id: String,
    val label: String,
    val defaultBranch: String,
    val pathPrefix: String?,
)

data class SourceTreeEntry(
    val path: String,
    val blobSha: String,
    val objectId: String? = null,
    val state: String? = null,
    val targetKind: String? = null,
)

data class SourceTreePage(
    val revision: String,
    val entries: List<SourceTreeEntry>,
    val next: String? = null,
)

data class SourceFrontmatter(
    val infosetId: String?,
    val kind: String?,
)

data class SourceInspection(
    val bindingId: String,
    val sourceRepo: String,
    val revision: String,
    val path: String,
    val blobSha: String,
    val contentSha256: String,
    val byteCount: Long,
    val sourceKind: String,
    val frontmatter: SourceFrontmatter?,
    val bytes: ByteArray,
)

data class SourceReconcileResult(
    val revision: String,
    val registered: Int,
    val imported: Int,
    val updates: Int,
    val moved: Int,
    val unavailable: Int,
    val conflicts: Int,
)

data class SourceSnapshotInput(
    val objectId: String,
    val sourceBindingId: String,
    val sourceRepo: String,
    val sourcePath: String,
    val gitCommit: String,
    val blobSha: String,
    val bytes: ByteArray,
    val sourceKind: String,
    val targetKind: String,
    val identityKind: String,
    val expectedContentSha256: String? = null,
)

data class SourceImportResult(
    val operationId: String?,
    val objectId: String,
    val sourceRef: String,
    val documentVersion: Int,
    val inserted: Boolean,
    val contentSha256: String,
)

data class SourceRollbackResult(
    val operationId: String,
    val objectId: String,
    val removedVersion: Int,
    val restoredVersion: Int?,
)

internal data class DiscoveredSourceIdentity(
    val objectId: String,
    val path: String,
    val blobSha: String,
    val contentSha256: String,
    val kind: String?,
    val sourceKind: String,
)

internal fun duplicateInfoSetIds(
    identities: Collection<DiscoveredSourceIdentity>,
): Map<String, List<DiscoveredSourceIdentity>> =
    identities.groupBy { it.objectId }.filterValues { it.size > 1 }

internal fun sourceSha256(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return buildString(digest.size * 2) {
        digest.forEach { byte ->
            val value = byte.toInt() and 0xff
            append("0123456789abcdef"[value ushr 4])
            append("0123456789abcdef"[value and 0x0f])
        }
    }
}

internal fun parseSourceFrontmatter(bytes: ByteArray): SourceFrontmatter? {
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    val text = runCatching { decoder.decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()
        ?.removePrefix("\uFEFF")
        ?: return null
    val lines = text.lineSequence().iterator()
    if (!lines.hasNext() || lines.next().trim() != "---") return null
    var id: String? = null
    var kind: String? = null
    var count = 0
    while (lines.hasNext() && count++ < 128) {
        val line = lines.next()
        if (line.trim() == "---") {
            return SourceFrontmatter(id, kind).takeIf { it.infosetId != null || it.kind != null }
        }
        val key = line.substringBefore(':', "").trim()
        val raw = line.substringAfter(':', "").trim()
        val value = raw.removeSurrounding("\"").removeSurrounding("'").trim().takeIf(String::isNotEmpty)
        when (key) {
            "infosetId" -> id = value
            "kind" -> kind = value
        }
    }
    return null
}

internal fun sourceKindForPath(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "md", "markdown" -> "markdown"
    "txt", "text" -> "text"
    "pdf" -> "pdf"
    "epub" -> "epub"
    "png", "jpg", "jpeg", "webp", "gif", "svg" -> "image"
    else -> "blob"
}

internal fun previousSourcePaths(json: String): List<String> = runCatching {
    JsonInstant.parseToJsonElement(json).jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }
}.getOrDefault(emptyList())

internal fun appendPreviousSourcePath(json: String, path: String): String {
    val paths = (previousSourcePaths(json) + path).filter(String::isNotBlank).distinct()
    return JsonArray(paths.map(::JsonPrimitive)).toString()
}

internal fun sourceObjectRef(objectId: String): ObjectRef =
    ObjectRef(InfoSetObjectTypes.SOURCE_APP, InfoSetObjectTypes.SOURCE_DOCUMENT, objectId)

fun localSourceBindingId(sourceLocator: String): String {
    require(sourceLocator.isNotBlank())
    return "saf:" + sourceSha256(sourceLocator.toByteArray()).take(32)
}

internal class SourceMigrationStore(
    private val db: AppDatabase,
    private val dao: SourceMigrationDAO = db.sourceMigrationDao(),
    private val faultAfterVersionInsert: (() -> Unit)? = null,
) {
    suspend fun importSnapshot(
        input: SourceSnapshotInput,
        allowRelocation: Boolean = false,
        now: Long = System.currentTimeMillis(),
    ): SourceImportResult {
        require(input.objectId.isNotBlank())
        require(input.sourceBindingId.isNotBlank())
        require(input.sourceRepo.isNotBlank())
        require(input.sourcePath.isNotBlank())
        require(input.gitCommit.isNotBlank())
        require(input.blobSha.isNotBlank())
        require(input.targetKind.isNotBlank())
        require(input.identityKind in setOf(SourceIdentityKinds.FRONTMATTER, SourceIdentityKinds.SIDECAR))
        val hash = sourceSha256(input.bytes)
        input.expectedContentSha256?.let { expected ->
            require(hash.equals(expected, ignoreCase = true)) {
                "Source content hash mismatch: expected " + expected + ", got " + hash
            }
        }
        return db.withTransaction {
            val prior = dao.getObject(input.objectId)
            if (prior != null) {
                require(prior.sourceBindingId == input.sourceBindingId) {
                    "Object id is already registered to another source binding"
                }
                require(allowRelocation || prior.currentPath == input.sourcePath) {
                    "Object source path changed without reconciliation"
                }
                require(prior.conflictState == null && prior.state != SourceObjectStates.CONFLICT) {
                    "Resolve source identity conflict before import"
                }
                if (prior.documentVersion > 0) {
                    val latestHash = requireNotNull(dao.versionHash(input.objectId, prior.documentVersion))
                    if (latestHash.equals(hash, ignoreCase = true)) {
                        check(dao.matchesSnapshot(input.objectId, prior.documentVersion, hash, input.bytes)) {
                            "Stored document differs from its fingerprint"
                        }
                        val moved = prior.currentPath != input.sourcePath
                        dao.upsertObject(
                            prior.copy(
                                currentPath = input.sourcePath,
                                previousPathsJson = if (moved) {
                                    appendPreviousSourcePath(prior.previousPathsJson, prior.currentPath)
                                } else {
                                    prior.previousPathsJson
                                },
                                identityKind = input.identityKind,
                                sourceKind = input.sourceKind,
                                gitCommit = input.gitCommit,
                                blobSha = input.blobSha,
                                contentSha256 = hash,
                                lastSeenCommit = input.gitCommit,
                                state = SourceObjectStates.IMPORTED,
                                conflictState = null,
                                updatedAt = now,
                            )
                        )
                        return@withTransaction SourceImportResult(
                            operationId = null,
                            objectId = input.objectId,
                            sourceRef = sourceObjectRef(input.objectId).stableKey,
                            documentVersion = prior.documentVersion,
                            inserted = false,
                            contentSha256 = hash,
                        )
                    }
                }
            }

            val version = (prior?.documentVersion ?: 0) + 1
            val effectiveTargetKind =
                if ((prior?.documentVersion ?: 0) > 0) requireNotNull(prior).targetKind else input.targetKind
            val versionRow = SourceDocumentVersionEntity(
                objectId = input.objectId,
                documentVersion = version,
                sourceBindingId = input.sourceBindingId,
                sourceRepo = input.sourceRepo,
                sourcePath = input.sourcePath,
                gitCommit = input.gitCommit,
                blobSha = input.blobSha,
                contentSha256 = hash,
                sourceKind = input.sourceKind,
                targetKind = effectiveTargetKind,
                bytes = input.bytes.copyOf(),
                byteCount = input.bytes.size.toLong(),
                createdAt = now,
            )
            dao.insertVersion(versionRow)
            faultAfterVersionInsert?.invoke()

            val operationId = UUID.randomUUID().toString()
            val targetRef = prior?.targetRef ?: sourceObjectRef(input.objectId).stableKey
            val moved = prior != null && prior.currentPath != input.sourcePath
            val row = SourceObjectEntity(
                objectId = input.objectId,
                sourceBindingId = input.sourceBindingId,
                sourceRepo = input.sourceRepo,
                currentPath = input.sourcePath,
                previousPathsJson = if (moved) {
                    appendPreviousSourcePath(prior!!.previousPathsJson, prior.currentPath)
                } else {
                    prior?.previousPathsJson ?: "[]"
                },
                identityKind = input.identityKind,
                sourceKind = input.sourceKind,
                targetKind = effectiveTargetKind,
                gitCommit = input.gitCommit,
                blobSha = input.blobSha,
                contentSha256 = hash,
                documentVersion = version,
                importRevision = (prior?.importRevision ?: 0) + 1,
                targetRef = targetRef,
                lastSeenCommit = input.gitCommit,
                state = SourceObjectStates.IMPORTED,
                conflictState = null,
                enrichmentState = SourceEnrichmentStates.NOT_REQUESTED,
                enrichmentError = null,
                updatedAt = now,
            )
            dao.upsertObject(row)
            dao.insertReceipt(
                SourceImportReceiptEntity(
                    id = operationId,
                    objectId = input.objectId,
                    importedVersion = version,
                    priorRegistryJson = prior?.let {
                        JsonInstant.encodeToString(SourceObjectEntity.serializer(), it)
                    },
                    createdAt = now,
                )
            )
            check(dao.matchesSnapshot(input.objectId, version, hash, input.bytes)) {
                "Snapshot verification failed"
            }
            SourceImportResult(
                operationId = operationId,
                objectId = input.objectId,
                sourceRef = targetRef,
                documentVersion = version,
                inserted = true,
                contentSha256 = hash,
            )
        }
    }

    suspend fun rollback(
        operationId: String,
        now: Long = System.currentTimeMillis(),
    ): SourceRollbackResult = db.withTransaction {
        val receipt = requireNotNull(dao.getReceipt(operationId)) { "Import receipt not found" }
        require(receipt.rolledBackAt == null) { "Import receipt already rolled back" }
        val current = requireNotNull(dao.getObject(receipt.objectId)) { "Imported object no longer exists" }
        require(current.documentVersion == receipt.importedVersion) {
            "Imported object has a newer revision; rollback would erase later work"
        }
        val version = requireNotNull(dao.getVersion(receipt.objectId, receipt.importedVersion))
        require(version.contentSha256 == current.contentSha256) {
            "Imported snapshot no longer matches current registry"
        }
        check(dao.deleteVersion(receipt.objectId, receipt.importedVersion) == 1)
        val prior = receipt.priorRegistryJson?.let {
            JsonInstant.decodeFromString(SourceObjectEntity.serializer(), it)
        }
        if (prior == null) {
            check(dao.deleteObject(receipt.objectId) == 1)
        } else {
            dao.upsertObject(prior.copy(updatedAt = now))
        }
        check(dao.markReceiptRolledBack(receipt.id, now) == 1)
        SourceRollbackResult(
            operationId = receipt.id,
            objectId = receipt.objectId,
            removedVersion = receipt.importedVersion,
            restoredVersion = prior?.documentVersion,
        )
    }

    suspend fun markEnrichment(
        objectId: String,
        state: String,
        error: String? = null,
        now: Long = System.currentTimeMillis(),
    ) {
        require(
            state in setOf(
                SourceEnrichmentStates.NOT_REQUESTED,
                SourceEnrichmentStates.SUCCEEDED,
                SourceEnrichmentStates.SKIPPED,
                SourceEnrichmentStates.FAILED,
            )
        )
        check(dao.setEnrichmentState(objectId, state, error, now) == 1)
    }

    suspend fun verifyStoredSnapshot(objectId: String, version: Int): Boolean {
        val row = dao.getVersion(objectId, version) ?: return false
        return sourceSha256(row.bytes).equals(row.contentSha256, ignoreCase = true)
    }
}

class SourceMigrationRepository(
    private val db: AppDatabase,
    private val github: GitHubHomeGateway,
    private val home: DaddyHomeRepository,
    private val references: ObjectReferenceRepository,
) {
    private val dao = db.sourceMigrationDao()
    private val store = SourceMigrationStore(db, dao)

    fun observeObjects(): Flow<List<SourceObjectEntity>> = dao.observeObjects()

    suspend fun allObjects(): List<SourceObjectEntity> = dao.allObjects()

    suspend fun sourceBindings(): List<SourceBinding> =
        github.bindingsForCurrentAccount().map { binding ->
            val branch = binding.defaultBranch
                ?: github.inspectRepository(binding.id).defaultBranch
            SourceBinding(
                id = binding.id,
                label = binding.owner + "/" + binding.repository,
                defaultBranch = branch,
                pathPrefix = binding.pathPrefix,
            )
        }

    /** One pinned Git tree for the picker. Tool paging limits still apply to listSourceTree. */
    internal suspend fun browseSources(bindingId: String, revision: String? = null): SourceTreePage {
        val binding = requireBinding(bindingId)
        val ref = github.resolveRevision(bindingId, revision ?: binding.defaultBranch ?: "main")
        val files = github.listSyncFiles(bindingId, "", ref)
        val byPath = dao.objectsForBinding(bindingId).groupBy { it.currentPath }
        return SourceTreePage(ref, files.map { (path, blob) ->
            val candidates = byPath[path].orEmpty()
            val row = candidates.singleOrNull()
            val state = when {
                candidates.size > 1 -> SourceObjectStates.CONFLICT
                row == null -> null
                row.conflictState != null -> SourceObjectStates.CONFLICT
                row.documentVersion > 0 && row.blobSha != blob -> SourceObjectStates.UPDATE_AVAILABLE
                else -> row.state
            }
            SourceTreeEntry(path, blob, row?.objectId, state, row?.targetKind)
        })
    }

    suspend fun listSourceTree(
        bindingId: String,
        revisionOrBranch: String? = null,
        query: String = "",
        after: String = "",
        limit: Int = 100,
    ): SourceTreePage {
        val binding = requireBinding(bindingId)
        val revision = github.resolveRevision(
            bindingId,
            revisionOrBranch ?: binding.defaultBranch ?: "main",
        )
        val tree = github.listSyncFiles(bindingId, "", revision)
        val registered = dao.objectsForBinding(bindingId).associateBy { it.currentPath }
        val page = githubScanPage(tree.keys, after, query, limit)
        return SourceTreePage(
            revision = revision,
            entries = page.paths.map { path ->
                val row = registered[path]
                SourceTreeEntry(
                    path = path,
                    blobSha = tree.getValue(path),
                    objectId = row?.objectId,
                    state = row?.state,
                    targetKind = row?.targetKind,
                )
            },
            next = page.next,
        )
    }

    suspend fun inspectSourceRef(
        bindingId: String,
        path: String,
        revisionOrBranch: String? = null,
        expectedBlobSha: String? = null,
    ): SourceInspection {
        val binding = requireBinding(bindingId)
        val cleanPath = normalizeSourcePath(path)
        val revision = github.resolveRevision(
            bindingId,
            revisionOrBranch ?: binding.defaultBranch ?: "main",
        )
        val file = github.readFileBytes(bindingId, cleanPath, revision)
        expectedBlobSha?.let { expected ->
            require(file.sha == expected) {
                "Source blob changed: expected " + expected + ", got " + file.sha
            }
        }
        return SourceInspection(
            bindingId = bindingId,
            sourceRepo = binding.owner + "/" + binding.repository,
            revision = revision,
            path = cleanPath,
            blobSha = file.sha,
            contentSha256 = sourceSha256(file.bytes),
            byteCount = file.bytes.size.toLong(),
            sourceKind = sourceKindForPath(cleanPath),
            frontmatter = parseSourceFrontmatter(file.bytes),
            bytes = file.bytes,
        )
    }

    suspend fun registerObject(
        bindingId: String,
        path: String,
        revisionOrBranch: String? = null,
        objectId: String? = null,
        targetKind: String = "document",
        expectedBlobSha: String? = null,
    ): SourceObjectEntity {
        val inspection = inspectSourceRef(bindingId, path, revisionOrBranch, expectedBlobSha)
        val stableId = inspection.frontmatter?.infosetId?.takeIf(String::isNotBlank)
        val id = stableId ?: objectId?.takeIf(String::isNotBlank)
            ?: dao.objectAtPath(bindingId, inspection.path)?.objectId
            ?: UUID.randomUUID().toString()
        val identityKind =
            if (stableId != null) SourceIdentityKinds.FRONTMATTER else SourceIdentityKinds.SIDECAR

        if (stableId != null) {
            val identities = discoverFrontmatterIdentities(bindingId, inspection.revision)
            val same = identities.filter { it.objectId == stableId }
            if (same.size > 1) {
                return markConflict(
                    id = stableId,
                    bindingId = bindingId,
                    inspection = inspection,
                    paths = same.map { it.path },
                    kind = "duplicate_object_id",
                    identityKind = SourceIdentityKinds.FRONTMATTER,
                    targetKind = inspection.frontmatter?.kind ?: targetKind,
                )
            }
        }
        return registerInspection(inspection, id, identityKind, inspection.frontmatter?.kind ?: targetKind)
    }

    suspend fun reconcileSource(
        bindingId: String,
        revisionOrBranch: String? = null,
    ): SourceReconcileResult {
        val binding = requireBinding(bindingId)
        val revision = github.resolveRevision(
            bindingId,
            revisionOrBranch ?: binding.defaultBranch ?: "main",
        )
        val tree = github.listSyncFiles(bindingId, "", revision)
        val current = dao.objectsForBinding(bindingId)
        val identities = discoverFrontmatterIdentities(bindingId, revision, tree)
        val groups = identities.groupBy { it.objectId }
        val duplicateIds = duplicateInfoSetIds(identities)
        val updates = linkedMapOf<String, SourceObjectEntity>()
        val handled = mutableSetOf<String>()
        val now = System.currentTimeMillis()
        var conflicts = 0

        for ((id, candidates) in groups) {
            if (id in duplicateIds) {
                val first = candidates.first()
                val inspection = SourceInspection(
                    bindingId = bindingId,
                    sourceRepo = binding.owner + "/" + binding.repository,
                    revision = revision,
                    path = first.path,
                    blobSha = first.blobSha,
                    contentSha256 = first.contentSha256,
                    byteCount = -1,
                    sourceKind = first.sourceKind,
                    frontmatter = SourceFrontmatter(id, first.kind),
                    bytes = ByteArray(0),
                )
                updates[id] = conflictRow(
                    prior = dao.getObject(id),
                    inspection = inspection,
                    id = id,
                    identityKind = SourceIdentityKinds.FRONTMATTER,
                    targetKind = first.kind ?: "document",
                    paths = candidates.map { it.path },
                    kind = "duplicate_object_id",
                    now = now,
                )
                handled += id
                conflicts++
                continue
            }
            val candidate = candidates.single()
            val inspection = inspectSourceRef(bindingId, candidate.path, revision, candidate.blobSha)
            val prior = dao.getObject(id)
            if (prior != null && prior.sourceBindingId != bindingId) {
                updates[id] = prior.copy(
                    state = SourceObjectStates.CONFLICT,
                    conflictState = conflictJson("cross_binding_object_id", listOf(prior.currentPath, candidate.path)),
                    updatedAt = now,
                )
                handled += id
                conflicts++
                continue
            }
            updates[id] = reconciledRow(
                prior = prior,
                inspection = inspection,
                id = id,
                identityKind = SourceIdentityKinds.FRONTMATTER,
                targetKind = candidate.kind ?: prior?.targetKind ?: "document",
                now = now,
            )
            handled += id
        }

        val identityByPath = identities.associateBy { it.path }
        for (row in current) {
            if (row.objectId in handled) continue
            if (row.identityKind == SourceIdentityKinds.FRONTMATTER) {
                updates[row.objectId] = row.copy(
                    lastSeenCommit = revision,
                    state = SourceObjectStates.SOURCE_UNAVAILABLE,
                    conflictState = null,
                    updatedAt = now,
                )
                continue
            }
            val currentBlob = tree[row.currentPath]
            if (currentBlob != null) {
                val foreignIdentity = identityByPath[row.currentPath]
                if (foreignIdentity != null && foreignIdentity.objectId != row.objectId) {
                    updates[row.objectId] = row.copy(
                        lastSeenCommit = revision,
                        state = SourceObjectStates.CONFLICT,
                        conflictState = conflictJson(
                            "identity_changed",
                            listOf(row.currentPath, foreignIdentity.objectId),
                        ),
                        updatedAt = now,
                    )
                    conflicts++
                    continue
                }
                if (currentBlob == row.blobSha) {
                    updates[row.objectId] = row.copy(
                        gitCommit = revision,
                        lastSeenCommit = revision,
                        state = if (row.documentVersion > 0) {
                            SourceObjectStates.IMPORTED
                        } else {
                            SourceObjectStates.REGISTERED
                        },
                        conflictState = null,
                        updatedAt = now,
                    )
                } else {
                    val inspection = inspectSourceRef(bindingId, row.currentPath, revision, currentBlob)
                    updates[row.objectId] = reconciledRow(
                        row,
                        inspection,
                        row.objectId,
                        SourceIdentityKinds.SIDECAR,
                        row.targetKind,
                        now,
                    )
                }
                continue
            }

            val exactMoves = tree.entries
                .filter { it.value == row.blobSha && it.key !in identityByPath }
                .map { it.key }
            updates[row.objectId] = when (exactMoves.size) {
                1 -> row.copy(
                    currentPath = exactMoves.single(),
                    previousPathsJson = appendPreviousSourcePath(row.previousPathsJson, row.currentPath),
                    gitCommit = revision,
                    lastSeenCommit = revision,
                    state = SourceObjectStates.MOVED,
                    conflictState = null,
                    updatedAt = now,
                )
                0 -> row.copy(
                    lastSeenCommit = revision,
                    state = SourceObjectStates.SOURCE_UNAVAILABLE,
                    conflictState = null,
                    updatedAt = now,
                )
                else -> {
                    conflicts++
                    row.copy(
                        lastSeenCommit = revision,
                        state = SourceObjectStates.CONFLICT,
                        conflictState = conflictJson("ambiguous_hash_move", exactMoves),
                        updatedAt = now,
                    )
                }
            }
        }

        db.withTransaction {
            updates.values.forEach { dao.upsertObject(it) }
        }
        val rows = dao.objectsForBinding(bindingId)
        return SourceReconcileResult(
            revision = revision,
            registered = rows.count { it.state == SourceObjectStates.REGISTERED },
            imported = rows.count { it.state == SourceObjectStates.IMPORTED },
            updates = rows.count { it.state == SourceObjectStates.UPDATE_AVAILABLE },
            moved = rows.count { it.state == SourceObjectStates.MOVED },
            unavailable = rows.count { it.state == SourceObjectStates.SOURCE_UNAVAILABLE },
            conflicts = rows.count { it.state == SourceObjectStates.CONFLICT },
        )
    }

    suspend fun importDocument(
        bindingId: String,
        path: String,
        revisionOrBranch: String? = null,
        expectedBlobSha: String? = null,
        expectedContentSha256: String? = null,
        objectId: String? = null,
        targetKind: String = "document",
    ): SourceImportResult {
        val inspection = inspectSourceRef(bindingId, path, revisionOrBranch, expectedBlobSha)
        return importInspected(inspection, expectedContentSha256, objectId, targetKind)
    }

    internal suspend fun importInspected(
        inspection: SourceInspection,
        expectedContentSha256: String?,
        objectId: String?,
        targetKind: String,
    ): SourceImportResult {
        val bindingId = inspection.bindingId
        val pathRegistration = dao.objectAtPath(bindingId, inspection.path)
        val frontId = inspection.frontmatter?.infosetId?.takeIf(String::isNotBlank)
        val id = frontId ?: objectId?.takeIf(String::isNotBlank)
            ?: pathRegistration?.objectId
            ?: UUID.randomUUID().toString()
        val identityKind =
            if (frontId != null) SourceIdentityKinds.FRONTMATTER else SourceIdentityKinds.SIDECAR
        val effectiveTarget = inspection.frontmatter?.kind ?: targetKind

        var allowRelocation = false
        val prior = dao.getObject(id)
        if (frontId != null) {
            val same = discoverFrontmatterIdentities(bindingId, inspection.revision)
                .filter { it.objectId == id }
            if (same.size > 1) {
                markConflict(
                    id = id,
                    bindingId = bindingId,
                    inspection = inspection,
                    paths = same.map { it.path },
                    kind = "duplicate_object_id",
                    identityKind = identityKind,
                    targetKind = effectiveTarget,
                )
                error("Duplicate infosetId found in source tree")
            }
            allowRelocation = prior != null && prior.currentPath != inspection.path
        } else if (prior != null && prior.currentPath != inspection.path) {
            val tree = github.listSyncFiles(bindingId, "", inspection.revision)
            val oldStillExists = prior.currentPath in tree
            val exactMove = tree[inspection.path] == prior.blobSha && !oldStillExists
            require(exactMove) { "Sidecar identity move is ambiguous; reconcile source first" }
            allowRelocation = true
        }
        if (prior != null && prior.sourceBindingId != bindingId) {
            error("Object id is already registered to another source binding")
        }

        return importBlob(
            inspection = inspection,
            objectId = id,
            identityKind = identityKind,
            targetKind = effectiveTarget,
            expectedContentSha256 = expectedContentSha256,
            allowRelocation = allowRelocation,
        )
    }

    suspend fun importBlob(
        inspection: SourceInspection,
        objectId: String,
        identityKind: String,
        targetKind: String,
        expectedContentSha256: String? = null,
        allowRelocation: Boolean = false,
    ): SourceImportResult = store.importSnapshot(
        SourceSnapshotInput(
            objectId = objectId,
            sourceBindingId = inspection.bindingId,
            sourceRepo = inspection.sourceRepo,
            sourcePath = inspection.path,
            gitCommit = inspection.revision,
            blobSha = inspection.blobSha,
            bytes = inspection.bytes,
            sourceKind = inspection.sourceKind,
            targetKind = targetKind,
            identityKind = identityKind,
            expectedContentSha256 = expectedContentSha256 ?: inspection.contentSha256,
        ),
        allowRelocation = allowRelocation,
    )

    suspend fun importLocalDocument(
        sourceLocator: String,
        sourceBindingId: String = localSourceBindingId(sourceLocator),
        relativePath: String,
        bytes: ByteArray,
        objectId: String? = null,
        targetKind: String = "document",
    ): SourceImportResult {
        require(sourceLocator.isNotBlank())
        require(sourceBindingId.isNotBlank())
        val path = normalizeSourcePath(relativePath)
        val frontmatter = parseSourceFrontmatter(bytes)
        val stableId = frontmatter?.infosetId?.takeIf(String::isNotBlank)
        val existingAtPath = dao.objectAtPath(sourceBindingId, path)
        val id = stableId ?: objectId?.takeIf(String::isNotBlank)
            ?: existingAtPath?.objectId
            ?: UUID.randomUUID().toString()
        val prior = dao.getObject(id)
        if (prior != null) {
            require(prior.sourceBindingId == sourceBindingId) {
                "Object id is already registered to another source"
            }
        }
        val hash = sourceSha256(bytes)
        return store.importSnapshot(
            SourceSnapshotInput(
                objectId = id,
                sourceBindingId = sourceBindingId,
                sourceRepo = sourceLocator,
                sourcePath = path,
                gitCommit = "local:" + hash,
                blobSha = hash,
                bytes = bytes,
                sourceKind = sourceKindForPath(path),
                targetKind = frontmatter?.kind ?: targetKind,
                identityKind = if (stableId != null) {
                    SourceIdentityKinds.FRONTMATTER
                } else {
                    SourceIdentityKinds.SIDECAR
                },
                expectedContentSha256 = hash,
            ),
            allowRelocation = stableId != null && prior != null && prior.currentPath != path,
        )
    }

    internal suspend fun saveReadingEdition(id: String, expected: Int, bytes: ByteArray): Int {
        val row = requireNotNull(dao.getObject(id))
        require(row.documentVersion == expected && row.sourceKind in setOf("text", "markdown"))
        require(row.targetKind == "reading" || row.targetKind in setOf("document", "book", "novel"))
        val hash = sourceSha256(bytes)
        return store.importSnapshot(SourceSnapshotInput(id, row.sourceBindingId, row.sourceRepo,
            row.currentPath, "local:$hash", hash, bytes, row.sourceKind, row.targetKind,
            row.identityKind, hash)).documentVersion
    }

    suspend fun createRevision(
        bindingId: String,
        objectId: String,
        revisionOrBranch: String? = null,
    ): SourceImportResult {
        val row = requireNotNull(dao.getObject(objectId)) { "Source object not found" }
        require(row.sourceBindingId == bindingId)
        return importDocument(
            bindingId = bindingId,
            path = row.currentPath,
            revisionOrBranch = revisionOrBranch,
            objectId = objectId,
            targetKind = row.targetKind,
        )
    }

    suspend fun verifyHash(
        bindingId: String,
        path: String,
        revisionOrBranch: String?,
        expectedSha256: String,
    ): SourceInspection {
        val inspection = inspectSourceRef(bindingId, path, revisionOrBranch)
        require(inspection.contentSha256.equals(expectedSha256, ignoreCase = true)) {
            "Source content hash mismatch: expected " + expectedSha256 +
                ", got " + inspection.contentSha256
        }
        return inspection
    }

    suspend fun rollbackImport(operationId: String): SourceRollbackResult = store.rollback(operationId)

    suspend fun rollbackLatest(objectId: String): SourceRollbackResult {
        val receipt = requireNotNull(dao.latestActiveReceipt(objectId)) { "No active import receipt" }
        return rollbackImport(receipt.id)
    }

    suspend fun resolveConflict(
        bindingId: String,
        objectId: String,
        chosenPath: String,
        revisionOrBranch: String? = null,
    ): SourceObjectEntity {
        val prior = requireNotNull(dao.getObject(objectId)) { "Source object not found" }
        require(prior.sourceBindingId == bindingId)
        require(prior.state == SourceObjectStates.CONFLICT)
        val inspection = inspectSourceRef(bindingId, chosenPath, revisionOrBranch)
        if (prior.identityKind == SourceIdentityKinds.FRONTMATTER) {
            require(inspection.frontmatter?.infosetId == objectId) {
                "Chosen source does not carry this infosetId"
            }
            val candidates = discoverFrontmatterIdentities(bindingId, inspection.revision)
                .filter { it.objectId == objectId }
            require(candidates.size == 1 && candidates.single().path == inspection.path) {
                "Duplicate infosetId still exists; remove or rename the duplicate first"
            }
        } else {
            require(
                inspection.blobSha == prior.blobSha ||
                    inspection.contentSha256 == prior.contentSha256
            ) { "Chosen file cannot be reconciled with sidecar identity" }
        }
        val row = reconciledRow(
            prior = prior.copy(conflictState = null),
            inspection = inspection,
            id = objectId,
            identityKind = prior.identityKind,
            targetKind = prior.targetKind,
            now = System.currentTimeMillis(),
        )
        dao.upsertObject(row)
        return row
    }

    suspend fun move(
        bindingId: String,
        objectId: String,
        destinationPath: String,
        branch: String,
        expectedRevision: String,
    ): String {
        val row = requireNotNull(dao.getObject(objectId)) { "Source object not found" }
        require(row.sourceBindingId == bindingId)
        require(row.state != SourceObjectStates.CONFLICT)
        val destination = normalizeSourcePath(destinationPath)
        val next = github.editFiles(
            bindingId = bindingId,
            branch = branch,
            expected = expectedRevision,
            message = "Move InfoSET source " + objectId,
            changes = listOf(GitFileChange("move", row.currentPath, destination = destination)),
            beforePublish = {},
        )
        val now = System.currentTimeMillis()
        dao.upsertObject(
            row.copy(
                currentPath = destination,
                previousPathsJson = appendPreviousSourcePath(row.previousPathsJson, row.currentPath),
                gitCommit = next,
                lastSeenCommit = next,
                state = SourceObjectStates.MOVED,
                conflictState = null,
                updatedAt = now,
            )
        )
        return next
    }

    suspend fun rename(
        bindingId: String,
        objectId: String,
        destinationPath: String,
        branch: String,
        expectedRevision: String,
    ): String = move(bindingId, objectId, destinationPath, branch, expectedRevision)

    suspend fun recordEnrichmentState(objectId: String, state: String, error: String? = null) =
        store.markEnrichment(objectId, state, error)

    suspend fun verifyStoredSnapshot(objectId: String, version: Int): Boolean =
        store.verifyStoredSnapshot(objectId, version)

    suspend fun attachToShelf(actorId: String, shelfItemId: String, objectId: String) =
        attach(actorId, "infoset.reading", "reading_item", shelfItemId, "source", objectId)

    suspend fun attachToPool(actorId: String, poolItemId: String, objectId: String) =
        attach(actorId, "infoset.pool", "pool_item", poolItemId, "source", objectId)

    suspend fun attachToMailbox(actorId: String, letterId: String, objectId: String) =
        attach(actorId, InfoSetObjectTypes.MAILBOX_APP, InfoSetObjectTypes.MAILBOX_LETTER, letterId, "source", objectId)

    suspend fun attachToMoment(actorId: String, postId: String, objectId: String) =
        attach(actorId, InfoSetObjectTypes.NOW_APP, InfoSetObjectTypes.NOW_POST, postId, "source", objectId)

    suspend fun attachToCollection(actorId: String, collectionId: String, objectId: String) =
        attach(actorId, "infoset.collection", "collection_item", collectionId, "source", objectId)

    private suspend fun attach(
        actorId: String,
        ownerAppId: String,
        ownerObjectType: String,
        ownerObjectId: String,
        slotKey: String,
        objectId: String,
    ) = references.link(
        ownerActorId = actorId,
        ownerAppId = ownerAppId,
        ownerObjectType = ownerObjectType,
        ownerObjectId = ownerObjectId,
        slotKey = slotKey,
        source = sourceObjectRef(objectId),
        requestingActorId = actorId,
    )

    private suspend fun registerInspection(
        inspection: SourceInspection,
        id: String,
        identityKind: String,
        targetKind: String,
    ): SourceObjectEntity = db.withTransaction {
        val prior = dao.getObject(id)
        if (prior != null) {
            require(prior.sourceBindingId == inspection.bindingId) {
                "Object id is already registered to another source binding"
            }
        }
        val row = reconciledRow(
            prior = prior,
            inspection = inspection,
            id = id,
            identityKind = identityKind,
            targetKind = targetKind,
            now = System.currentTimeMillis(),
        )
        dao.upsertObject(row)
        row
    }

    private suspend fun markConflict(
        id: String,
        bindingId: String,
        inspection: SourceInspection,
        paths: List<String>,
        kind: String,
        identityKind: String,
        targetKind: String,
    ): SourceObjectEntity = db.withTransaction {
        require(inspection.bindingId == bindingId)
        val row = conflictRow(
            prior = dao.getObject(id),
            inspection = inspection,
            id = id,
            identityKind = identityKind,
            targetKind = targetKind,
            paths = paths,
            kind = kind,
            now = System.currentTimeMillis(),
        )
        dao.upsertObject(row)
        row
    }

    private fun reconciledRow(
        prior: SourceObjectEntity?,
        inspection: SourceInspection,
        id: String,
        identityKind: String,
        targetKind: String,
        now: Long,
    ): SourceObjectEntity {
        val pathChanged = prior != null && prior.currentPath != inspection.path
        val contentChanged = prior != null && prior.contentSha256 != inspection.contentSha256
        val state = when {
            prior == null || prior.documentVersion == 0 -> SourceObjectStates.REGISTERED
            contentChanged -> SourceObjectStates.UPDATE_AVAILABLE
            pathChanged -> SourceObjectStates.MOVED
            else -> SourceObjectStates.IMPORTED
        }
        return SourceObjectEntity(
            objectId = id,
            sourceBindingId = inspection.bindingId,
            sourceRepo = inspection.sourceRepo,
            currentPath = inspection.path,
            previousPathsJson = if (pathChanged) {
                appendPreviousSourcePath(prior!!.previousPathsJson, prior.currentPath)
            } else {
                prior?.previousPathsJson ?: "[]"
            },
            identityKind = if (identityKind == SourceIdentityKinds.FRONTMATTER) {
                SourceIdentityKinds.FRONTMATTER
            } else {
                prior?.identityKind ?: identityKind
            },
            sourceKind = inspection.sourceKind,
            targetKind = if ((prior?.documentVersion ?: 0) > 0) prior!!.targetKind else targetKind,
            gitCommit = inspection.revision,
            blobSha = inspection.blobSha,
            contentSha256 = inspection.contentSha256,
            documentVersion = prior?.documentVersion ?: 0,
            importRevision = prior?.importRevision ?: 0,
            targetRef = prior?.targetRef,
            lastSeenCommit = inspection.revision,
            state = state,
            conflictState = null,
            enrichmentState = prior?.enrichmentState ?: SourceEnrichmentStates.NOT_REQUESTED,
            enrichmentError = prior?.enrichmentError,
            updatedAt = now,
        )
    }

    private fun conflictRow(
        prior: SourceObjectEntity?,
        inspection: SourceInspection,
        id: String,
        identityKind: String,
        targetKind: String,
        paths: List<String>,
        kind: String,
        now: Long,
    ): SourceObjectEntity {
        val base = reconciledRow(prior, inspection, id, identityKind, targetKind, now)
        return base.copy(
            state = SourceObjectStates.CONFLICT,
            conflictState = conflictJson(kind, paths),
        )
    }

    private suspend fun discoverFrontmatterIdentities(
        bindingId: String,
        revision: String,
        tree: Map<String, String>? = null,
    ): List<DiscoveredSourceIdentity> {
        val result = mutableListOf<DiscoveredSourceIdentity>()
        val pinnedTree = tree ?: github.listSyncFiles(bindingId, "", revision)
        pinnedTree.entries
            .filter { mayContainFrontmatter(it.key) }
            .sortedBy { it.key }
            .forEach { (path, blobSha) ->
                val file = github.readFileBytes(bindingId, path, revision)
                check(file.sha == blobSha) { "Git tree/blob changed during pinned scan" }
                val frontmatter = parseSourceFrontmatter(file.bytes) ?: return@forEach
                val id = frontmatter.infosetId?.takeIf(String::isNotBlank) ?: return@forEach
                result += DiscoveredSourceIdentity(
                    objectId = id,
                    path = path,
                    blobSha = blobSha,
                    contentSha256 = sourceSha256(file.bytes),
                    kind = frontmatter.kind,
                    sourceKind = sourceKindForPath(path),
                )
            }
        return result
    }

    private suspend fun requireBinding(bindingId: String): GitHubRepositoryBindingEntity =
        requireNotNull(home.getRepositoryBinding(bindingId)) { "GitHub source binding not found" }

    private fun normalizeSourcePath(path: String): String =
        path.trim().trim('/').also { clean ->
            require(clean.isNotEmpty())
            require(clean.split('/').all { it.isNotBlank() && it !in setOf(".", "..", ".git") }) {
                "Source path escapes repository binding"
            }
        }

    private fun mayContainFrontmatter(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase() in setOf("md", "markdown", "txt")

    private fun conflictJson(kind: String, paths: List<String>): String = buildJsonObject {
        put("kind", kind)
        put("paths", JsonArray(paths.distinct().sorted().map(::JsonPrimitive)))
    }.toString()
}
