package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.flow.first
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.MemoryAtomState

/** Revalidate the original frozen read authority before displaying any unresolved
 * model suggestion or its evidence. Never restore a hidden source from the note. */
internal suspend fun authorizedUnverifiedReviewNotes(session: GalaxyReviews, progress: ReviewProgress,
    library: String, actorId: Uuid, store: SettingsStore, db: AppDatabase,
    atoms: AtomicMemoryRepository, archive: ConversationRepository): Set<String> {
    if (!progress.fullReview) return emptySet()
    val pending = progress.notes.filter { it.unverifiedSynthesis }
    if (pending.isEmpty()) return emptySet()
    val live = session.read()?.takeIf { it.run == progress.run } ?: return emptySet()
    val settings = store.awaitLoaded()
    val owner = settings.getAssistantById(actorId)?.takeIf {
        it.memoryId == library && it.enableMemory && !it.isSecretary
    } ?: return emptySet()
    if (!live.done && db.daddyHomeDao().findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name,
            "GALAXY_REVIEW", live.run, System.currentTimeMillis()) == null) return emptySet()
    val galaxies = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
    if (galaxies[live.source]?.let { it.status == "ACTIVE" && it.lockLevel != "FIXED" } != true) return emptySet()
    val windows = settings.assistants.filter { it.memoryId == owner.memoryId }.flatMap { assistant ->
        archive.observeBranchMetadata(assistant.id).first().mapNotNull { it.join?.archiveId?.toString() }
    }.toSet()
    val guard = RecallIntent("", windows)
    val scopes = atoms.recallScopes(library)
    val blocked = atoms.excludedSources(library, guard)
    val ids = pending.flatMapTo(linkedSetOf()) { it.allIds }
    val current = atoms.visibleAtomsById(library, ids).filter { atom ->
        atom.id !in scopes && atom.id !in blocked && atom.state == MemoryAtomState.ACTIVE && !atom.pinned &&
            atom.reviewable() && !guard.personal(atom) && !guard.maintenanceRestricted(atom)
    }.associateBy { it.id }
    val edges = current.keys.associateWith { atoms.sourcesOf(library, it).toSet() }
    val members = current.keys.associateWith { id -> db.memoryGalaxyDao().getMembershipsForAtom(id).map { it.galaxyId }.toSet() }
    val eligible = current.values.filter { atom ->
        val m = members.getValue(atom.id)
        live.ownsReviewMember(atom.id, m) && m.all { id -> galaxies[id]?.let { it.status == "ACTIVE" && it.lockLevel != "FIXED" } == true } &&
            atom.updatedAt == live.versions[atom.id] && live.stamps[atom.id] == reviewIdentity(atom, live.source, m, edges.getValue(atom.id)).stamp
    }
    val claims = mutableMapOf<String, ReviewClaimAttribution>()
    val proven = session.liveSources(eligible, edges, claimAuthors = claims, requireModelEnabled = false)
    val valid = eligible.filter { proven[it.id] != null && proven[it.id] == live.originalStamps[it.id] }.associateBy { it.id }
    return pending.filter { note -> note in live.notes && note.allIds.distinct() == note.allIds && note.allIds.all(valid::containsKey) &&
        sameVerifiedAuthor(note.allIds.map(valid::getValue), claims) }.mapTo(linkedSetOf()) { it.id }
}
