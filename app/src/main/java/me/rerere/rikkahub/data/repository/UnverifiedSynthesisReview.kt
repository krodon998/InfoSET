package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.flow.first
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

internal data class AuthorizedReviewCandidates(val noteIds: Set<String> = emptySet(),
    val rows: List<MemoryAtom> = emptyList())

/** The same frozen authorization gate for every full-review candidate and its
 * actual evidence, including rewrite/move/retire/compound/split. Read rows,
 * source edges and memberships in bounded batches and return only verified
 * rows belonging to intact notes; never expose stale generated proposal text. */
internal suspend fun authorizedFullReviewCandidates(session: GalaxyReviews, progress: ReviewProgress,
    library: String, actorId: Uuid, store: SettingsStore, db: AppDatabase,
    atoms: AtomicMemoryRepository, archive: ConversationRepository,
    selectedIds: Set<String>? = null): AuthorizedReviewCandidates = db.withTransaction {
    val empty = AuthorizedReviewCandidates()
    if (!progress.fullReview || session.actor != actorId || session.library != library ||
        session.source != progress.source) return@withTransaction empty
    val pending = progress.notes.filter { selectedIds == null || it.id in selectedIds }
    if (pending.isEmpty()) return@withTransaction empty
    val live = session.read()?.takeIf { it == progress } ?: return@withTransaction empty
    val settings = store.awaitLoaded()
    val owner = settings.getAssistantById(actorId)?.takeIf {
        it.memoryId == library && it.enableMemory && !it.isSecretary
    } ?: return@withTransaction empty
    if (!live.done && db.daddyHomeDao().findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name,
            "GALAXY_REVIEW", live.run, System.currentTimeMillis()) == null) return@withTransaction empty
    val galaxies = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
    if (galaxies[live.source]?.let { it.status == "ACTIVE" && it.lockLevel != "FIXED" } != true)
        return@withTransaction empty
    val windows = settings.assistants.filter { it.memoryId == owner.memoryId }.flatMap { assistant ->
        archive.observeBranchMetadata(assistant.id).first().mapNotNull { it.join?.archiveId?.toString() }
    }.toSet()
    val guard = RecallIntent("", windows)
    val scopes = atoms.recallScopes(library)
    val blocked = atoms.excludedSources(library, guard)
    val ids = pending.flatMapTo(linkedSetOf()) { it.allIds }
    val current = atoms.visibleAtomsById(library, ids).filter { atom ->
        atom.id !in scopes && atom.id !in blocked && atom.state != MemoryAtomState.TOMBSTONED && !atom.pinned &&
            atom.negativeFeedbackCount <= atom.positiveFeedbackCount &&
            atom.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE &&
            atom.reviewable() && !guard.personal(atom) && !guard.maintenanceRestricted(atom)
    }.associateBy { it.id }
    val currentIds = current.keys
    val evidence = atoms.ledgerSourceEdges(library, currentIds)
    val edges = currentIds.associateWith { evidence[it].orEmpty() }
    val homes = currentIds.chunked(100).flatMap { db.memoryGalaxyDao().getMembershipsForAtoms(it) }
        .groupBy { it.atomId }
    val eligible = current.values.filter { atom ->
        val rows = homes[atom.id].orEmpty()
        val m = rows.mapTo(linkedSetOf()) { it.galaxyId }
        live.ownsReviewMember(atom.id, m) && rows.none { it.locked } &&
            m.all { id -> galaxies[id]?.let { it.status == "ACTIVE" && it.lockLevel != "FIXED" } == true } &&
            atom.updatedAt == live.versions[atom.id] && live.stamps[atom.id] == reviewIdentity(atom, live.source, m, edges.getValue(atom.id)).stamp
    }
    val claims = mutableMapOf<String, ReviewClaimAttribution>()
    val proven = session.liveSources(eligible, edges, claimAuthors = claims, requireModelEnabled = false)
    val valid = eligible.filter { proven[it.id] != null && proven[it.id] == live.originalStamps[it.id] }.associateBy { it.id }
    val notes = pending.filter { note ->
        note.allIds.distinct() == note.allIds && note.allIds.all(valid::containsKey) &&
            (!note.firstHome || (live.wholeLibrary && live.frozenMembers[note.id] == emptySet<String>() &&
                homes[note.id].orEmpty().isEmpty() && note.moveFromId == null && note.destination != null)) &&
            (note.merge == null || sameVerifiedAuthor(note.allIds.map(valid::getValue), claims)) &&
            note.destination?.let { id ->
                galaxies[id]?.let { it.status == "ACTIVE" && it.lockLevel != "FIXED" &&
                    !guard.sensitive(it.name) && live.allowsTransferTarget(id, it.name) } == true
            } != false &&
            note.moveFromId?.let { id ->
                galaxies[id]?.let { it.status == "ACTIVE" && it.lockLevel != "FIXED" &&
                    !guard.sensitive(it.name) && (id == live.source || live.wholeLibrary && live.transferCatalog?.get(id) == it.name)
                } == true
            } != false
    }
    if (session.read() != live || store.awaitLoaded().assistants != settings.assistants ||
        store.awaitLoaded().getAssistantById(actorId) != owner ||
        (!live.done && db.daddyHomeDao().findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name,
            "GALAXY_REVIEW", live.run, System.currentTimeMillis()) == null)) return@withTransaction empty
    val allowedIds = notes.flatMapTo(linkedSetOf()) { it.allIds }
    AuthorizedReviewCandidates(notes.mapTo(linkedSetOf()) { it.id }, allowedIds.map(valid::getValue))
}

/** Existing callers specifically testing unverified synthesis retain a narrow adapter. */
internal suspend fun authorizedUnverifiedReviewNotes(session: GalaxyReviews, progress: ReviewProgress,
    library: String, actorId: Uuid, store: SettingsStore, db: AppDatabase,
    atoms: AtomicMemoryRepository, archive: ConversationRepository): Set<String> =
    authorizedFullReviewCandidates(session, progress, library, actorId, store, db, atoms, archive,
        progress.notes.filter { it.unverifiedSynthesis }.mapTo(linkedSetOf()) { it.id }).noteIds
