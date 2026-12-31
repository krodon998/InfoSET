package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.ai.GalaxyLedgerRecall
import me.rerere.rikkahub.data.ai.recallSummary
import me.rerere.rikkahub.data.ai.repeatsDecision
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.ai.AtomicMemoryRecallEngine
import me.rerere.rikkahub.data.db.dao.MemoryAtomDAO
import me.rerere.rikkahub.data.db.dao.ObjectReferenceDAO
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.model.MemoryAccessMode
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.MemoryRecallFeedback
import me.rerere.rikkahub.data.model.MemoryRecallFilters
import me.rerere.rikkahub.data.model.MemoryRecallResult
import me.rerere.rikkahub.data.model.RecallWeights
import java.security.MessageDigest
import kotlin.uuid.Uuid

internal data class LedgerEvidenceSnapshot(
    val sources: Map<String, Set<Pair<String, String>>>,
    val scoped: Set<String>,
)

class AtomicMemoryRepository(
    private val dao: MemoryAtomDAO,
    private val objectReferenceDao: ObjectReferenceDAO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var recallClocks: (suspend (String,List<String>) -> Map<String,me.rerere.rikkahub.data.archive.ChatMessageTime>)? = null

    internal constructor(dao: MemoryAtomDAO, references: ObjectReferenceDAO,
        mentionClocks: suspend (String,List<String>) -> Map<String,me.rerere.rikkahub.data.archive.ChatMessageTime>,
        clock: () -> Long
    ) : this(dao, references, clock) { recallClocks = mentionClocks }

    fun observeAtoms(memoryId: String): Flow<List<MemoryAtom>> =
        dao.observeAtoms(memoryId).map { atoms -> atoms.map(MemoryAtomEntity::toModel) }

    internal fun observeVisibleAtoms(memoryId: String): Flow<List<MemoryAtom>> =
        dao.observeVisibleAtoms(memoryId).map { atoms -> atoms.map(MemoryAtomEntity::toModel) }

    // Review and undo dialogs know their member IDs. Keep each cursor below the SQLite bind limit.
    internal suspend fun visibleAtomsById(memoryId: String, ids: Set<String>): List<MemoryAtom> {
        val result = ArrayList<MemoryAtom>(ids.size)
        for (page in ids.asSequence().chunked(100)) {
            dao.visibleAtomsById(memoryId, page).mapTo(result, MemoryAtomEntity::toModel)
        }
        return result
    }

    fun observeRecentTraces(memoryId: String) = dao.observeRecentTraces(memoryId)

    suspend fun getAtoms(memoryId: String): List<MemoryAtom> = dao.getAtoms(memoryId).map(MemoryAtomEntity::toModel)

    suspend fun getAtom(memoryId: String, id: String): MemoryAtom? =
        dao.getAtom(id)?.takeIf { it.memoryId == memoryId }?.toModel()

    suspend fun upsert(atom: MemoryAtom) {
        require(atom.statement.isNotBlank()) { "A memory atom needs a statement" }
        val previous = dao.getAtom(atom.id)?.toModel()
        previous?.primarySourceOrNull()?.let { (kind, ref) ->
            upsertSourceEdge(previous.memoryId, previous.id, kind, ref, previous.createdAt)
        }
        dao.upsertAtom(atom.toEntity())
        atom.primarySourceOrNull()?.let { (kind, ref) ->
            upsertSourceEdge(atom.memoryId, atom.id, kind, ref, atom.createdAt)
        }
    }

    suspend fun sourcesOf(memoryId: String, atomId: String): List<Pair<String, String>> {
        val atom = getAtom(memoryId, atomId) ?: return emptyList()
        val edges = sourceEdgesOf(atomId).toMutableList()
        atom.primarySourceOrNull()?.let(edges::add)
        return edges.distinct()
    }

    internal suspend fun revision(memoryId: String, id: String): AtomRevision {
        val atom = requireNotNull(getAtom(memoryId, id))
        val scope = objectReferenceDao.getOwnerEdges(MEMORY_APP_ID, MEMORY_ATOM_OBJECT_TYPE, id)
            .firstOrNull { it.slotKey == "recall_scope" }?.sourceObjectId ?: "library"
        return AtomRevision(atom, sourcesOf(memoryId, id).toSet(), scope)
    }

    /** Called inside the maintenance transaction, after validating the complete post-edit state. */
    internal suspend fun restoreRevision(saved: AtomRevision, current: AtomRevision): MemoryAtom {
        val atom = saved.atom
        require(atom.id == current.atom.id && atom.memoryId == current.atom.memoryId)
        check(current.sources.containsAll(saved.sources)) { "An original source no longer exists" }
        validateRelations(atom.memoryId, atom.id, atom.relations)
        return replaceRevision(saved, current)
    }

    /** Callers validate source availability and relations for the entire change set first. */
    internal suspend fun replaceRevision(saved: AtomRevision, current: AtomRevision): MemoryAtom {
        val atom = saved.atom
        require(atom.id == current.atom.id && atom.memoryId == current.atom.memoryId)
        val restored = atom.copy(updatedAt = maxOf(clock(), current.atom.updatedAt + 1))
        upsert(restored)
        for ((kind, ref) in saved.sources - current.sources) {
            upsertSourceEdge(atom.memoryId, atom.id, kind, ref, restored.updatedAt)
        }
        for ((kind, ref) in current.sources - saved.sources) {
            val edge = requireNotNull(encodeSource(kind, ref))
            objectReferenceDao.deleteOwnerSourceEdges(
                MEMORY_APP_ID,
                MEMORY_ATOM_OBJECT_TYPE,
                atom.id,
                edge.appId,
                edge.objectType,
                listOf(edge.objectId)
            )
        }
        if (saved.scope != current.scope) setScope(atom, saved.scope)
        return restored
    }

    internal suspend fun insertRevision(revision: AtomRevision) {
        val atom = revision.atom
        require(dao.getAtom(atom.id) == null)
        upsert(atom)
        if (revision.scope != "library") setScope(atom, revision.scope)
        for ((kind, ref) in revision.sources) upsertSourceEdge(atom.memoryId, atom.id, kind, ref, atom.createdAt)
    }

    private suspend fun setScope(atom: MemoryAtom, scope: String) {
        if (scope == "library") {
            objectReferenceDao.deleteOwnerSlot(
                atom.memoryId,
                MEMORY_APP_ID,
                MEMORY_ATOM_OBJECT_TYPE,
                atom.id,
                "recall_scope"
            )
            return
        }
        require(
            ':' in scope && scope.substringBefore(':') in setOf("assistant", "conversation", "project") &&
                scope.substringAfter(':').isNotBlank()
        )
        objectReferenceDao.replaceOwnerSlot(ObjectReferenceEdgeEntity(
            id = "atom_scope_" + digest(atom.id), ownerActorId = atom.memoryId, ownerAppId = MEMORY_APP_ID,
            ownerObjectType = MEMORY_ATOM_OBJECT_TYPE, ownerObjectId = atom.id, slotKey = "recall_scope",
            sourceAppId = MEMORY_APP_ID, sourceObjectType = "atom_recall_scope", sourceObjectId = scope,
            createdByActorId = atom.memoryId, createdAt = clock(),
        ))
    }

    internal suspend fun hasRecallScope(atomId: String): Boolean =
        objectReferenceDao.getOwnerEdges(MEMORY_APP_ID, MEMORY_ATOM_OBJECT_TYPE, atomId)
            .any { it.slotKey == "recall_scope" }

    internal suspend fun recallScopes(library: String) =
        objectReferenceDao.atomRecallScopes(library).associate { it.ownerObjectId to it.sourceObjectId }

    internal suspend fun recallScopes(library: String, ids: Set<String>) =
        ids.chunked(400).flatMap { objectReferenceDao.atomRecallScopesByIds(library, it) }
            .associate { it.ownerObjectId to it.sourceObjectId }

    internal suspend fun incomingRelationIds(library: String, ids: Set<String>): Set<String> =
        dao.relationMetadata(library).flatMap { it.relationsJson.toStringList().filter(ids::contains) }.toSet()

    internal suspend fun incomingRelationOwners(library: String, ids: Set<String>): Set<String> =
        dao.relationMetadata(library).filter { it.relationsJson.toStringList().any(ids::contains) }
            .mapTo(hashSetOf()) { it.id }

    /** A single local read of the library's source edges, not an N+1 query per ledger fact. */
    internal suspend fun ledgerSourceEdges(library: String): Map<String, Set<Pair<String, String>>> =
        ledgerEdges(objectReferenceDao.libraryAtomSourceEdges(library))

    /** Revalidation of a known ledger page/galaxy needs every source edge of
     * those exact members, never the bodies or edges of unrelated galaxies. */
    internal suspend fun ledgerSourceEdges(library: String, ids: Set<String>): Map<String, Set<Pair<String, String>>> {
        val edges = ArrayList<ObjectReferenceEdgeEntity>()
        for (chunk in ids.chunked(100)) edges += objectReferenceDao.libraryAtomSourceEdgesByIds(library, chunk)
        return ledgerEdges(edges)
    }

    /** Canonical source membership can grow or shrink independently of any
     * galaxy. Recheck that exact local source, not every atom in the library. */
    internal suspend fun atomsBySource(library: String, kind: String, ref: String): List<MemoryAtom> =
        dao.getAtomsBySource(library, kind, ref).map(MemoryAtomEntity::toModel)

    internal fun observeLedgerEvidence(library: String): Flow<LedgerEvidenceSnapshot> =
        objectReferenceDao.observeLibraryAtomLedgerEdges(library).map { rows ->
            LedgerEvidenceSnapshot(
                sources = ledgerEdges(rows),
                scoped = rows.filter { it.slotKey == "recall_scope" }.mapTo(hashSetOf()) { it.ownerObjectId },
            )
        }

    private fun ledgerEdges(rows: List<ObjectReferenceEdgeEntity>): Map<String, Set<Pair<String, String>>> =
        rows.asSequence().filter { it.slotKey.startsWith("source_") }
            .mapNotNull { edge -> decodeSourceEdge(edge)?.let { edge.ownerObjectId to it } }
            .groupBy({ it.first }, { it.second }).mapValues { (_, edges) -> edges.toSet() }

    private suspend fun sourceEdgesOf(atomId: String): List<Pair<String, String>> =
        objectReferenceDao.getOwnerEdges(MEMORY_APP_ID, MEMORY_ATOM_OBJECT_TYPE, atomId)
            .mapNotNull(::decodeSourceEdge)
            .distinct()

    private suspend fun upsertSourceEdge(
        memoryId: String,
        atomId: String,
        sourceKind: String,
        sourceRef: String,
        createdAt: Long,
    ) {
        val source = encodeSource(sourceKind, sourceRef) ?: return
        val sourceKey = digest("$sourceKind\u001f$sourceRef").take(24)
        objectReferenceDao.replaceOwnerSlot(
            ObjectReferenceEdgeEntity(
                id = "memsrc_" + digest("$memoryId\u001f$atomId\u001f$sourceKey").take(32),
                ownerActorId = memoryId,
                ownerAppId = MEMORY_APP_ID,
                ownerObjectType = MEMORY_ATOM_OBJECT_TYPE,
                ownerObjectId = atomId,
                slotKey = "source_$sourceKey",
                sourceAppId = source.appId,
                sourceObjectType = source.objectType,
                sourceObjectId = source.objectId,
                createdByActorId = memoryId,
                createdAt = createdAt,
            )
        )
    }

    suspend fun create(
        memoryId: String,
        statement: String,
        occurredAt: Long? = null,
        people: List<String> = emptyList(),
        place: String? = null,
        topic: String? = null,
        sourceKind: String? = null,
        sourceRef: String? = null,
        importance: Double? = null,
        tags: List<String> = emptyList(),
        relations: List<String> = emptyList(),
        pinned: Boolean = false,
    ): MemoryAtom {
        val now = clock()
        val id = Uuid.random().toString()
        val stableRelations = validateRelations(memoryId, id, relations)
        return MemoryAtom(
            id = id,
            memoryId = memoryId,
            statement = statement.trim(),
            occurredAt = occurredAt,
            people = people,
            place = place?.trim()?.takeIf(String::isNotEmpty),
            topic = topic?.trim()?.takeIf(String::isNotEmpty),
            sourceKind = sourceKind?.trim()?.takeIf(String::isNotEmpty),
            sourceRef = sourceRef?.trim()?.takeIf(String::isNotEmpty),
            importance = importance,
            tags = tags,
            relations = stableRelations,
            pinned = pinned,
            createdAt = now,
            updatedAt = now,
        ).also { upsert(it) }
    }

    suspend fun validateRelations(
        memoryId: String,
        atomId: String,
        relationIds: List<String>,
    ): List<String> {
        val ids = relationIds.map(String::trim).filter(String::isNotEmpty).distinct().filterNot { it == atomId }
        ids.forEach { relatedId ->
            val related = getAtom(memoryId, relatedId)
                ?: error("related memory atom is not in the same memory library: $relatedId")
            check(related.state != MemoryAtomState.TOMBSTONED) {
                "cannot create a relation to a tombstoned memory atom: $relatedId"
            }
        }
        return ids
    }

    /**
     * User/Aire deletion is a semantic tombstone, never a physical row delete. Stable IDs remain
     * resolvable from relations/Galaxy history while the deleted body and provenance disappear.
     */
    suspend fun delete(id: String): Boolean {
        val atom = dao.getAtom(id)?.toModel() ?: return false
        if (atom.state == MemoryAtomState.TOMBSTONED) return true
        objectReferenceDao.deleteOwnerEdges(MEMORY_APP_ID, MEMORY_ATOM_OBJECT_TYPE, id)
        dao.upsertAtom(tombstone(atom).toEntity())
        return true
    }

    /**
     * Physically delete tombstoned atoms that nothing references anymore.
     *
     * Tombstones exist so a stable id stays resolvable from relations and galaxy history.
     * Once both external references are gone, the row is pure cost: every batch scan still
     * reads it and its id keeps growing the token window. Two hard references guard a delete:
     *  - [ObjectReferenceDAO.referencesMemoryAtoms] (any object still points at the atom), and
     *  - another atom's `relations_json` still naming this id ([incomingRelationIds]).
     *
     * Recall trace/candidate snapshots are redacted by the existing `memory_clear_deleted_recall`
     * trigger on physical DELETE, so traceability is preserved without keeping the row.
     */
    suspend fun purgeUnreferencedTombstones(library: String): Int {
        val tombstones = dao.tombstoneIds(library)
        if (tombstones.isEmpty()) return 0
        val objectReferenced = objectReferenceDao.referencedMemoryAtomIds(tombstones).toSet()
        val relationReferenced = incomingRelationIds(library, tombstones.toSet())
        val purgeable = tombstones.filter { it !in objectReferenced && it !in relationReferenced }
        for (id in purgeable) dao.deleteAtom(id)
        return purgeable.size
    }

    /**
     * Permanent chat deletion keeps the atom id as a safe tombstone so Galaxy/relation references
     * do not dangle, while removing every semantic field that could reproduce the deleted message.
     * Legacy conversation-only refs are invalidated conservatively because they cannot identify
     * which historical message originally supplied the fact.
     */
    suspend fun invalidateChatMessage(conversationId: String, messageId: String): Int =
        invalidateSources(
            memoryId = null,
            sourceKind = CHAT_SOURCE,
            sourceRefs = listOf(chatSourceRef(conversationId, messageId), conversationId),
        )

    private suspend fun invalidateSources(
        memoryId: String?,
        sourceKind: String,
        sourceRefs: List<String>,
    ): Int {
        val cleanRefs = sourceRefs.map(String::trim).filter(String::isNotEmpty).distinct()
        if (cleanRefs.isEmpty()) return 0
        val source = encodeSource(sourceKind, cleanRefs.first()) ?: return 0
        val edgeIds = objectReferenceDao.getOwnerEdgesBySources(
            ownerAppId = MEMORY_APP_ID,
            ownerObjectType = MEMORY_ATOM_OBJECT_TYPE,
            sourceAppId = source.appId,
            sourceObjectType = source.objectType,
            sourceObjectIds = cleanRefs,
        ).map { it.ownerObjectId }
        val primary = if (memoryId != null) {
            cleanRefs.flatMap { ref -> dao.getAtomsBySource(memoryId, sourceKind, ref) }
        } else {
            cleanRefs.flatMap { ref -> dao.getAtomsBySourceAcrossMemories(sourceKind, ref) }
        }
        val ids = (edgeIds + primary.map { it.id }).distinct()
        ids.forEach { atomId ->
            val entity = dao.getAtom(atomId) ?: return@forEach
            if (memoryId != null && entity.memoryId != memoryId) return@forEach
            val atom = entity.toModel()
            objectReferenceDao.deleteOwnerSourceEdges(
                ownerAppId = MEMORY_APP_ID,
                ownerObjectType = MEMORY_ATOM_OBJECT_TYPE,
                ownerObjectId = atomId,
                sourceAppId = source.appId,
                sourceObjectType = source.objectType,
                sourceObjectIds = cleanRefs,
            )
            val primaryDeleted = atom.sourceKind == sourceKind && atom.sourceRef in cleanRefs
            val remaining = sourceEdgesOf(atomId)
            when {
                // A combined statement may depend on any supporting turn, including a
                // secondary edge. References do not prove the remaining evidence can
                // independently support the old conclusion. Scrub the derived statement,
                // while keeping the remaining source edges for a future explicit review.
                sourceKind == CHAT_SOURCE && (atom.sourceExcerpt != null || remaining.isNotEmpty()) &&
                    (primaryDeleted || atomId in edgeIds) -> {
                    dao.upsertAtom(tombstone(atom).toEntity())
                }
                !primaryDeleted -> Unit
                remaining.isNotEmpty() -> {
                    val replacement = remaining.first()
                    dao.upsertAtom(
                        atom.copy(
                            sourceKind = replacement.first,
                            sourceRef = replacement.second,
                            sourceExcerpt = null,
                            updatedAt = clock(),
                        ).toEntity()
                    )
                }
                else -> dao.upsertAtom(tombstone(atom).toEntity())
            }
        }
        return ids.size
    }

    private fun tombstone(atom: MemoryAtom): MemoryAtom = atom.copy(
        statement = SOURCE_DELETED_STATEMENT,
        occurredAt = null,
        people = emptyList(),
        place = null,
        topic = null,
        event = null,
        change = null,
        reflection = null,
        sourceKind = null,
        sourceRef = null,
        sourceExcerpt = null,
        importance = null,
        stability = null,
        confidence = null,
        tags = emptyList(),
        activation = 0.0,
        state = MemoryAtomState.TOMBSTONED,
        pinned = false,
        updatedAt = clock(),
    )

    /**
     * A Markdown rewrite changes the statement-derived id. Keep the old fact and path intact so
     * FOLLOW_ATOM_ID can compare the two immutable facts; ordinary source deletion still uses
     * [tombstone] above and removes semantic content.
     */
    private fun markdownRewriteTombstone(atom: MemoryAtom): MemoryAtom =
        atom.copy(
            activation = 0.0,
            state = MemoryAtomState.TOMBSTONED,
            pinned = false,
            updatedAt = clock(),
        )

    suspend fun deleteAll(memoryId: String) {
        getAtoms(memoryId).forEach { atom ->
            objectReferenceDao.deleteOwnerEdges(MEMORY_APP_ID, MEMORY_ATOM_OBJECT_TYPE, atom.id)
        }
        dao.deleteAtoms(memoryId)
    }

    suspend fun copyNonMarkdown(fromMemoryId: String, toMemoryId: String) {
        val now = clock()
        val sourceAtoms = getAtoms(fromMemoryId)
        val idMap = sourceAtoms.associate { atom ->
            atom.id to if (atom.sourceKind == MARKDOWN_SOURCE && atom.sourceRef != null) {
                stableMarkdownId(toMemoryId, atom.sourceRef, atom.statement)
            } else {
                "copy_" + digest("$toMemoryId\u001f${atom.id}").take(32)
            }
        }
        sourceAtoms.filter { it.sourceKind != MARKDOWN_SOURCE }.forEach { atom ->
            val copy = atom.copy(
                id = checkNotNull(idMap[atom.id]),
                memoryId = toMemoryId,
                relations = atom.relations.mapNotNull(idMap::get).distinct(),
                recallCount = 0,
                lastRecalledAt = null,
                surfaceCount = 0,
                lastSurfacedAt = null,
                positiveFeedbackCount = 0,
                negativeFeedbackCount = 0,
                createdAt = now,
                updatedAt = now,
            )
            dao.upsertAtom(copy.toEntity())
            sourcesOf(fromMemoryId, atom.id).forEach { (kind, ref) ->
                upsertSourceEdge(toMemoryId, copy.id, kind, ref, now)
            }
        }
    }

    suspend fun syncMarkdownFile(memoryId: String, file: MemoryFile, importedAt: Long = clock()): Int {
        if (me.rerere.rikkahub.data.ai.isMemoryProjection(file.path)) return 0
        val existing = dao.getAtomsBySource(memoryId, MARKDOWN_SOURCE, file.path).associateBy { it.id }
        val ledger = if (file.ledgerRevision() != null) {
            val raw = file.content.substringAfter("\n---\n")
            val local = file.localCanonicalHashes()
            val managed = managedCanonicalEntries(raw).mapTo(hashSetOf()) { it.text }
            parseLedger(raw).filterNot { entry ->
                entry.section == "InfoSET 整理结果" && entry.text in managed && canonicalFactHash(entry.text) in local
            }.associateBy { it.text }
        } else null
        val statements = ledger?.keys?.toList() ?: MarkdownMemoryImporter.extract(file)
        val identityPath = file.ledgerIdentityPath()
        val incoming = statements.map { statement ->
            val entry = ledger?.get(statement)
            val id = stableMarkdownId(memoryId, identityPath, statement)
            val old = existing[id]
            val returning = entry != null && old?.state == MemoryAtomState.TOMBSTONED.name &&
                old.statement == statement && old.sourceExcerpt != null && old.tagsJson != null
            MemoryAtomEntity(
                id = id,
                memoryId = memoryId,
                statement = statement,
                importedAt = old?.importedAt ?: importedAt,
                topic = entry?.section ?: file.title.takeIf { it.isNotBlank() },
                occurredAt = entry?.occurredAt,
                tagsJson = if (!returning && old != null && old.statement == statement && (entry == null || entry.section == old.topic))
                    old.tagsJson else entry?.let { listOf("长期账本", it.section).toJsonOrNull() },
                sourceKind = MARKDOWN_SOURCE,
                sourceRef = file.path,
                sourceExcerpt = entry?.excerpt ?: statement,
                recallCount = old?.recallCount ?: 0,
                lastRecalledAt = old?.lastRecalledAt,
                surfaceCount = old?.surfaceCount ?: 0,
                lastSurfacedAt = old?.lastSurfacedAt,
                activation = if (returning) 1.0 else old?.activation ?: 1.0,
                positiveFeedbackCount = old?.positiveFeedbackCount ?: 0,
                negativeFeedbackCount = old?.negativeFeedbackCount ?: 0,
                state = if (returning) MemoryAtomState.ACTIVE.name else old?.state ?: MemoryAtomState.ACTIVE.name,
                pinned =
                old?.pinned ?: (file.path == MemoryFile.PROFILE_PATH || file.path == MemoryFile.PREFERENCES_PATH),
                createdAt = old?.createdAt ?: importedAt,
                updatedAt = if (!returning && old?.statement == statement &&
                    (entry == null || old.topic == entry.section)) old.updatedAt else importedAt,
            ).also { projected ->
                // A retired line may return upstream. Erased atoms have no source and never match.
                if (returning) dao.upsertAtom(projected)
            }
        }
        val atoms = dao.syncMarkdownAtoms(memoryId, incoming)
        val incomingIds = incoming.mapTo(hashSetOf()) { it.id }
        atoms.forEach { atom ->
            upsertSourceEdge(
                memoryId = memoryId,
                atomId = atom.id,
                sourceKind = MARKDOWN_SOURCE,
                sourceRef = file.path,
                createdAt = oldSourceCreatedAt(atom.id, importedAt),
            )
        }
        // File edits can change a statement-derived compatibility id. Keep the old id as a safe
        // tombstone so existing relations never become dangling references.
        existing.values
            .filter { it.id !in incomingIds && it.state != MemoryAtomState.TOMBSTONED.name }
            .forEach { old ->
                val source = checkNotNull(encodeSource(MARKDOWN_SOURCE, file.path))
                objectReferenceDao.deleteOwnerSourceEdges(
                    ownerAppId = MEMORY_APP_ID,
                    ownerObjectType = MEMORY_ATOM_OBJECT_TYPE,
                    ownerObjectId = old.id,
                    sourceAppId = source.appId,
                    sourceObjectType = source.objectType,
                    sourceObjectIds = listOf(file.path),
                )
                dao.upsertAtom(markdownRewriteTombstone(old.toModel()).toEntity())
            }
        return atoms.size
    }

    suspend fun importMarkdownFiles(memoryId: String, files: List<MemoryFile>, importedAt: Long = clock()): Int {
        var count = 0
        for (file in files) count += syncMarkdownFile(memoryId, file, importedAt)
        return count
    }

    suspend fun deleteMarkdownSource(memoryId: String, path: String) {
        invalidateSources(memoryId, MARKDOWN_SOURCE, listOf(path))
    }

    private suspend fun oldSourceCreatedAt(atomId: String, fallback: Long): Long =
        objectReferenceDao.getOwnerEdges(MEMORY_APP_ID, MEMORY_ATOM_OBJECT_TYPE, atomId)
            .firstOrNull { decodeSourceEdge(it)?.first == MARKDOWN_SOURCE }
            ?.createdAt
            ?: fallback

    internal suspend fun passiveSurface(
        memoryId: String,
        query: String,
        tokenBudget: Int,
        conversationId: String? = null,
        traceKey: String? = null,
        topK: Int = Int.MAX_VALUE,
        threshold: Double = 0.0,
        weights: RecallWeights = RecallWeights(),
        scopeKeys: Set<String> = emptySet(),
        intent: RecallIntent? = null,
        includeAtoms: Boolean = true,
        ledgerFiles: List<MemoryFile> = emptyList(),
        galaxies: List<MemoryGalaxy> = emptyList(),
        standingDecision: String = "",
        semanticHits: Map<String, SemanticRecallHit> = emptyMap(),
        semanticThreshold: Double = 0.78,
    ): MemoryRecallResult = access(
        memoryId = memoryId,
        query = query,
        tokenBudget = tokenBudget,
        conversationId = conversationId,
        destination = if (intent != null) "PASSIVE_SURFACE_PENDING" else "PASSIVE_SURFACE",
        standingDecision = standingDecision, semanticHits = semanticHits, semanticThreshold = semanticThreshold,
        includeAtoms = includeAtoms,
        ledgers = if (intent != null && ledgerFiles.isNotEmpty() && galaxies.isNotEmpty())
            GalaxyLedgerRecall(memoryId, galaxies, ledgerFiles, intent) else null,
        traceKey = traceKey,
        mode = MemoryAccessMode.PASSIVE_SURFACE, scopeKeys = scopeKeys, intent = intent,
        weights = weights,
        topK = topK, threshold = threshold,
    )

    internal suspend fun confirmPassiveUse(traceId: String, actual: Map<String, Int>) =
        dao.confirmPassiveUse(traceId, actual, clock())

    suspend fun activeRecall(
        memoryId: String,
        query: String,
        tokenBudget: Int,
        conversationId: String? = null,
        destination: String = "ACTIVE_RECALL",
        filters: MemoryRecallFilters = MemoryRecallFilters(),
        topK: Int = Int.MAX_VALUE,
        threshold: Double = 0.0,
        weights: RecallWeights = RecallWeights(),
        includeAtoms: Boolean = true,
        scopeKeys: Set<String> = emptySet(),
    ): MemoryRecallResult = access(
        memoryId = memoryId,
        query = query,
        tokenBudget = tokenBudget,
        conversationId = conversationId,
        destination = destination,
        includeAtoms = includeAtoms, scopeKeys = scopeKeys,
        mode = MemoryAccessMode.ACTIVE_RECALL,
        weights = weights,
        filters = filters,
        topK = topK,
        threshold = threshold,
    )

    internal suspend fun excludedSources(memoryId: String, intent: RecallIntent?): Set<String> {
        if (intent == null || intent.excludedWindows.isEmpty()) return emptySet()
        return objectReferenceDao.getActorEdges(memoryId).asSequence().filter {
            it.ownerAppId == MEMORY_APP_ID && it.ownerObjectType == MEMORY_ATOM_OBJECT_TYPE &&
                it.sourceAppId == CHAT_APP_ID && it.sourceObjectType == CHAT_SOURCE_OBJECT_TYPE &&
                it.sourceObjectId.substringBefore('#') in intent.excludedWindows
        }.map { it.ownerObjectId }.toSet()
    }

    suspend fun simulate(
        memoryId: String,
        query: String,
        tokenBudget: Int,
        filters: MemoryRecallFilters = MemoryRecallFilters(),
        topK: Int = Int.MAX_VALUE,
        threshold: Double = 0.0,
        weights: RecallWeights = RecallWeights(),
        scopeKeys: Set<String> = emptySet(),
        intent: RecallIntent? = null,
    ): MemoryRecallResult {
        val now = clock()
        val scopes = recallScopes(memoryId)
        val currentRows = getAtoms(memoryId)
        val derived = deriveLibraryDormancy(currentRows, now)
        val atoms = filterRecallAtoms(
            memoryId = memoryId,
            atoms = currentRows.map { atom -> atom.copy(state = derived.getValue(atom.id)) },
            scopes = scopes,
            effectiveKeys = scopeKeys,
            filters = filters,
        )
        val excluded = excludedSources(memoryId, intent)
        val selection = AtomicMemoryRecallEngine.recall(
            intent = intent,
            atoms = if (excluded.isEmpty()) atoms else atoms.filterNot { it.id in excluded },
            query = query,
            tokenBudget = tokenBudget,
            allowNonLexicalMatch = query.isBlank(),
            topK = topK,
            threshold = threshold,
            weights = weights,
            now = now,
        )
        return MemoryRecallResult(
            traceId = "simulation:" + Uuid.random().toString(),
            memoryId = memoryId,
            query = query,
            createdAt = now,
            tokenBudget = tokenBudget,
            injectedContent = selection.content,
            injectedTokens = selection.tokens,
            destination = "RECALL_INSPECTOR",
            candidates = selection.candidates,
            mode = MemoryAccessMode.SIMULATION,
        )
    }

    /** Compatibility entry point for callers compiled against recall v1. New code should choose a mode explicitly. */
    suspend fun recall(
        memoryId: String,
        query: String,
        tokenBudget: Int,
        conversationId: String? = null,
        destination: String = "ACTIVE_RECALL",
        traceKey: String? = null,
    ): MemoryRecallResult = access(
        memoryId = memoryId,
        query = query,
        tokenBudget = tokenBudget,
        conversationId = conversationId,
        destination = destination,
        traceKey = traceKey,
        mode = MemoryAccessMode.LEGACY_RECALL,
    )

    private suspend fun access(
        memoryId: String,
        query: String,
        tokenBudget: Int,
        conversationId: String?,
        destination: String,
        mode: MemoryAccessMode,
        traceKey: String? = null,
        filters: MemoryRecallFilters = MemoryRecallFilters(),
        topK: Int = Int.MAX_VALUE,
        threshold: Double = 0.0,
        weights: RecallWeights = RecallWeights(),
        includeAtoms: Boolean = true,
        scopeKeys: Set<String> = emptySet(),
        intent: RecallIntent? = null,
        ledgers: GalaxyLedgerRecall? = null,
        standingDecision: String = "",
        semanticHits: Map<String, SemanticRecallHit> = emptyMap(),
        semanticThreshold: Double = 0.78,
    ): MemoryRecallResult {
        val now = clock()
        if (includeAtoms || ledgers != null) refreshDormancy(memoryId, now)
        val scopes = recallScopes(memoryId)
        val effectiveKeys = scopeKeys + listOfNotNull(conversationId?.let { "conversation:$it" })
        val scopeStamp = if (scopes.isEmpty()) {
            ""
        } else {
            digest(Json.encodeToString(scopes) + effectiveKeys.sorted().joinToString())
        }
        suspend fun eligibleRows(): List<MemoryAtom> {
            if (!includeAtoms && ledgers == null) return emptyList()
            val blocked = excludedSources(memoryId, intent)
            val rows = filterRecallAtoms(memoryId, getAtoms(memoryId), scopes, effectiveKeys, filters)
            return if (blocked.isEmpty()) rows else rows.filterNot { it.id in blocked }
        }
        // Both sources share one ranking, trace and feedback row per real atom.
        val live = if (ledgers == null && semanticHits.isEmpty()) null else eligibleRows()
        val edges = if (ledgers == null && semanticHits.isEmpty()) emptyMap() else ledgerSourceEdges(memoryId)
        val semantic = live.orEmpty().mapNotNull { atom ->
            val hit = semanticHits[atom.id]?.takeIf { it.similarity >= semanticThreshold &&
                it.evidence == semanticEvidence(atom, edges[atom.id].orEmpty(), scopes[atom.id]) } ?: return@mapNotNull null
            atom.id to hit.similarity
        }.toMap()
        val sources = ledgers?.sources(live.orEmpty(), scopes.keys, edges, semantic.keys).orEmpty()
        val traceId = traceKey?.let {
            val policyStamp = if (intent == null) "" else digest((if (me.rerere.rikkahub.data.ai.RecallStateQuestion.parse(query) == null) "intent-v4|" else "state-intent-v1|") + query + "|" + tokenBudget +
                "|" + intent.excludedWindows.sorted().joinToString())
            val ledgerStamp = when {
                ledgers != null -> digest("ledger-v1|$includeAtoms|$standingDecision|" +
                    Json.encodeToString(sources.toSortedMap().mapValues { (_, hit) -> listOf(hit.ref, hit.name) }))
                !includeAtoms && mode == MemoryAccessMode.PASSIVE_SURFACE -> "no-atoms"
                else -> ""
            }
            stableTraceId(memoryId, mode, it + scopeStamp + policyStamp + ledgerStamp)
        } ?: Uuid.random().toString()
        if (intent == null) dao.getTrace(traceId)?.let { return it.toRecallResult() }
        val eligible = live ?: eligibleRows()
        // Deduplicate before topK so a recurring fact cannot use up the only short-turn slot.
        val pool = if (ledgers == null) eligible else eligible.filter { atom ->
            if (atom.id in sources) !atom.repeatsDecision(standingDecision) else includeAtoms
        }
        // Metadata only: no full conversations, no vectors, no clock access for ordinary queries.
        // Do not bias an oversized candidate set towards arbitrary first-read windows.
        val stateQuestion = intent?.takeUnless { it.quiet || it.localEntityOnly || it.sensitive(query) }
            ?.let { me.rerere.rikkahub.data.ai.RecallStateQuestion.parse(query) }
        val clockRefs = if (stateQuestion != null) pool.asSequence().filter { a ->
            a.sourceKind == CHAT_SOURCE && a.state != MemoryAtomState.TOMBSTONED &&
                intent != null && intent.accepts(a) && stateQuestion.match(a.statement).grounded
        }.mapNotNull { it.sourceRef }.distinct().take(25).toList() else emptyList()
        val clocks = if (clockRefs.size in 2..24 && clockRefs.distinctBy { it.substringBefore('#') }.size <= 8)
            recallClocks?.invoke(memoryId, clockRefs).orEmpty() else emptyMap()
        val ranked = AtomicMemoryRecallEngine.recall(
            mentionClocks = clocks,
            intent = intent,
            semanticScores = semantic, semanticThreshold = semanticThreshold,
            atoms = pool,
            query = query,
            tokenBudget = tokenBudget,
            allowNonLexicalMatch = mode == MemoryAccessMode.ACTIVE_RECALL && query.isBlank(),
            topK = topK,
            threshold = threshold,
            weights = weights,
            now = now,
        )
        val selection = if (sources.isEmpty()) ranked else ranked.copy(
            candidates = ranked.candidates.map { candidate ->
                sources[candidate.atom.id]?.let { candidate.copy(galaxyLedger = it.name) } ?: candidate
            }
        )
        if (intent != null) dao.getTrace(traceId)?.let { prior ->
            val priorIds = dao.getInjectedAtomIds(traceId).toSet()
            val stable = selection.candidates.filter { it.injected && it.atom.id in priorIds }
            return prior.toRecallResult().copy(candidates = stable, injectedContent = "",
                injectedTokens = stable.sumOf { it.tokenCost })
        }
        val (stored, retainedIds) = dao.recordAndReadAccess(
            trace = MemoryRecallTraceEntity(
                id = traceId,
                memoryId = memoryId,
                conversationId = conversationId,
                query = query,
                createdAt = now,
                tokenBudget = tokenBudget,
                injectedContent = selection.content,
                injectedTokens = selection.tokens,
                destination = destination,
                mode = mode.name,
            ),
            candidates = selection.candidates.map { candidate ->
                MemoryRecallCandidateEntity(
                    traceId = traceId,
                    atomId = candidate.atom.id,
                    rank = candidate.rank,
                    statement = candidate.atom.statement,
                    sourceSummary = candidate.recallSummary(),
                    totalScore = candidate.totalScore,
                    lexicalScore = candidate.lexicalScore,
                    activationScore = candidate.activationScore,
                    importanceScore = candidate.importanceScore,
                    filteredReason = candidate.filteredReason?.name,
                    injected = candidate.injected,
                    tokenCost = candidate.tokenCost,
                    stateAtSelection = candidate.stateAtSelection?.name,
                    relationScore = candidate.relationScore,
                )
            },
            injectedAtomIds = selection.candidates.filter { it.injected }.map { it.atom.id },
        )
        // A concurrent writer may have deleted a selected atom or committed this trace key first.
        val retained = selection.candidates.filter { it.atom.id in retainedIds }
        return stored.toRecallResult().copy(candidates = retained,
            injectedContent = if (intent != null && retained.none { it.injected }) "" else stored.injectedContent)
    }

    private suspend fun filterRecallAtoms(
        memoryId: String,
        atoms: List<MemoryAtom>,
        scopes: Map<String, String>,
        effectiveKeys: Set<String>,
        filters: MemoryRecallFilters,
    ): List<MemoryAtom> {
        val sourceFilter = filters.sourceRef?.trim()?.takeIf(String::isNotEmpty)
        val contentFilters = if (sourceFilter == null) filters else filters.copy(sourceRef = null)
        return buildList {
            for (atom in atoms) {
                if (scopes[atom.id]?.let { it !in effectiveKeys } == true || !contentFilters.matches(atom)) continue
                if (sourceFilter != null) {
                    val evidence = sourcesOf(memoryId, atom.id)
                    if (filters.conversationRef != null && evidence.none { (kind, ref) ->
                            kind == CHAT_SOURCE && ref.substringBefore('#') == filters.conversationRef
                        }) {
                        continue
                    }
                    val sourceMatches = evidence.any { (kind, ref) ->
                        ref == sourceFilter ||
                            (kind == CHAT_SOURCE && ref.startsWith("$sourceFilter#"))
                    }
                    if (!sourceMatches) continue
                }
                add(atom)
            }
        }
    }

    private fun MemoryRecallTraceEntity.toRecallResult(): MemoryRecallResult =
        MemoryRecallResult(
            traceId = this.id,
            memoryId = this.memoryId,
            query = this.query,
            createdAt = this.createdAt,
            tokenBudget = this.tokenBudget,
            injectedContent = this.injectedContent,
            injectedTokens = this.injectedTokens,
            destination = this.destination,
            candidates = emptyList(),
            mode = this.mode.toMemoryAccessMode(),
        )

    /**
     * Dormancy is derived from the last real interaction time, so repeated checks are idempotent and
     * do not need a second decay clock. Pinned atoms stay active; tombstones never wake.
     */
    private suspend fun refreshDormancy(memoryId: String, now: Long) {
        val rows = getAtoms(memoryId)
        val derived = deriveLibraryDormancy(rows, now)
        rows.forEach { atom ->
            val next = derived.getValue(atom.id)
            if (next != atom.state) {
                // Preserve updatedAt: dormancy is derived state, not a semantic edit.
                dao.updateDormancy(
                    atom.id,
                    atom.state.name,
                    next.name,
                    atom.updatedAt,
                    atom.lastRecalledAt,
                    atom.lastSurfacedAt,
                )
            }
        }
    }

    suspend fun candidates(traceId: String) = dao.getCandidates(traceId)

    suspend fun trace(traceId: String) = dao.getTrace(traceId)

    suspend fun deleteTrace(memoryId: String, traceId: String): Boolean =
        dao.deleteTrace(memoryId, traceId) == 1

    internal suspend fun markOffTopic(trace: String, atom: String, vote: String) =
        dao.markOffTopic(trace, atom, vote)

    suspend fun recordFeedback(traceId: String, feedback: MemoryRecallFeedback) {
        dao.recordFeedback(traceId, feedback.name)
    }

    companion object {
        const val MARKDOWN_SOURCE = "MARKDOWN"
        const val CHAT_SOURCE = "CHAT"
        const val SOURCE_DELETED_STATEMENT = "[来源消息已永久删除]"

        fun chatSourceRef(conversationId: String, messageId: String): String =
            "$conversationId#$messageId"

        internal fun stableMarkdownId(memoryId: String, path: String, statement: String): String =
            "md_" + digest("$memoryId\u001f$path\u001f${statement.normalizedForIdentity()}").take(32)

        private fun stableTraceId(memoryId: String, mode: MemoryAccessMode, traceKey: String): String {
            val prefix = if (mode == MemoryAccessMode.PASSIVE_SURFACE) "surface_" else "recall_"
            return prefix + digest("$memoryId\u001f${mode.name}\u001f$traceKey").take(32)
        }

        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}

private const val DAY_MS = 24L * 60 * 60 * 1000

internal fun deriveDormancy(
    atom: MemoryAtom,
    now: Long,
): MemoryAtomState {
    if (atom.pinned || atom.state == MemoryAtomState.TOMBSTONED) return atom.state
    val lastTouch = listOfNotNull(atom.lastRecalledAt, atom.lastSurfacedAt, atom.updatedAt).maxOrNull()
        ?: atom.createdAt
    val age = (now - lastTouch).coerceAtLeast(0L)
    return when {
        age >= 120L * DAY_MS -> MemoryAtomState.DORMANT
        age >= 45L * DAY_MS -> MemoryAtomState.COOLING
        else -> MemoryAtomState.ACTIVE
    }
}

/**
 * The configured policy is a relative tail, not "everyone who turns 120 days old".
 * Rank live unpinned atoms using real recall/surface counters, with older source time
 * breaking ties. Keep newly touched material out of the dormant tail for a short
 * wake grace; the cap is an upper bound, not a quota filled with today's memories.
 *
 * Simulation and real recall use the same pure plan. Derived state never changes
 * updatedAt, source evidence, or the actual meaning of an atom.
 */
internal fun deriveLibraryDormancy(
    rows: List<MemoryAtom>,
    now: Long,
    percent: Int = 30,
): Map<String, MemoryAtomState> {
    require(percent in 0..100)
    val eligible = rows.filter { !it.pinned && it.state != MemoryAtomState.TOMBSTONED }
    fun sourceTime(atom: MemoryAtom): Long = atom.occurredAt ?: atom.createdAt
    fun lastUse(atom: MemoryAtom): Long? = listOfNotNull(atom.lastRecalledAt, atom.lastSurfacedAt).maxOrNull()
    fun meaningfulTouch(atom: MemoryAtom): Long = maxOf(sourceTime(atom), lastUse(atom) ?: Long.MIN_VALUE,
        atom.updatedAt.takeUnless { atom.importedAt == it } ?: Long.MIN_VALUE)
    fun recentlyTouched(atom: MemoryAtom) = (now - meaningfulTouch(atom)).coerceAtLeast(0L) < DAY_MS
    val limit = if (eligible.isEmpty() || percent == 0) {
        0
    } else {
        // Floor the tail at one atom: with a small library the percentage math alone
        // yields limit = 0, which demotes every genuinely 120-day-dormant atom to
        // COOLING and permanently suppresses their COMET projection gate.
        maxOf(1, (eligible.size.toLong() * percent / 100L).toInt())
    }
    val tail = eligible.asSequence().filterNot(::recentlyTouched)
        .sortedWith(compareBy<MemoryAtom> { it.recallCount.toLong() + it.surfaceCount.toLong() }
            .thenBy { lastUse(it) ?: Long.MIN_VALUE }
            .thenBy(::sourceTime)
            .thenBy { it.id })
        .take(limit).mapTo(hashSetOf()) { it.id }
    return rows.associate { atom ->
        atom.id to when {
            atom.pinned || atom.state == MemoryAtomState.TOMBSTONED -> atom.state
            atom.id in tail -> MemoryAtomState.DORMANT
            recentlyTouched(atom) -> MemoryAtomState.ACTIVE
            deriveDormancy(atom, now) == MemoryAtomState.DORMANT -> MemoryAtomState.COOLING
            else -> deriveDormancy(atom, now)
        }
    }
}

internal object MarkdownMemoryImporter {
    private val bullet = Regex("^\\s*[-*+]\\s+(?:\\[[ xX]]\\s*)?(?:\\[stated\\]\\s*)?(.*)$", RegexOption.IGNORE_CASE)

    fun extract(file: MemoryFile): List<String> {
        if (file.isMemorySegment) return emptyList()
        val lines = file.displayBody.lines()
        val bullets = lines.mapNotNull { line -> bullet.matchEntire(line)?.groupValues?.get(1)?.cleanStatement() }
        if (bullets.isNotEmpty()) return bullets.distinct()
        return file.displayBody
            .split(Regex("\\n\\s*\\n"))
            .map { paragraph -> paragraph.lines().filterNot { it.trimStart().startsWith("#") }.joinToString(" ") }
            .mapNotNull { it.cleanStatement() }
            .distinct()
    }

    private fun String.cleanStatement(): String? = replace(Regex("\\s+"), " ").trim().takeIf { it.isNotBlank() }
}

private val atomJson = Json { ignoreUnknownKeys = true }

private fun List<String>.toJsonOrNull(): String? = takeIf { it.isNotEmpty() }?.let(atomJson::encodeToString)

private fun String?.toStringList(): List<String> = if (this.isNullOrBlank()) {
    emptyList()
} else {
    runCatching {
        atomJson.decodeFromString<List<String>>(this)
    }.getOrDefault(emptyList())
}

private data class AtomSourceDescriptor(
    val appId: String,
    val objectType: String,
    val objectId: String,
)

private fun MemoryAtom.primarySourceOrNull(): Pair<String, String>? {
    if (state == MemoryAtomState.TOMBSTONED) return null
    val kind = sourceKind?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val ref = sourceRef?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return kind to ref
}

private fun encodeSource(kind: String, ref: String): AtomSourceDescriptor? {
    val cleanKind = kind.trim().takeIf(String::isNotEmpty) ?: return null
    val cleanRef = ref.trim().takeIf(String::isNotEmpty) ?: return null
    return when (cleanKind) {
        AtomicMemoryRepository.CHAT_SOURCE ->
            AtomSourceDescriptor(CHAT_APP_ID, CHAT_SOURCE_OBJECT_TYPE, cleanRef)
        AtomicMemoryRepository.MARKDOWN_SOURCE ->
            AtomSourceDescriptor(MEMORY_APP_ID, MEMORY_FILE_OBJECT_TYPE, cleanRef)
        else ->
            AtomSourceDescriptor(MEMORY_APP_ID, "memory_source:${cleanKind.lowercase()}", cleanRef)
    }
}

private fun decodeSourceEdge(edge: ObjectReferenceEdgeEntity): Pair<String, String>? = when {
    edge.sourceAppId == CHAT_APP_ID && edge.sourceObjectType == CHAT_SOURCE_OBJECT_TYPE ->
        AtomicMemoryRepository.CHAT_SOURCE to edge.sourceObjectId
    edge.sourceAppId == MEMORY_APP_ID && edge.sourceObjectType == MEMORY_FILE_OBJECT_TYPE ->
        AtomicMemoryRepository.MARKDOWN_SOURCE to edge.sourceObjectId
    edge.sourceAppId == MEMORY_APP_ID && edge.sourceObjectType.startsWith("memory_source:") ->
        edge.sourceObjectType.substringAfter("memory_source:").uppercase() to edge.sourceObjectId
    else -> null
}

private const val MEMORY_APP_ID = "infoset.memory"
private const val CHAT_APP_ID = "infoset.chat"
private const val MEMORY_ATOM_OBJECT_TYPE = "memory_atom"
private const val MEMORY_FILE_OBJECT_TYPE = "memory_file"
private const val CHAT_SOURCE_OBJECT_TYPE = "message"

private fun MemoryAtom.toEntity() = MemoryAtomEntity(
    id = id,
    memoryId = memoryId,
    statement = statement.trim(),
    occurredAt = occurredAt,
    importedAt = importedAt,
    peopleJson = people.toJsonOrNull(),
    place = place,
    topic = topic,
    event = event,
    change = change,
    reflection = reflection,
    sourceKind = sourceKind,
    sourceRef = sourceRef,
    sourceExcerpt = sourceExcerpt,
    importance = importance,
    stability = stability,
    confidence = confidence,
    tagsJson = tags.toJsonOrNull(),
    relationsJson = relations.toJsonOrNull(),
    recallCount = recallCount,
    lastRecalledAt = lastRecalledAt,
    surfaceCount = surfaceCount,
    lastSurfacedAt = lastSurfacedAt,
    activation = activation,
    positiveFeedbackCount = positiveFeedbackCount,
    negativeFeedbackCount = negativeFeedbackCount,
    state = state.name,
    pinned = pinned,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun MemoryAtomEntity.toModel() = MemoryAtom(
    id = id,
    memoryId = memoryId,
    statement = statement,
    occurredAt = occurredAt,
    importedAt = importedAt,
    people = peopleJson.toStringList(),
    place = place,
    topic = topic,
    event = event,
    change = change,
    reflection = reflection,
    sourceKind = sourceKind,
    sourceRef = sourceRef,
    sourceExcerpt = sourceExcerpt,
    importance = importance,
    stability = stability,
    confidence = confidence,
    tags = tagsJson.toStringList(),
    relations = relationsJson.toStringList(),
    recallCount = recallCount,
    lastRecalledAt = lastRecalledAt,
    surfaceCount = surfaceCount,
    lastSurfacedAt = lastSurfacedAt,
    activation = activation,
    positiveFeedbackCount = positiveFeedbackCount,
    negativeFeedbackCount = negativeFeedbackCount,
    state = runCatching { MemoryAtomState.valueOf(state) }.getOrDefault(MemoryAtomState.ACTIVE),
    pinned = pinned,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun String.normalizedForIdentity() = replace(Regex("\\s+"), " ").trim()

private fun MemoryRecallFilters.matches(atom: MemoryAtom): Boolean {
    exactPhrase?.takeIf { it.isNotBlank() }?.let { phrase ->
        if (!atom.statement.contains(phrase, ignoreCase = true) &&
            atom.sourceExcerpt?.contains(phrase, ignoreCase = true) != true
        ) {
            return false
        }
    }
    person?.takeIf { it.isNotBlank() }?.let { value ->
        if (atom.people.none { it.contains(value, ignoreCase = true) } &&
            !atom.statement.contains(value, ignoreCase = true)
        ) {
            return false
        }
    }
    topic?.takeIf { it.isNotBlank() }?.let { value ->
        if (atom.topic?.contains(value, ignoreCase = true) != true &&
            atom.tags.none { it.contains(value, ignoreCase = true) } &&
            !atom.statement.contains(value, ignoreCase = true)
        ) {
            return false
        }
    }
    occurredFrom?.let { from ->
        if (atom.occurredAt == null || atom.occurredAt < from) return false
    }
    occurredTo?.let { to ->
        if (atom.occurredAt == null || atom.occurredAt > to) return false
    }
    sourceRef?.takeIf { it.isNotBlank() }?.let { source ->
        if (atom.sourceRef != source) return false
    }
    return true
}

private fun String.toMemoryAccessMode(): MemoryAccessMode =
    runCatching { MemoryAccessMode.valueOf(this) }.getOrDefault(MemoryAccessMode.LEGACY_RECALL)
