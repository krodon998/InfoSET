package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import java.io.File
import java.util.UUID
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.skills.SkillFrontmatterParser
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class SegmentEdit(val library: String, val path: String, val before: String?, val afterVersion: String?, val beforeUpdatedAt: Long? = null)

@Serializable
internal data class SegmentGroupSnapshot(val library: String, val changes: List<SegmentEdit>)

internal data class SegmentOutputDraft(val path: String, val body: String, val sourceAtomIds: List<String> = emptyList())

internal data class SegmentEvidence(val id: String, val statement: String, val occurredAt: Long?, val sources: Set<Pair<String, String>>, val version: String)

internal class MemorySegmentService(
    private val files: MemoryRepository, private val atoms: AtomicMemoryRepository,
    private val database: AppDatabase, directory: File,
) {
    private val snapshots = EncryptedSnapshotStore(directory, SegmentEdit.serializer())
    private val groups = EncryptedSnapshotStore(File(directory, "groups"), SegmentGroupSnapshot.serializer())
    private val audit get() = database.daddyHomeDao()

    private fun segmentPath(path: String): String {
        val valid = requireNotNull(MemoryFile.normalizePath(path))
        require(valid.startsWith("/segments/")) { "Segment paths must be under /segments/" }
        return valid
    }

    private suspend fun archiveRefs(library: String, ids: List<String>): List<String> {
        require(ids.isNotEmpty() && ids.distinct() == ids) { "Provide distinct source atoms" }
        return requireNotNull(liveArchiveRefs(library, ids)) { "Source atom is missing" }
    }

    private suspend fun liveArchiveRefs(library: String, ids: List<String>): List<String>? =
        ids.flatMap { id ->
            val atom = atoms.getAtom(library, id) ?: return null
            if (atom.state == MemoryAtomState.TOMBSTONED) return null
            atoms.sourcesOf(library, id).filter { it.first == AtomicMemoryRepository.CHAT_SOURCE }.map { it.second }
        }.distinct().sorted()

    private suspend fun sourceRefs(library: String, ids: List<String>): List<String> {
        require(ids.isNotEmpty() && ids.distinct() == ids) { "Provide distinct source atoms" }
        return requireNotNull(liveSourceRefs(library, ids)) { "Source atom is missing" }
    }

    private suspend fun liveSourceRefs(library: String, ids: List<String>): List<String>? =
        ids.flatMap { id ->
            val atom = atoms.getAtom(library, id) ?: return null
            if (atom.state == MemoryAtomState.TOMBSTONED) return null
            atoms.sourcesOf(library, id).map { (kind, ref) -> "$kind:$ref" }
        }.distinct().sorted()


    private suspend fun versions(library: String, ids: List<String>): List<String> = ids.map { id ->
        requireNotNull(atoms.segmentSourceVersion(library, id)) { "Missing source atom" }.version
    }

    /** Return only the identity/version of an existing target, even if its old evidence went stale. */
    suspend fun versionForRewrite(library: String, path: String): String? {
        val file = files.getFile(library, segmentPath(path)) ?: return null
        check(file.isMemorySegment) { "This file has no segment metadata" }
        return file.version
    }

    suspend fun read(library: String, path: String): MemoryFile? {
        val file = files.getFile(library, segmentPath(path)) ?: return null
        check(file.isMemorySegment) { "This file has no segment metadata" }
        validateSources(library, file.content)
        return file
    }

    /** Return only live source-linked segments. The cursor is the last returned path. */
    suspend fun search(library: String, query: String, after: String?, limit: Int): List<MemoryFile> {
        require(limit in 1..50)
        var cursor = after?.let(::segmentPath).orEmpty()
        return database.withTransaction {
            val matches = mutableListOf<MemoryFile>()
            while (true) {
                val batch = files.segmentPage(library, cursor, 32)
                if (batch.isEmpty()) break
                for (file in batch) {
                    if (!file.isMemorySegment) continue
                    if (!file.title.contains(query, ignoreCase = true) &&
                        !file.body.contains(query, ignoreCase = true) &&
                        !file.path.contains(query, ignoreCase = true)) continue
                    val meta = SkillFrontmatterParser.parse(file.content)
                    val ids = meta.getList("sourceAtomIds")
                    if (ids.isEmpty() || ids.distinct() != ids) continue
                    val refs = liveArchiveRefs(library, ids) ?: continue
                    if (!refs.containsAll(meta.getList("sourceArchiveRefs"))) continue
                    val allRefs = liveSourceRefs(library, ids) ?: continue
                    val storedAllRefs = meta.getList("sourceRefs")
                    if (storedAllRefs.isNotEmpty() && !allRefs.containsAll(storedAllRefs)) continue
                    if (!segmentVersionsMatch(meta, allowLegacy = true) { atoms.segmentSourceVersion(library, it) }) continue
                    matches.add(file)
                    if (matches.size == limit + 1) return@withTransaction matches
                }
                cursor = batch.last().path
            }
            matches
        }
    }

    suspend fun inspect(library: String, reference: String) = audit.segmentReceipt(library, DADDY_ACTOR_ID, reference)

    suspend fun revision(library: String, reference: String): SegmentEdit? = database.withTransaction {
        val receipt = inspect(library, reference) ?: return@withTransaction null
        if (receipt.action != "memory_segment_write") return@withTransaction null
        val path = requireNotNull(receipt.targetRef)
        if (read(library, path) == null) return@withTransaction null
        val snapshot = snapshots.read(UUID.fromString(reference))
        check(snapshot.library == library && snapshot.path == path && snapshot.afterVersion == receipt.detail)
        val content = snapshot.before ?: return@withTransaction null
        validateSources(library, content)
        snapshot
    }

    suspend fun recordRead(library: String, target: String, found: Boolean): String {
        val id = UUID.randomUUID().toString()
        audit.upsertAuditEvent(ActorAuditEventEntity(id = id, actorId = DADDY_ACTOR_ID, action = "memory_segment_read",
            capability = DaddyCapability.MEMORY_READ.name, executionSource = "CHAT_TOOL", sourceRef = library, targetRef = target,
            result = if (found) "SUCCEEDED" else "NOT_FOUND", occurredAt = System.currentTimeMillis()))
        return id
    }

    private suspend fun validateSources(library: String, content: String) {
        val meta = SkillFrontmatterParser.parse(content)
        check(segmentVersionsMatch(meta, allowLegacy = true) { atoms.segmentSourceVersion(library, it) }) {
            "Segment evidence has changed; regenerate from current source atoms"
        }
        val ids = meta.getList("sourceAtomIds")
        val liveArchive = archiveRefs(library, ids)
        check(liveArchive.containsAll(meta.getList("sourceArchiveRefs"))) { "A segment source has been removed" }
        val storedAll = meta.getList("sourceRefs")
        if (storedAll.isNotEmpty()) {
            val liveAll = sourceRefs(library, ids)
            check(liveAll.containsAll(storedAll)) { "A segment source has been removed" }
        }
    }

    suspend fun generationEvidence(library: String, ids: List<String>): List<SegmentEvidence> = database.withTransaction {
        require(ids.size in 1..64 && ids == ids.distinct()) { "Select 1 to 64 distinct source atoms" }
        ids.map { id ->
            val atom = requireNotNull(atoms.getAtom(library, id)) { "Missing source atom" }
            check(atom.state != MemoryAtomState.TOMBSTONED) { "Removed source atom" }
            SegmentEvidence(id, atom.statement, atom.occurredAt, atoms.sourcesOf(library, id).toSet(),
                requireNotNull(atoms.segmentSourceVersion(library, id)).version)
        }
    }

    suspend fun write(
        library: String, path: String, version: String, body: String, sourceIds: List<String>,
        title: String?, importance: Double?, eligible: Boolean?,
        generatedFrom: List<SegmentEvidence>? = null, generatedBy: String? = null,
    ): Pair<String, MemoryFile?> {
        require(body.isNotBlank() && (importance == null || importance in 0.0..1.0))
        val normalized = segmentPath(path)
        return files.editSegmentFile(database, library, normalized, version, content = { old ->
            require(old == null || old.isMemorySegment) { "An ordinary memory file already uses this path" }
            val meta = old?.let { SkillFrontmatterParser.parse(it.content).toMap() }.orEmpty().toMutableMap()
            meta["kind"] = "memory_segment"
            meta["sourceAtomIds"] = sourceIds
            meta["sourceArchiveRefs"] = archiveRefs(library, sourceIds)
            meta["sourceRefs"] = sourceRefs(library, sourceIds)
            meta["sourceEvidenceVersions"] = versions(library, sourceIds)
            meta["createdAt"] = meta["createdAt"] ?: System.currentTimeMillis()
            meta["scope"] = meta["scope"] ?: "library"
            meta["importance"] = importance ?: meta["importance"] ?: 0.5
            meta["eligible"] = eligible ?: meta["eligible"] ?: true
            if (title != null) meta["title"] = title
            if (generatedFrom == null) {
                meta.remove("generatedByModel")
                meta.remove("promptVersion")
            } else {
                check(generationEvidence(library, sourceIds) == generatedFrom) { "Source atoms changed during generation" }
                meta["generatedByModel"] = requireNotNull(generatedBy)
                meta["promptVersion"] = "segment-synthesis-2"
            }
            val content = SkillFrontmatterParser.compose(meta, body)
            validateSources(library, content)
            content
        }) { old, next -> record(library, normalized, "memory_segment_write", old, next) }
    }

    suspend fun changePolicy(library: String, path: String, version: String, scope: String?, dormant: Boolean?,
                             eligible: Boolean?, importance: Double?): Pair<String, MemoryFile?> {
        require(scope != null || dormant != null || eligible != null || importance != null) { "Specify a policy change" }
        require(importance == null || importance in 0.0..1.0)
        require(scope == null || scope == "library" || (scope.substringBefore(':') in setOf("assistant","conversation","project") &&
            ':' in scope && scope.substringAfter(':').isNotBlank()))
        val normalized = segmentPath(path)
        return files.editSegmentFile(database, library, normalized, version, content = { current ->
            val file = requireNotNull(current)
            require(file.isMemorySegment)
            validateSources(library, file.content)
            val meta = SkillFrontmatterParser.parse(file.content).toMap().toMutableMap()
            scope?.let { meta["scope"] = it }; dormant?.let { meta["dormant"] = it }
            eligible?.let { meta["eligible"] = it }; importance?.let { meta["importance"] = it }
            val content = SkillFrontmatterParser.compose(meta, file.body)
            validateSources(library, content)
            content
        }) { old, next -> record(library, normalized, "memory_segment_write", old, next) }
    }

    suspend fun changeSources(
        library: String, path: String, version: String, add: List<String>, remove: List<String>,
    ): Pair<String, MemoryFile?> {
        require(add.isNotEmpty() || remove.isNotEmpty()) { "Specify a source change" }
        require(add.distinct() == add && remove.distinct() == remove && add.none { it in remove })
        val normalized = segmentPath(path)
        return files.editSegmentFile(database, library, normalized, version, content = { current ->
            val file = requireNotNull(current)
            require(file.isMemorySegment)
            validateSources(library, file.content)
            val frontmatter = SkillFrontmatterParser.parse(file.content)
            val previous = frontmatter.getList("sourceAtomIds")
            require(previous.containsAll(remove) && add.none { it in previous }) { "Source membership conflict" }
            val ids = previous.filterNot { it in remove } + add
            val values = frontmatter.toMap().toMutableMap()
            values["sourceArchiveRefs"] = archiveRefs(library, ids)
            values["sourceRefs"] = sourceRefs(library, ids)
            values["sourceAtomIds"] = ids
            values["sourceEvidenceVersions"] = versions(library, ids)
            val content = SkillFrontmatterParser.compose(values, "") + "\n" + file.body
            validateSources(library, content)
            content
        }) { old, next -> record(library, normalized, "memory_segment_write", old, next) }
    }

    suspend fun reshape(
        library: String, action: String, inputs: Map<String, String>, outputs: List<SegmentOutputDraft>,
    ): Pair<String, List<MemoryFile>> {
        require((action == "merge" && inputs.size in 2..16 && outputs.size == 1) ||
            (action == "split" && inputs.size == 1 && outputs.size in 2..16))
        val targets = outputs.map { segmentPath(it.path) }
        val sources = inputs.mapKeys { segmentPath(it.key) }
        require(sources.size == inputs.size && targets.distinct() == targets && targets.none { it in sources })
        require(outputs.all { it.body.isNotBlank() })
        val versions = sources + targets.associateWith { MemoryRepository.NEW_FILE_VERSION }
        return files.editSegmentFiles(database, library, versions, content = { old ->
            val parents = sources.keys.map { requireNotNull(old[it]) }
            parents.forEach { check(it.isMemorySegment); validateSources(library, it.content) }
            val metadata = parents.map { SkillFrontmatterParser.parse(it.content) }
            val union = metadata.flatMap { it.getList("sourceAtomIds") }.distinct()
            val memberships = if (action == "merge") {
                require(outputs.single().sourceAtomIds.isEmpty() || outputs.single().sourceAtomIds.toSet() == union.toSet())
                listOf(union)
            } else outputs.map { it.sourceAtomIds }
            require(memberships.flatten().toSet() == union.toSet()) { "Every original source must be retained" }
            val contents = mutableMapOf<String, String?>()
            sources.keys.forEach { contents[it] = null }
            outputs.forEachIndexed { index, draft ->
                val ids = memberships[index]
                val values = mapOf(
                    "kind" to "memory_segment", "scope" to metadata.map { it["scope"] ?: "library" }.distinct().single(),
                    "dormant" to metadata.any { it.toMap()["dormant"] == true },
                    "createdAt" to System.currentTimeMillis(),
                    "eligible" to metadata.all { it.toMap()["eligible"] == true },
                    "importance" to (metadata.mapNotNull { (it.toMap()["importance"] as? Number)?.toDouble() }.maxOrNull() ?: 0.5),
                    "sourceAtomIds" to ids,
                    "sourceArchiveRefs" to archiveRefs(library, ids),
                    "sourceRefs" to sourceRefs(library, ids),
                    "sourceEvidenceVersions" to versions(library, ids),
                )
                val content = SkillFrontmatterParser.compose(values, draft.body)
                validateSources(library, content)
                contents[targets[index]] = content
            }
            contents
        }) { old, next ->
            val id = UUID.randomUUID()
            val changes = versions.keys.map { path -> SegmentEdit(library, path, old[path]?.content, next[path]?.version, old[path]?.updatedAt) }
            val snapshot = SegmentGroupSnapshot(library, changes)
            groups.write(id, snapshot)
            check(groups.read(id) == snapshot)
            for (change in changes) log(UUID.randomUUID().toString(), library, change.path, "memory_segment_group_change", id.toString())
            log(id.toString(), library, targets.first(), "memory_segment_$action", null)
            id.toString() to next.values.filterNotNull()
        }
    }

    private suspend fun undoGroup(library: String, reference: String): Pair<String, MemoryFile?> {
        val snapshot = groups.read(UUID.fromString(reference))
        check(snapshot.library == library)
        val undoId = UUID.nameUUIDFromBytes("segment-undo/$reference".toByteArray(Charsets.UTF_8)).toString()
        inspect(library, undoId)?.let { return undoId to null }
        val versions = snapshot.changes.associate { it.path to (it.afterVersion ?: MemoryRepository.NEW_FILE_VERSION) }
        val restoredTimes = snapshot.changes.associate { it.path to it.beforeUpdatedAt }
        return files.editSegmentFiles(database, library, versions, restoredTimes, content = {
            snapshot.changes.associate { change ->
                val last = audit.lastSegmentChange(library, DADDY_ACTOR_ID, change.path)
                check(last?.action == "memory_segment_group_change" && last.detail == reference) { "A later segment edit exists" }
                change.path to change.before?.also { validateSources(library, it) }
            }
        }) { _, next ->
            for (path in versions.keys) log(UUID.randomUUID().toString(), library, path, "memory_segment_undo", reference)
            log(undoId, library, reference, "memory_segment_group_undo", reference)
            undoId to next.values.firstOrNull { it != null }
        }
    }

    suspend fun remove(library: String, path: String, version: String): Pair<String, MemoryFile?> {
        val normalized = segmentPath(path)
        return files.editSegmentFile(database, library, normalized, version, content = { old ->
            require(old?.isMemorySegment == true)
            null
        }) { old, next -> record(library, normalized, "memory_segment_delete", old, next) }
    }

    suspend fun undo(library: String, reference: String): Pair<String, MemoryFile?> {
        val receipt = requireNotNull(audit.segmentReceipt(library, DADDY_ACTOR_ID, reference))
        if (receipt.action in setOf("memory_segment_merge", "memory_segment_split")) return undoGroup(library, reference)
        require(receipt.action in setOf("memory_segment_write", "memory_segment_delete"))
        val prior = snapshots.read(UUID.fromString(reference))
        require(prior.library == library && prior.path == receipt.targetRef)
        val last = audit.lastSegmentChange(library, DADDY_ACTOR_ID, prior.path)
        if (last?.action == "memory_segment_undo" && last.detail == reference) return last.id to null
        return files.editSegmentFile(database, library, segmentPath(prior.path), prior.afterVersion ?: MemoryRepository.NEW_FILE_VERSION,
            content = { current ->
                check(audit.lastSegmentChange(library, DADDY_ACTOR_ID, prior.path)?.id == reference) { "A later segment operation exists" }
                if (current != null) check(current.isMemorySegment && current.version == prior.afterVersion)
                prior.before?.also { validateSources(library, it) }
            },
            restoredTime = prior.beforeUpdatedAt,
        ) { _, restored ->
            val id = UUID.randomUUID().toString()
            log(id, library, prior.path, "memory_segment_undo", reference)
            id to restored
        }
    }

    private suspend fun record(library: String, path: String, action: String, old: MemoryFile?, next: MemoryFile?): Pair<String, MemoryFile?> {
        val id = UUID.randomUUID()
        val snapshot = SegmentEdit(library, path, old?.content, next?.version, old?.updatedAt)
        snapshots.write(id, snapshot)
        check(snapshots.read(id) == snapshot)
        log(id.toString(), library, path, action, next?.version)
        return id.toString() to next
    }

    private suspend fun log(id: String, library: String, path: String, action: String, detail: String?) {
        audit.upsertAuditEvent(ActorAuditEventEntity(id = id, actorId = DADDY_ACTOR_ID, action = action,
            capability = DaddyCapability.MEMORY_WRITE.name, executionSource = "CHAT_TOOL", sourceRef = library,
            targetRef = path, result = "SUCCEEDED", detail = detail, occurredAt = System.currentTimeMillis()))
    }
}
