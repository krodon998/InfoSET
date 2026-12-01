package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.ai.AtomicMemoryRecallEngine
import me.rerere.rikkahub.data.db.dao.MemoryAtomDAO
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.db.entity.MemoryAtomSourceEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.model.MemoryAccessMode
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.MemoryRecallFilters
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.MemoryRecallFeedback
import me.rerere.rikkahub.data.model.MemoryRecallResult
import java.security.MessageDigest
import kotlin.uuid.Uuid

class AtomicMemoryRepository(
    private val dao: MemoryAtomDAO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    fun observeAtoms(memoryId: String): Flow<List<MemoryAtom>> =
        dao.observeAtoms(memoryId).map { atoms -> atoms.map(MemoryAtomEntity::toModel) }

    fun observeRecentTraces(memoryId: String) = dao.observeRecentTraces(memoryId)

    suspend fun getAtoms(memoryId: String): List<MemoryAtom> = dao.getAtoms(memoryId).map(MemoryAtomEntity::toModel)

    suspend fun getAtom(memoryId: String, id: String): MemoryAtom? =
        dao.getAtom(id)?.takeIf { it.memoryId == memoryId }?.toModel()

    suspend fun upsert(atom: MemoryAtom) {
        require(atom.statement.isNotBlank()) { "A memory atom needs a statement" }
        val previous = dao.getAtom(atom.id)
        previous?.sourceEdgeOrNull()?.let { dao.upsertAtomSource(it) }
        dao.upsertAtom(atom.toEntity())
        atom.sourceEdgeOrNull()?.let { dao.upsertAtomSource(it) }
    }

    suspend fun sourcesOf(memoryId: String, atomId: String): List<Pair<String, String>> {
        val atom = getAtom(memoryId, atomId) ?: return emptyList()
        val edges = dao.getAtomSources(atomId)
            .map { it.sourceKind to it.sourceRef }
            .toMutableList()
        atom.sourceKind?.let { kind ->
            atom.sourceRef?.let { ref -> edges += kind to ref }
        }
        return edges.distinct()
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
        dao.deleteAllAtomSources(id)
        dao.upsertAtom(tombstone(atom).toEntity())
        return true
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
        val edgeIds = if (memoryId != null) {
            dao.getAtomIdsBySources(memoryId, sourceKind, cleanRefs)
        } else {
            // Chat deletion is global across memory libraries because a conversation can be copied
            // between private/global scopes while retaining the same stable message provenance.
            dao.getAtomIdsBySourcesAcrossMemories(sourceKind, cleanRefs)
        }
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
            dao.deleteAtomSources(atomId, sourceKind, cleanRefs)
            val primaryDeleted = atom.sourceKind == sourceKind && atom.sourceRef in cleanRefs
            val remaining = dao.getAtomSources(atomId)
            when {
                !primaryDeleted -> Unit
                remaining.isNotEmpty() -> {
                    val replacement = remaining.first()
                    dao.upsertAtom(
                        atom.copy(
                            sourceKind = replacement.sourceKind,
                            sourceRef = replacement.sourceRef,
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

    suspend fun deleteAll(memoryId: String) = dao.deleteAtoms(memoryId)

    suspend fun copyNonMarkdown(fromMemoryId: String, toMemoryId: String) {
        val now = clock()
        val originals = getAtoms(fromMemoryId).filter { it.sourceKind != MARKDOWN_SOURCE }
        originals.forEach { atom ->
            val copy = atom.copy(
                id = "copy_" + digest("$toMemoryId\u001f${atom.id}").take(32),
                memoryId = toMemoryId,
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
            val sources = sourcesOf(fromMemoryId, atom.id).map { (kind, ref) ->
                MemoryAtomSourceEntity(copy.id, kind, ref, now)
            }
            if (sources.isNotEmpty()) dao.upsertAtomSources(sources)
        }
    }

    suspend fun syncMarkdownFile(memoryId: String, file: MemoryFile, importedAt: Long = clock()): Int {
        val existing = dao.getAtomsBySource(memoryId, MARKDOWN_SOURCE, file.path).associateBy { it.id }
        val atoms = MarkdownMemoryImporter.extract(file).map { statement ->
            val id = stableMarkdownId(memoryId, file.path, statement)
            val old = existing[id]
            MemoryAtomEntity(
                id = id,
                memoryId = memoryId,
                statement = statement,
                importedAt = old?.importedAt ?: importedAt,
                topic = file.title.takeIf { it.isNotBlank() },
                sourceKind = MARKDOWN_SOURCE,
                sourceRef = file.path,
                sourceExcerpt = statement,
                recallCount = old?.recallCount ?: 0,
                lastRecalledAt = old?.lastRecalledAt,
                surfaceCount = old?.surfaceCount ?: 0,
                lastSurfacedAt = old?.lastSurfacedAt,
                activation = old?.activation ?: 1.0,
                positiveFeedbackCount = old?.positiveFeedbackCount ?: 0,
                negativeFeedbackCount = old?.negativeFeedbackCount ?: 0,
                state = old?.state ?: MemoryAtomState.ACTIVE.name,
                pinned = old?.pinned ?: (file.path == MemoryFile.PROFILE_PATH || file.path == MemoryFile.PREFERENCES_PATH),
                createdAt = old?.createdAt ?: importedAt,
                updatedAt = if (old?.statement == statement) old.updatedAt else importedAt,
            )
        }
        val incomingIds = atoms.mapTo(hashSetOf()) { it.id }
        if (atoms.isNotEmpty()) dao.upsertAtoms(atoms)
        atoms.forEach { atom ->
            dao.upsertAtomSource(
                MemoryAtomSourceEntity(
                    atomId = atom.id,
                    sourceKind = MARKDOWN_SOURCE,
                    sourceRef = file.path,
                    createdAt = oldSourceCreatedAt(atom.id, importedAt),
                )
            )
        }
        // File edits can change a statement-derived compatibility id. Keep the old id as a safe
        // tombstone so existing relations never become dangling references.
        existing.values
            .filter { it.id !in incomingIds }
            .forEach { old ->
                dao.deleteAtomSources(old.id, MARKDOWN_SOURCE, listOf(file.path))
                dao.upsertAtom(tombstone(old.toModel()).toEntity())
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
        dao.getAtomSources(atomId)
            .firstOrNull { it.sourceKind == MARKDOWN_SOURCE }
            ?.createdAt
            ?: fallback

    suspend fun passiveSurface(
        memoryId: String,
        query: String,
        tokenBudget: Int,
        conversationId: String? = null,
        traceKey: String? = null,
    ): MemoryRecallResult = access(
        memoryId = memoryId,
        query = query,
        tokenBudget = tokenBudget,
        conversationId = conversationId,
        destination = "PASSIVE_SURFACE",
        traceKey = traceKey,
        mode = MemoryAccessMode.PASSIVE_SURFACE,
    )

    suspend fun activeRecall(
        memoryId: String,
        query: String,
        tokenBudget: Int,
        conversationId: String? = null,
        destination: String = "ACTIVE_RECALL",
        filters: MemoryRecallFilters = MemoryRecallFilters(),
    ): MemoryRecallResult = access(
        memoryId = memoryId,
        query = query,
        tokenBudget = tokenBudget,
        conversationId = conversationId,
        destination = destination,
        mode = MemoryAccessMode.ACTIVE_RECALL,
        filters = filters,
    )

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
    ): MemoryRecallResult {
        val now = clock()
        refreshDormancy(memoryId, now)
        val traceId = traceKey?.let { stableTraceId(memoryId, mode, it) } ?: Uuid.random().toString()
        dao.getTrace(traceId)?.let { trace ->
            return MemoryRecallResult(
                traceId = trace.id,
                memoryId = trace.memoryId,
                query = trace.query,
                createdAt = trace.createdAt,
                tokenBudget = trace.tokenBudget,
                injectedContent = trace.injectedContent,
                injectedTokens = trace.injectedTokens,
                destination = trace.destination,
                candidates = emptyList(),
                mode = trace.mode.toMemoryAccessMode(),
            )
        }
        val sourceFilter = filters.sourceRef?.trim()?.takeIf(String::isNotEmpty)
        val contentFilters = if (sourceFilter == null) filters else filters.copy(sourceRef = null)
        val atoms = getAtoms(memoryId).filter { atom ->
            contentFilters.matches(atom) && (
                sourceFilter == null ||
                    sourcesOf(memoryId, atom.id).any { (kind, ref) ->
                        ref == sourceFilter ||
                            (kind == CHAT_SOURCE && ref.startsWith("$sourceFilter#"))
                    }
                )
        }
        val selection = AtomicMemoryRecallEngine.recall(
            atoms = atoms,
            query = query,
            tokenBudget = tokenBudget,
            allowNonLexicalMatch = mode == MemoryAccessMode.ACTIVE_RECALL && query.isBlank(),
        )
        val result = MemoryRecallResult(
            traceId = traceId,
            memoryId = memoryId,
            query = query,
            createdAt = now,
            tokenBudget = tokenBudget,
            injectedContent = selection.content,
            injectedTokens = selection.tokens,
            destination = destination,
            candidates = selection.candidates,
            mode = mode,
        )
        dao.recordAccess(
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
                    sourceSummary = candidate.atom.sourceSummary,
                    totalScore = candidate.totalScore,
                    lexicalScore = candidate.lexicalScore,
                    activationScore = candidate.activationScore,
                    importanceScore = candidate.importanceScore,
                    filteredReason = candidate.filteredReason?.name,
                    injected = candidate.injected,
                    tokenCost = candidate.tokenCost,
                )
            },
            injectedAtomIds = selection.candidates.filter { it.injected }.map { it.atom.id },
        )
        return result
    }

    /**
     * Dormancy is derived from the last real interaction time, so repeated checks are idempotent and
     * do not need a second decay clock. Pinned atoms stay active; tombstones never wake.
     */
    private suspend fun refreshDormancy(memoryId: String, now: Long) {
        val coolingAfter = 45L * DAY_MS
        val dormantAfter = 120L * DAY_MS
        getAtoms(memoryId).forEach { atom ->
            if (atom.pinned || atom.state == MemoryAtomState.TOMBSTONED) return@forEach
            val lastTouch = listOfNotNull(atom.lastRecalledAt, atom.lastSurfacedAt, atom.updatedAt).maxOrNull()
                ?: atom.createdAt
            val age = (now - lastTouch).coerceAtLeast(0L)
            val next = when {
                age >= dormantAfter -> MemoryAtomState.DORMANT
                age >= coolingAfter -> MemoryAtomState.COOLING
                else -> MemoryAtomState.ACTIVE
            }
            if (next != atom.state) {
                // Preserve updatedAt: dormancy is derived state, not a semantic edit.
                dao.upsertAtom(atom.copy(state = next).toEntity())
            }
        }
    }

    suspend fun candidates(traceId: String) = dao.getCandidates(traceId)

    suspend fun trace(traceId: String) = dao.getTrace(traceId)

    suspend fun recordFeedback(traceId: String, feedback: MemoryRecallFeedback) {
        dao.recordFeedback(traceId, feedback.name)
    }

    companion object {
        const val MARKDOWN_SOURCE = "MARKDOWN"
        const val CHAT_SOURCE = "CHAT"
        const val SOURCE_DELETED_STATEMENT = "[来源消息已永久删除]"
        private const val DAY_MS = 24L * 60 * 60 * 1000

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

internal object MarkdownMemoryImporter {
    private val bullet = Regex("^\\s*[-*+]\\s+(?:\\[[ xX]]\\s*)?(?:\\[stated\\]\\s*)?(.*)$", RegexOption.IGNORE_CASE)

    fun extract(file: MemoryFile): List<String> {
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

private fun String?.toStringList(): List<String> = if (this.isNullOrBlank()) emptyList() else runCatching {
    atomJson.decodeFromString<List<String>>(this)
}.getOrDefault(emptyList())

private fun MemoryAtom.sourceEdgeOrNull(): MemoryAtomSourceEntity? {
    val kind = sourceKind?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val ref = sourceRef?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (state == MemoryAtomState.TOMBSTONED) return null
    return MemoryAtomSourceEntity(
        atomId = id,
        sourceKind = kind,
        sourceRef = ref,
        createdAt = createdAt,
    )
}

private fun MemoryAtomEntity.sourceEdgeOrNull(): MemoryAtomSourceEntity? =
    toModel().sourceEdgeOrNull()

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
        ) return false
    }
    person?.takeIf { it.isNotBlank() }?.let { value ->
        if (atom.people.none { it.contains(value, ignoreCase = true) } &&
            !atom.statement.contains(value, ignoreCase = true)
        ) return false
    }
    topic?.takeIf { it.isNotBlank() }?.let { value ->
        if (atom.topic?.contains(value, ignoreCase = true) != true &&
            atom.tags.none { it.contains(value, ignoreCase = true) } &&
            !atom.statement.contains(value, ignoreCase = true)
        ) return false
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
