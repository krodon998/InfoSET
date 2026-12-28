package me.rerere.rikkahub.data.repository

import android.content.Context
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** A read-only candidate shell. Never contains statements, quotes, prompt text
 * or a permission token. The stable ID is a fingerprint of the current proof. */
internal data class CrossGalaxyDecisionGroup(
    val id: String,
    val galaxyIds: Set<String>,
    val label: String,
    val memberIds: Set<String>,
) {
    val memberCount: Int get() = memberIds.size
}

internal data class CrossGalaxyDecisionPlan(
    val groups: List<CrossGalaxyDecisionGroup> = emptyList(),
    val completedGalaxies: Int = 0,
    val eligibleAtoms: Int = 0,
    val candidatePairs: Int = 0,
    val scheduledPairs: Int = 0,
    val basis: String = "",
    val valid: Boolean = true,
    val unavailableReports: Int = 0,
    val memberProofs: Map<String, String> = emptyMap(),
)

/** Proof of a fresh local selection, not authorization to send or mutate. */
internal data class CrossGalaxyDecisionSelection(
    val memberIds: Set<String>,
    val sourceGalaxyIds: Set<String>,
    val basis: String,
    val groups: List<CrossGalaxyDecisionGroup>,
    val memberProofs: Map<String, String>,
)

internal fun ReviewProgress.isCompletedScopedDecisionInput(): Boolean =
    fullReview && !wholeLibrary && done && !paused && failure.isBlank() &&
        uncertainWork == null && outputDeferredIds.isEmpty() && uncertainRoomIds.isEmpty() &&
        prepared == null && frozenMembers.isNotEmpty()

/** Local-only discovery before an explicitly requested decision update. Each
 * accepted member is backed by a separate completed scoped FULL review, not
 * inferred from a galaxy count, title, model result alone, or whole-library scope.
 * The planner never accesses the runtime/provider, creates a review grant, or
 * modifies the existing per-galaxy report. */
internal class CrossGalaxyDecisionPlanner(context: Context, private val actor: Uuid, private val library: String) :
    KoinComponent {
    private val app = context.applicationContext
    private val store by inject<SettingsStore>()
    private val atoms by inject<AtomicMemoryRepository>()
    private val galaxies by inject<MemoryGalaxyRepository>()
    private val archive by inject<ConversationRepository>()

    private data class Finished(val galaxy: MemoryGalaxy, val session: GalaxyReviews, val report: ReviewProgress)

    suspend fun scan(): CrossGalaxyDecisionPlan = scanInternal(lockHeld = false)

    private suspend fun <T> readReports(lockHeld: Boolean, action: suspend () -> T): T =
        if (lockHeld) action() else GalaxyReviews.lock.withLock { action() }

    private suspend fun scanInternal(lockHeld: Boolean): CrossGalaxyDecisionPlan =
        withContext(if (lockHeld) kotlin.coroutines.EmptyCoroutineContext else Dispatchers.IO) {
        val settings = store.awaitLoaded()
        val owner = settings.getAssistantById(actor)?.takeIf {
            it.memoryId == library && it.enableMemory && it.atomizationModelEnabled && !it.isSecretary
        } ?: return@withContext CrossGalaxyDecisionPlan(valid = false)
        val windows = settings.assistants.filter { it.memoryId == library }.flatMap {
            archive.observeBranchMetadata(it.id).first().mapNotNull { branch -> branch.join?.archiveId?.toString() }
        }.toSet()
        val guard = RecallIntent("", windows)
        val catalog = galaxies.observeAll(library).first().filter { it.memoryId == library }
        val open = catalog.filter { it.status == "ACTIVE" && it.lockLevel != "FIXED" && !guard.sensitive(it.name) }
        val openIds = open.mapTo(hashSetOf()) { it.id }
        var unavailable = 0
        val reports = readReports(lockHeld) {
            open.sortedBy { it.id }.mapNotNull { galaxy ->
                val session = GalaxyReviews(app, actor, library, galaxy.id)
                val report = try { session.read() }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { unavailable++; null }
                report?.takeIf { it.source == galaxy.id && it.isCompletedScopedDecisionInput() }
                    ?.let { Finished(galaxy, session, it) }
            }
        }
        if (reports.size < 2) return@withContext CrossGalaxyDecisionPlan(
            completedGalaxies = reports.size, unavailableReports = unavailable)
        val membership = membershipIds(catalog)
        val blocked = atoms.recallScopes(library).keys + atoms.excludedSources(library, guard)
        val edges = atoms.ledgerSourceEdges(library)
        val candidatesByReport = reports.associateWith { finished ->
            val report = finished.report
            val pending = report.notes.flatMapTo(hashSetOf()) { it.allIds }
            report.verified.filterTo(linkedSetOf()) { id ->
                id !in pending && id !in blocked && id in report.frozenMembers && id in report.originalStamps &&
                    report.retainedReasons[id] in setOf("independent", "no_change", "different_subject")
            }
        }
        val ids = candidatesByReport.values.flatten().toSet()
        val live = atoms.visibleAtomsById(library, ids).associateBy { it.id }
        val rowsById = linkedMapOf<String, MemoryAtom>()
        val authorized = linkedMapOf<String, Set<String>>()
        val proofs = linkedMapOf<String, String>()
        for ((finished, candidates) in candidatesByReport) {
            val report = finished.report
            val visible = candidates.mapNotNull { id ->
                val row = live[id] ?: return@mapNotNull null
                val members = membership[id].orEmpty()
                row.takeIf {
                    it.memoryId == library && it.state == MemoryAtomState.ACTIVE && !it.pinned &&
                        it.reviewable() && !guard.personal(it) && !guard.maintenanceRestricted(it) &&
                        report.ownsReviewMember(id, members) && members.all(openIds::contains) &&
                        it.updatedAt == report.versions[id] &&
                        report.stamps[id] == reviewIdentity(it, report.source, members, edges[id].orEmpty()).stamp
                }
            }
            // Exact live selected message versions/visibility, original quote
            // coverage, scopes, archive window, and source-owner permission.
            val originals = finished.session.liveSources(visible, edges)
            val accepted = visible.filter { originals[it.id] == report.originalStamps[it.id] && it.id in originals }
            authorized[report.source] = accepted.mapTo(linkedSetOf()) { it.id }
            accepted.forEach { row ->
                rowsById[row.id] = row
                proofs["${report.source}/${row.id}"] = atomDigest(
                    report.run + "/" + report.versions[row.id] + "/" + report.stamps[row.id] + "/" + originals.getValue(row.id))
            }
        }
        // A member present in two completed reports shares both prior groups;
        // it cannot appear as a new cross-galaxy match with either report.
        val local = reviewBridgePlan(rowsById.values.toList(), authorized.values.map { it.toList() },
            MemorySemanticIndex(app).reviewNeighbours(library,
                rowsById.values.associate { it.id to semanticEvidence(it, edges[it.id].orEmpty(), null) }))
        // Packed model pages are an efficiency detail of the reusable local
        // bridge planner. Here one shell is one independently selected pair,
        // not every unrelated pair that happened to fit a common page.
        val groups = local.pages.flatMap { it.chunked(2) }.mapNotNull { page ->
            val members = page.toSet()
            val sources = authorized.filterValues { it.any(members::contains) }.keys.toSortedSet()
            if (sources.size < 2) return@mapNotNull null
            val material = sources.flatMap { source -> members.mapNotNull { proofs["$source/$it"] } }.sorted()
            CrossGalaxyDecisionGroup(atomDigest(listOf(actor.toString(), library,
                members.sorted().joinToString(","), material.joinToString(",")).joinToString("/")),
                sources, sources.map { id -> open.first { it.id == id }.name }.joinToString(" × "), members)
        }
        // Never display a shell built from reports or owner permissions that
        // changed during the scan. No model or persistent write can occur here.
        val stillCurrent = readReports(lockHeld) {
            reports.all { finished ->
                try { finished.session.read() == finished.report }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { false }
            }
        } && store.awaitLoaded().getAssistantById(actor) == owner
        if (!stillCurrent) return@withContext CrossGalaxyDecisionPlan(valid = false)
        val basis = atomDigest(buildString {
            append(actor).append('/').append(library)
            reports.forEach { append('/').append(it.report.run).append('/').append(it.report.generation) }
            proofs.toSortedMap().forEach { (key, proof) -> append('/').append(key).append('/').append(proof) }
            groups.forEach { append('/').append(it.id) }
        })
        CrossGalaxyDecisionPlan(groups, reports.size, rowsById.size, local.candidatePairs, local.scheduledPairs,
            basis, unavailableReports = unavailable, memberProofs = proofs)
    }

    /** Re-run all permission/original/member checks just before accepting a
     * displayed selection. Caller still needs explicit, separate outbound/write
     * authorization and a scoped execution path; this does not grant either. */
    suspend fun verify(plan: CrossGalaxyDecisionPlan, selectedGroupIds: Set<String>): CrossGalaxyDecisionSelection? {
        return verifyInternal(plan, selectedGroupIds, lockHeld = false)
    }

    /** Mutation callers must already own GalaxyReviews.lock, before their Room
     * transaction. This prevents lock inversion and verifies the same scope. */
    suspend fun verifyLocked(plan: CrossGalaxyDecisionPlan, selectedGroupIds: Set<String>): CrossGalaxyDecisionSelection? =
        verifyInternal(plan, selectedGroupIds, lockHeld = true)

    private suspend fun verifyInternal(plan: CrossGalaxyDecisionPlan, selectedGroupIds: Set<String>,
        lockHeld: Boolean): CrossGalaxyDecisionSelection? {
        if (!plan.valid || plan.basis.isBlank() || selectedGroupIds.isEmpty() ||
            !plan.groups.map { it.id }.containsAll(selectedGroupIds)) return null
        val current = scanInternal(lockHeld)
        if (!current.valid || current.basis != plan.basis) return null
        val groups = current.groups.filter { it.id in selectedGroupIds }
        if (groups.size != selectedGroupIds.size) return null
        val ids = groups.flatMapTo(linkedSetOf()) { it.memberIds }
        val sources = groups.flatMapTo(linkedSetOf()) { it.galaxyIds }
        return CrossGalaxyDecisionSelection(ids, sources, current.basis, groups,
            current.memberProofs.filterKeys { key -> key.substringBefore('/') in sources && key.substringAfter('/') in ids })
    }
}
