package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import android.content.Context
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.ai.memoryStamp
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

internal data class CrossGalaxyApplyResult(val applied: Int, val skipped: Int, val historyIds: List<String>)
internal data class CrossGalaxyMergeHistory(val id: String, val memberCount: Int, val occurredAt: Long, val undone: Boolean)
@Serializable
private data class CrossGalaxyMergeJournal(
    val basis: String, val group: String, val operation: String, val target: String,
    val proofs: Map<String, String>, val homes: Set<String>,
)

/** Local-only selected groups; every candidate must still be a strictly proven
 * duplicate. Separate journal in Room, not a fabricated whole-library review. */
internal class CrossGalaxyDecisionApplyService(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsStore,
    private val atoms: AtomicMemoryRepository,
    private val archive: ConversationRepository,
    private val merge: AtomMergeService,
) {
    private val audit get() = db.daddyHomeDao()
    private val galaxy get() = db.memoryGalaxyDao()

    private suspend fun owner(library: String, actor: Uuid): Assistant {
        val current = settings.awaitLoaded().getAssistantById(actor)
        check(current != null && current.memoryId == library && current.enableMemory && !current.isSecretary) {
            "当前记忆库权限已经变化"
        }
        return current
    }

    private suspend fun validateHomes(library: String, homes: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity>) {
        check(homes.isNotEmpty() && homes.all { home ->
            !home.locked && galaxy.getGalaxy(home.galaxyId)?.let { row ->
                row.memoryId == library && row.status == "ACTIVE" && row.lockLevel != "FIXED"
            } == true
        }) { "候选归属已改变、固定或锁定" }
    }

    /** Source proof from actual messages. No shared-library blanket access:
     * this narrow write only uses originals owned by the selected Agent. */
    private suspend fun proofs(
        library: String, actor: Uuid, rows: List<AtomRevision>,
        claims: MutableMap<String, ReviewClaimAttribution>? = null,
    ): Map<String, String> {
        val current = owner(library, actor)
        val prefs = settings.awaitLoaded()
        val windows = prefs.assistants.filter { it.memoryId == library }.flatMap {
            archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() }
        }.toSet()
        val guard = RecallIntent("", windows)
        val scopes = atoms.recallScopes(library, rows.mapTo(hashSetOf()) { it.atom.id })
        for (row in rows) {
            val atom = row.atom
            if (atom.memoryId != library || row.scope != "library" || atom.id in scopes ||
                atom.pinned || atom.state != MemoryAtomState.ACTIVE || guard.personal(atom) ||
                atom.sourceKind != AtomicMemoryRepository.CHAT_SOURCE || row.sources.isEmpty()) return emptyMap()
            for ((kind, ref) in row.sources) {
                val window = reviewChatReference(ref)?.first ?: return emptyMap()
                if (kind != AtomicMemoryRepository.CHAT_SOURCE || window in windows ||
                    archive.atomHeader(Uuid.parse(window))?.assistantId != actor) return emptyMap()
            }
        }
        val result = liveReviewSourceFingerprints(archive, prefs, current, rows.map { it.atom },
            rows.associate { it.atom.id to it.sources }, scopes, windows,
            claimAuthors = claims, requireModelEnabled = false)
        return rows.mapNotNull { row -> result[row.atom.id]?.let { raw ->
            row.atom.id to memoryStamp(raw + "/" + segmentEvidenceVersion(row.atom, row.sources, row.scope) +
                "/" + listOf(row.atom.state, row.atom.pinned, row.atom.tags, row.atom.relations))
        } }.toMap()
    }

    suspend fun apply(library: String, actor: Uuid, plan: CrossGalaxyDecisionPlan,
        selectedGroupIds: Set<String>): CrossGalaxyApplyResult = GalaxyReviews.lock.withLock {
        db.withTransaction {
            owner(library, actor)
            if (selectedGroupIds.isEmpty()) return@withTransaction CrossGalaxyApplyResult(0, 0, emptyList())
            val selection = CrossGalaxyDecisionPlanner(context, actor, library).verifyLocked(plan, selectedGroupIds)
                ?: return@withTransaction CrossGalaxyApplyResult(0, selectedGroupIds.size, emptyList())
            check(selection.basis == plan.basis && selection.groups.all { it.id in selectedGroupIds })
            val allIds = selection.groups.flatMap { it.memberIds }
            check(allIds.size == allIds.distinct().size && allIds.toSet() == selection.memberIds)
            val receipts = mutableListOf<String>()
            for (group in selection.groups) {
                if (group.hintOnly) continue // inspection is never write authority, even on direct invocation
                val receipt = tryGroup(library, actor, selection.basis, group.id,
                    group.memberIds.sorted(), group.galaxyIds, group.complementary)
                if (receipt != null) receipts += receipt
            }
            CrossGalaxyApplyResult(receipts.size, selectedGroupIds.size - receipts.size, receipts)
        }
    }

    /** Explicit keep-original choice lasts only for the same immutable member
     * evidence. No review grant, no model call, no mutation of any atom. */
    suspend fun retain(library: String, actor: Uuid, plan: CrossGalaxyDecisionPlan,
        selectedGroupIds: Set<String>): Int = GalaxyReviews.lock.withLock {
        db.withTransaction {
            owner(library, actor)
            val selection = CrossGalaxyDecisionPlanner(context, actor, library).verifyLocked(plan, selectedGroupIds)
                ?: return@withTransaction 0
            check(selection.groups.all { it.id in selectedGroupIds })
            for (group in selection.groups) {
                check(group.retentionKeys.size == 1 && group.retentionKeys.single().startsWith("pair-v2/"))
                for (key in group.retentionKeys) {
                    val id = UUID.nameUUIDFromBytes("cross-keep/$library/$actor/$key".toByteArray()).toString()
                    audit.upsertAuditEvent(ActorAuditEventEntity(id, actor.toString(), "cross_galaxy_retain",
                        executionSource = "CROSS_GALAXY_REVIEW_UI", sourceRef = library, targetRef = key,
                        result = "SUCCEEDED", detail = group.id, occurredAt = System.currentTimeMillis()))
                }
            }
            selection.groups.size
        }
    }

    /** A journal ID is a single-use confirmation bound to exact plan basis and group. */
    private fun journalId(library: String, actor: Uuid, basis: String, group: String) =
        UUID.nameUUIDFromBytes("cross-galaxy/$library/$actor/$basis/$group".toByteArray()).toString()

    private suspend fun tryGroup(
        library: String, actor: Uuid, basis: String, groupId: String, ids: List<String>, allowedHomes: Set<String>, complementary: Boolean,
    ): String? {
        if (ids.size !in 2..16 || ids.distinct().size != ids.size) return null
        val journal = journalId(library, actor, basis, groupId)
        if (audit.crossGalaxyMergeReceipt(library, actor.toString(), journal) != null) return null
        val revisions = ids.map { atoms.getAtom(library, it) ?: return null }.map { atoms.revision(library, it.id) }
        val rows = revisions.map { it.atom }
        val homes = revisions.associate { row -> row.atom.id to galaxy.getMembershipsForAtom(row.atom.id) }
        // Refuse all relation rewrites, even a possible selected incoming edge;
        // no hidden additional atom can acquire permission through a suggestion.
        if (rows.any { it.relations.isNotEmpty() } ||
            db.objectReferenceDao().referencesMemoryAtoms(ids) ||
            atoms.incomingRelationIds(library, ids.toSet()).isNotEmpty())
            return null
        val homeIds = homes.values.flatten().map { it.galaxyId }.toSet()
        if (homeIds.size < 2 || !allowedHomes.containsAll(homeIds)) return null
        try { homes.values.forEach { validateHomes(library, it) } } catch (_: IllegalStateException) { return null }
        val claims = mutableMapOf<String, ReviewClaimAttribution>()
        val sourceProofs = proofs(library, actor, revisions, claims)
        if (sourceProofs.keys != ids.toSet() || !sameVerifiedAuthor(rows, claims) || rows.size != 2) return null
        val target = rows.minBy { it.id }
        val text = if (complementary) crossThemeText(rows[0],rows[1],claims) ?: return null else {
            if (!verifiedCrossGalaxyFact(rows[0],rows[1],claims)) return null
            target.statement
        }
        val donors = rows.filterNot { it.id == target.id }.map { it.id }.sorted()
        // Source proof and home checks happen in caller's Room transaction.
        val operation = merge.merge(library, target.id, donors, text)
        val detail = CrossGalaxyMergeJournal(basis, groupId, operation, target.id, sourceProofs, homeIds)
        audit.upsertAuditEvent(ActorAuditEventEntity(journal, actor.toString(), "cross_galaxy_merge",
            DaddyCapability.MEMORY_WRITE.name, "CROSS_GALAXY_REVIEW_UI", library, target.id, "SUCCEEDED",
            Json.encodeToString(CrossGalaxyMergeJournal.serializer(), detail), System.currentTimeMillis()))
        return journal
    }

    suspend fun history(library: String, actor: Uuid): List<CrossGalaxyMergeHistory> = db.withTransaction {
        owner(library, actor)
        audit.crossGalaxyMergeHistory(library, actor.toString()).mapNotNull { event ->
            val detail = decode(event) ?: return@mapNotNull null
            CrossGalaxyMergeHistory(event.id, detail.proofs.size, event.occurredAt, event.result == "UNDONE")
        }
    }

    private fun decode(event: ActorAuditEventEntity): CrossGalaxyMergeJournal? =
        event.detail?.let { runCatching { Json.decodeFromString(CrossGalaxyMergeJournal.serializer(), it) }.getOrNull() }

    suspend fun undo(library: String, actor: Uuid, historyId: String): String = GalaxyReviews.lock.withLock {
        db.withTransaction {
        owner(library, actor)
        val event = requireNotNull(audit.crossGalaxyMergeReceipt(library, actor.toString(), historyId))
        check(event.result == "SUCCEEDED")
        val journal = requireNotNull(decode(event))
        check(journalId(library, actor, journal.basis, journal.group) == historyId && event.targetRef == journal.target)
        val actual = audit.atomOperationReceipt(library, DADDY_ACTOR_ID, journal.operation)
        check(actual != null && actual.action == "memory_atom_merge" && actual.targetRef == journal.target && actual.result == "SUCCEEDED")
        val validated = linkedSetOf<String>()
        val receipt = merge.undoReviewMergeOrMove(library, journal.operation, "memory_atom_merge") { saved ->
            val id = saved.revision.atom.id
            validateHomes(library, saved.memberships)
            val liveHomes = galaxy.getMembershipsForAtom(id)
            if (liveHomes.isNotEmpty()) validateHomes(library, liveHomes)
            check((saved.memberships + liveHomes).all { it.galaxyId in journal.homes })
            val proof = proofs(library, actor, listOf(saved.revision))[id]
            check(proof != null && proof == journal.proofs[id]) { "原话或授权变化，未撤回跨星系合并" }
            validated += id
        }
        check(validated == journal.proofs.keys) { "跨星系回执范围已变化" }
        audit.upsertAuditEvent(event.copy(result = "UNDONE"))
        receipt
        }
    }
}
