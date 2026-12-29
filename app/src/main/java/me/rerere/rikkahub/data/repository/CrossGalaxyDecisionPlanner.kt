package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.withTransaction
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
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
    val retentionKeys: Set<String> = emptySet(),
    val complementary: Boolean = false,
    val hintOnly: Boolean = false,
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
    val excludedAtoms: Int = 0,
    val retainedAtoms: Int = 0,
    val retainedPairs: Int = 0,
    val incompleteGalaxies: Int = 0,
)

/** Proof of a fresh local selection, not authorization to send or mutate. */
internal data class CrossGalaxyDecisionSelection(
    val memberIds: Set<String>,
    val sourceGalaxyIds: Set<String>,
    val basis: String,
    val groups: List<CrossGalaxyDecisionGroup>,
    val memberProofs: Map<String, String>,
    val rows: Map<String, MemoryAtom> = emptyMap(),
)

internal fun ReviewProgress.isCompletedScopedDecisionInput(): Boolean =
    fullReview && !wholeLibrary && done && !paused && failure.isBlank() &&
        uncertainWork == null && outputDeferredIds.isEmpty() && uncertainRoomIds.isEmpty() && historyInvalidatedIds.isEmpty() &&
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
    private val db by inject<AppDatabase>()

    private data class Finished(val galaxy: MemoryGalaxy, val session: GalaxyReviews, val report: ReviewProgress)

    // Per-instance diagnostics used by the real Room regression. No persisted telemetry.
    internal var fullScans = 0
        private set
    internal var scopedChecks = 0
        private set
    suspend fun scan(): CrossGalaxyDecisionPlan = scanInternal(lockHeld = false)

    private suspend fun <T> readReports(lockHeld: Boolean, action: suspend () -> T): T =
        if (lockHeld) action() else GalaxyReviews.lock.withLock { action() }

    private suspend fun scanInternal(lockHeld: Boolean): CrossGalaxyDecisionPlan =
        withContext(if (lockHeld) kotlin.coroutines.EmptyCoroutineContext else Dispatchers.IO) {
        fullScans++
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
            open.filter { it.atomIds.isNotEmpty() }.sortedBy { it.id }.mapNotNull { galaxy ->
                val session = GalaxyReviews(app, actor, library, galaxy.id)
                val report = try { session.read() }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { unavailable++; null }
                report?.takeIf { it.source == galaxy.id && it.isCompletedScopedDecisionInput() }
                    ?.let { Finished(galaxy, session, it) }
            }
        }
        val reportIds = reports.mapTo(hashSetOf()) { it.galaxy.id }
        val incomplete = open.count { g -> g.atomIds.isNotEmpty() && g.id !in reportIds }
        if (reports.size < 2) return@withContext CrossGalaxyDecisionPlan(
            completedGalaxies = reports.size, unavailableReports = unavailable, incompleteGalaxies = incomplete)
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
        // Apply rejects any relation rewrite or external reference. Filter before
        // ranking so high-score relation hints cannot starve executable pairs.
        val relationBlocked = atoms.getAtoms(library).filter { it.state != MemoryAtomState.TOMBSTONED }
            .flatMap { row -> if (row.relations.isEmpty()) emptyList() else row.relations + row.id }.toSet()
        val referenced = ids.chunked(400).flatMap { db.objectReferenceDao().referencedMemoryAtomIds(it) }.toSet()
        val locked = catalog.flatMap { db.memoryGalaxyDao().getMembershipsForGalaxy(it.id) }
            .filter { it.locked }.mapTo(hashSetOf()) { it.atomId }
        val unavailableIds = relationBlocked + referenced + locked
        val sourceOwners = mutableMapOf<String, Boolean>()
        suspend fun ownsSources(id: String): Boolean {
            val sources = edges[id].orEmpty()
            if (sources.isEmpty()) return false
            for ((kind, ref) in sources) {
                val window = reviewChatReference(ref)?.first ?: return false
                if (kind != AtomicMemoryRepository.CHAT_SOURCE || window in windows) return false
                val owns = sourceOwners[window] ?: (archive.atomHeader(Uuid.parse(window))?.assistantId == actor)
                    .also { sourceOwners[window] = it }
                if (!owns) return false
            }
            return true
        }
        val rowsById = linkedMapOf<String, MemoryAtom>()
        val authorized = linkedMapOf<String, Set<String>>()
        val proofs = linkedMapOf<String, String>()
        val claims = linkedMapOf<String, ReviewClaimAttribution>()
        val keepProofs = linkedMapOf<String,String>()
        for ((finished, candidates) in candidatesByReport) {
            val report = finished.report
            val visible = candidates.mapNotNull { id ->
                val row = live[id] ?: return@mapNotNull null
                if (id in unavailableIds || !ownsSources(id) || row.sourceKind != AtomicMemoryRepository.CHAT_SOURCE)
                    return@mapNotNull null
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
            val currentClaims = mutableMapOf<String, ReviewClaimAttribution>()
            val originals = finished.session.liveSources(visible, edges, claimAuthors = currentClaims)
            val accepted = visible.filter { originals[it.id] == report.originalStamps[it.id] && it.id in originals &&
                it.id in currentClaims }
            accepted.forEach { row -> claims[row.id] = currentClaims.getValue(row.id) }
            authorized[report.source] = accepted.mapTo(linkedSetOf()) { it.id }
            accepted.forEach { row ->
                rowsById[row.id] = row
                proofs["${report.source}/${row.id}"] = memberProof(report, row.id, originals.getValue(row.id))
                keepProofs["${report.source}/${row.id}"] = keepProof(report,row.id,originals.getValue(row.id))
            }
        }
        // Require every current membership to be represented by a verified
        // completed report for that atom; the selected pair cannot acquire
        // authority over another unselected galaxy.
        val sourcesFor = rowsById.keys.associateWith { id ->
            authorized.filterValues { id in it }.keys.toSet()
        }
        val eligible = rowsById.values.filter { row ->
            membership[row.id].orEmpty().let { it.isNotEmpty() && sourcesFor.getValue(row.id).containsAll(it) }
        }
        val retained = db.daddyHomeDao().crossGalaxyRetainedKeys(library, actor.toString()).toSet()
        val memberKeys = eligible.associate { row ->
            val material = sourcesFor.getValue(row.id).sorted().map { proofs.getValue("$it/${row.id}") }
            row.id to atomDigest("retain/$actor/$library/${row.id}/" + material.joinToString("/"))
        }
        val remaining = eligible
        val retainedSeen = mutableSetOf<String>()
        val retainedMembers = mutableSetOf<String>()
        fun keepKey(pair: List<MemoryAtom>): String = crossPairKeepKey(pair.map { it.id }) { id ->
            sourcesFor.getValue(id).sorted().map { keepProofs.getValue("$it/$id") }
        }
        val legacy = db.daddyHomeDao().crossGalaxyLegacyRetainedGroups(library,actor.toString()).toSet()
        fun allowed(a: MemoryAtom, b: MemoryAtom): Boolean {
            val pair = listOf(a,b)
            val key = keepKey(pair)
            val ids = pair.map { it.id }.sorted()
            val oldMemberKeys = ids.map { memberKeys.getValue(it) }
            val legacyMatch = oldMemberKeys.all(retained::contains) && legacy.isNotEmpty() && run {
                val sources = ids.flatMap { sourcesFor.getValue(it) }.distinct()
                val material = sources.flatMap { src -> ids.mapNotNull { proofs["$src/$it"] } }.sorted()
                listOf(actor.toString(), "theme/$actor").any {
                    atomDigest(listOf(it,library,ids.joinToString(","),material.joinToString(",")).joinToString("/")) in legacy
                }
            }
            if (key in retained || legacyMatch) { retainedSeen += key; retainedMembers += ids; return false }
            return true
        }
        val duplicates = executableCrossPairs(remaining, sourcesFor, claims, allowPair = ::allowed)
        val complementary = complementaryCrossPairs(remaining, sourcesFor, claims,
            duplicates.flatten().mapTo(hashSetOf()) { it.id }, 8 - duplicates.size, ::allowed)
        val hints = complementaryCrossPairs(remaining,sourcesFor,claims,(duplicates + complementary).flatten().mapTo(hashSetOf()) { it.id },
            8 - duplicates.size - complementary.size,::allowed,hintsOnly=true)
        val groups = (duplicates.map { Triple(it,false,false) } + complementary.map { Triple(it,true,false) } +
            hints.map { Triple(it,false,true) }).map { (pair, thematic, hint) ->
            val members = pair.mapTo(linkedSetOf()) { it.id }
            val sources = members.flatMap { sourcesFor.getValue(it) }.toSortedSet()
            val material = sources.flatMap { source -> members.mapNotNull { proofs["$source/$it"] } }.sorted()
            CrossGalaxyDecisionGroup(atomDigest(listOf(if (hint) "hint/$actor" else if (thematic) "theme/$actor" else actor.toString(), library,
                members.sorted().joinToString(","), material.joinToString(",")).joinToString("/")),
                sources, sources.map { id -> open.first { it.id == id }.name }.joinToString(" × "), members,
                setOf(keepKey(pair)), complementary = thematic, hintOnly = hint)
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
        CrossGalaxyDecisionPlan(groups, reports.size, remaining.size, groups.size, groups.size,
            basis, unavailableReports = unavailable, memberProofs = proofs,
            excludedAtoms = ids.size - eligible.size, retainedAtoms = retainedMembers.size, retainedPairs = retainedSeen.size,
            incompleteGalaxies = incomplete)
    }

    // A new review run alone is not new evidence. Refuse only this *pair* while
    // its actual originals, permissions, contents and memberships remain unchanged.
    private fun keepProof(p: ReviewProgress, id: String, original: String) =
        atomDigest(listOf(p.source,id,p.versions[id],p.stamps[id],original).joinToString("/"))

    private fun memberProof(report: ReviewProgress, id: String, original: String) =
        atomDigest(report.run + "/" + report.generation + "/" + report.versions[id] + "/" +
            report.stamps[id] + "/" + original)

    /** Only groups actually displayed can be checked. Independent unchanged
     * groups survive unrelated changes; selected changed groups never do. */
    suspend fun verify(plan: CrossGalaxyDecisionPlan, selectedGroupIds: Set<String>): CrossGalaxyDecisionSelection? =
        withContext(Dispatchers.IO) { GalaxyReviews.lock.withLock {
            db.withTransaction { verifyLocked(plan, selectedGroupIds) }
        } }

    /** Caller owns review lock then Room transaction. No scan or new candidate
     * discovery here; returns only current proven rows for selected groups. */
    suspend fun verifyLocked(plan: CrossGalaxyDecisionPlan, selectedGroupIds: Set<String>): CrossGalaxyDecisionSelection? {
        if (!plan.valid || plan.basis.isBlank() || selectedGroupIds.isEmpty() ||
            !plan.groups.map { it.id }.containsAll(selectedGroupIds)) return null
        val requested = plan.groups.filter { it.id in selectedGroupIds }
        val ids = requested.flatMapTo(linkedSetOf()) { it.memberIds }
        if (requested.size > 8 || ids.size != requested.size * 2) return null
        scopedChecks++
        val prefs = store.awaitLoaded()
        val owner = prefs.getAssistantById(actor)?.takeIf {
            it.memoryId == library && it.enableMemory && it.atomizationModelEnabled && !it.isSecretary
        } ?: return null
        val windows = prefs.assistants.filter { it.memoryId == library }.flatMap {
            archive.observeBranchMetadata(it.id).first().mapNotNull { branch -> branch.join?.archiveId?.toString() }
        }.toSet()
        val guard = RecallIntent("", windows)
        val members = db.memoryGalaxyDao().getMembershipsForAtoms(ids.toList()).groupBy { it.atomId }
        val homes = members.values.flatten().map { it.galaxyId }.distinct().associateWith { db.memoryGalaxyDao().getGalaxy(it) }
        val scopes = atoms.recallScopes(library, ids)
        val edges = atoms.ledgerSourceEdges(library, ids)
        val incoming = atoms.incomingRelationIds(library, ids)
        val referenced = db.objectReferenceDao().referencedMemoryAtomIds(ids.toList()).toSet()
        val sourceOwners = mutableMapOf<String, Boolean>()
        val live = atoms.visibleAtomsById(library, ids).filter { row ->
            val membership = members[row.id].orEmpty()
            row.memoryId == library && row.id !in scopes && row.id !in incoming && row.id !in referenced &&
                row.state == MemoryAtomState.ACTIVE && !row.pinned && row.relations.isEmpty() &&
                row.reviewable() && !guard.personal(row) && !guard.maintenanceRestricted(row) &&
                row.sourceKind == AtomicMemoryRepository.CHAT_SOURCE && membership.isNotEmpty() &&
                membership.all { member -> !member.locked && homes[member.galaxyId]?.let {
                    it.memoryId == library && it.status == "ACTIVE" && it.lockLevel != "FIXED" && !guard.sensitive(it.name)
                } == true } && row.sourceRef?.let { (AtomicMemoryRepository.CHAT_SOURCE to it) in edges[row.id].orEmpty() } == true &&
                edges[row.id].orEmpty().all { (kind, ref) ->
                    val window = reviewChatReference(ref)?.first
                    kind == AtomicMemoryRepository.CHAT_SOURCE && window != null && window !in windows &&
                        (sourceOwners[window] ?: (archive.atomHeader(Uuid.parse(window))?.assistantId == actor)
                            .also { sourceOwners[window] = it })
                }
        }.associateBy { it.id }
        val sources = requested.flatMapTo(linkedSetOf()) { it.galaxyIds }
        val proofs = mutableMapOf<String, String>()
        val keepProofs = mutableMapOf<String,String>()
        val claims = mutableMapOf<String, ReviewClaimAttribution>()
        val currentEvidence = mutableMapOf<String,String>()
        for (source in sources) {
            val session = GalaxyReviews(app, actor, library, source)
            val report = try { session.read() }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { null }
            if (report == null || report.source != source || !report.isCompletedScopedDecisionInput()) continue
            val pending = report.notes.flatMapTo(hashSetOf()) { it.allIds }
            val rows = live.values.filter { row ->
                val id = row.id
                val membership = members[id].orEmpty().map { it.galaxyId }
                source in membership && id in report.verified && id !in pending &&
                    id in report.originalStamps && report.retainedReasons[id] in setOf("independent", "no_change", "different_subject") &&
                    report.ownsReviewMember(id, membership) && row.updatedAt == report.versions[id] &&
                    report.stamps[id] == reviewIdentity(row, source, membership, edges[id].orEmpty()).stamp
            }
            val authors = mutableMapOf<String, ReviewClaimAttribution>()
            val originals = session.liveSources(rows, edges, claimAuthors = authors, recoveredEvidence = currentEvidence)
            rows.forEach { row ->
                val original = originals[row.id] ?: return@forEach
                val claim = authors[row.id] ?: return@forEach
                if (original != report.originalStamps[row.id]) return@forEach
                val key = "$source/${row.id}"
                val proof = memberProof(report, row.id, original)
                if (proof == plan.memberProofs[key]) {
                    proofs[key] = proof; claims[row.id] = claim; keepProofs[key] = keepProof(report,row.id,original)
                }
            }
        }
        val retained = db.daddyHomeDao().crossGalaxyRetainedKeysByIds(library, actor.toString(), requested.flatMap { it.retentionKeys }.distinct()).toSet()
        val accepted = requested.filter { group ->
            val rows = group.memberIds.mapNotNull(live::get)
            if (rows.size != 2) return@filter false
            if (group.hintOnly) {
                if (group.complementary || !relatedCrossHint(rows[0],rows[1],claims)) return@filter false
            } else if (group.complementary) {
                if (crossThemeText(rows[0], rows[1], claims) == null) return@filter false
            } else if (!verifiedCrossGalaxyFact(rows[0], rows[1], claims)) return@filter false
            val memberHomes = rows.associate { it.id to members[it.id].orEmpty().map { m -> m.galaxyId }.toSet() }
            if (memberHomes.values.flatten().toSet() != group.galaxyIds ||
                memberHomes.getValue(rows[0].id).any(memberHomes.getValue(rows[1].id)::contains)) return@filter false
            if (rows.any { row -> memberHomes.getValue(row.id).any { "$it/${row.id}" !in keepProofs } }) return@filter false
            val keys = setOf(crossPairKeepKey(rows.map { it.id }) { id ->
                memberHomes.getValue(id).sorted().map { keepProofs.getValue("$it/$id") }
            })
            val material = group.galaxyIds.flatMap { source -> rows.mapNotNull { proofs["$source/${it.id}"] } }.sorted()
            keys == group.retentionKeys && keys.none(retained::contains) &&
                group.id == atomDigest(listOf(if (group.hintOnly) "hint/$actor" else if (group.complementary) "theme/$actor" else actor.toString(), library,
                    group.memberIds.sorted().joinToString(","), material.joinToString(",")).joinToString("/"))
        }
        if (accepted.isEmpty() || store.awaitLoaded() != prefs) return null
        val acceptedIds = accepted.flatMapTo(linkedSetOf()) { it.memberIds }
        val acceptedHomes = accepted.flatMapTo(linkedSetOf()) { it.galaxyIds }
        return CrossGalaxyDecisionSelection(acceptedIds, acceptedHomes, plan.basis, accepted,
            proofs.filterKeys { it.substringBefore('/') in acceptedHomes && it.substringAfter('/') in acceptedIds },
            live.filterKeys(acceptedIds::contains).mapValues { (id,row) -> currentEvidence[id]?.let { row.copy(sourceExcerpt = it) } ?: row })
    }
}

private fun crossPairKeepKey(ids: Collection<String>, sourceProofs: (String) -> List<String>): String =
    "pair-v2/" + atomDigest(ids.sorted().joinToString("|") { id -> id + "/" + sourceProofs(id).joinToString(",") })
