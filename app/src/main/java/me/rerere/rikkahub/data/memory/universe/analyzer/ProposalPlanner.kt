package me.rerere.rikkahub.data.memory.universe.analyzer

import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import java.security.MessageDigest
import kotlin.math.max

data class ProposalPlanningResult(
    val proposals: List<AnalyzerProposal>,
    val nebulae: List<AnalyzerNebula>,
    val observations: List<PreviousProposalSnapshot>,
)

object ProposalPlanner {
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val USER_ACTOR_ID = "user:self"

    fun plan(
        input: UniverseAnalysisInput,
        graph: AffinityGraph,
        clusters: List<DetectedCluster>,
        previousProposals: List<PreviousProposalSnapshot>,
        recentChanges: List<RecentStructureChange>,
        policy: MemoryUniversePolicy,
        now: Long,
    ): ProposalPlanningResult {
        val activeGalaxies = input.galaxies.filter { it.status == "ACTIVE" }.sortedBy { it.id }
        val activeIds = activeGalaxies.mapTo(linkedSetOf()) { it.id }
        val galaxyById = activeGalaxies.associateBy { it.id }
        val activeMemberships = input.memberships.filter { it.galaxyId in activeIds }
        val membersByGalaxy =
            activeMemberships.groupBy { it.galaxyId }
                .mapValues { (_, values) -> values.mapTo(linkedSetOf()) { it.atomId } }
        val galaxiesByAtom =
            activeMemberships.groupBy { it.atomId }
                .mapValues { (_, values) -> values.mapTo(linkedSetOf()) { it.galaxyId } }
        val atomById = input.atoms.associateBy { it.id }
        val proposals = mutableListOf<AnalyzerProposal>()
        val nebulae = mutableListOf<AnalyzerNebula>()
        val observations = mutableListOf<PreviousProposalSnapshot>()

        clusters.sortedBy { it.label }.forEach { cluster ->
            val memberIds = cluster.atomIds.filter { atomById[it]?.state != MemoryAtomState.TOMBSTONED }.sorted()
            val substantive = memberIds.filter { atomById.getValue(it).isSubstantive() }.toSet()
            if (substantive.isEmpty()) return@forEach
            val metrics = clusterMetrics(substantive, input, graph, membersByGalaxy)
            val identity = identity(
                UniverseProposalKind.BIRTH,
                substantive,
                sourceIds = emptyList(),
                targetId = null,
            )
            val persistence = persistence(identity, previousProposals, now)
            val involvedGalaxies =
                memberIds.flatMapTo(linkedSetOf()) { galaxiesByAtom[it].orEmpty() }
            val driftingCount = memberIds.count { galaxiesByAtom[it].isNullOrEmpty() }
            val structurallyNew =
                driftingCount * 2 >= memberIds.size || involvedGalaxies.size >= 2
            val meetsBirth =
                birthMetricsPass(metrics, policy) &&
                    persistence.runs >= policy.analyzer.birth.persistenceRuns &&
                    persistence.observedSpanDays >= policy.analyzer.birth.minSpanDays &&
                    structurallyNew
            val payload =
                UniverseProposalPayload(
                    atomIds = memberIds,
                    expectedRevisions =
                    involvedGalaxies.associateWith { galaxyById.getValue(it).revision }.toSortedMap(),
                )
            val basis =
                UniverseProposalBasis(
                    memberIds = substantive.sorted(),
                    substantiveSize = metrics.substantiveSize,
                    cohesion = metrics.cohesion,
                    distinctDays = metrics.distinctDays,
                    distinctSources = metrics.distinctSources,
                    spanDays = metrics.spanDays,
                    observedSpanDays = persistence.observedSpanDays,
                    maxOverlap = metrics.maxOverlap,
                    runsObserved = persistence.runs,
                    facts =
                    mapOf(
                        "drifting_members" to driftingCount.toString(),
                        "active_galaxies_touched" to involvedGalaxies.size.toString(),
                    ),
                )
            val candidate =
                proposal(
                    kind = UniverseProposalKind.BIRTH,
                    score = metrics.cohesion,
                    persistence = persistence,
                    payload = payload,
                    basis = basis,
                    memberIds = substantive,
                )
            val blocked =
                involvedGalaxies.any { heldOrFixed(galaxyById.getValue(it), now) } ||
                    rejected(candidate, substantive, previousProposals, policy, now)
            val birthStaticReady =
                birthMetricsPass(metrics, policy) && structurallyNew
            if (birthStaticReady && !blocked) {
                observations += observation(candidate)
            }
            if (meetsBirth && !blocked) {
                proposals += candidate
            } else {
                nebulae +=
                    AnalyzerNebula(
                        clusterLabel = cluster.label,
                        memberIds = memberIds,
                        fingerprint = candidate.fingerprint,
                        runsObserved = persistence.runs,
                        firstSeenAt = persistence.firstSeenAt,
                        lastSeenAt = now,
                        metrics = metrics,
                        reason =
                        when {
                            blocked -> "suppressed"
                            !structurallyNew -> "already_organized"
                            metrics.substantiveSize < policy.analyzer.birth.minSubstantiveSize -> "too_small"
                            metrics.cohesion < policy.analyzer.birth.minCohesion -> "low_cohesion"
                            metrics.distinctDays < policy.analyzer.birth.minDistinctDays -> "too_few_days"
                            metrics.distinctSources < policy.analyzer.birth.minDistinctSources -> "too_few_sources"
                            metrics.spanDays < policy.analyzer.birth.minSpanDays -> "short_atom_span"
                            metrics.maxOverlap > policy.analyzer.birth.maxOverlap -> "overlaps_active_galaxy"
                            persistence.runs < policy.analyzer.birth.persistenceRuns -> "persistence_runs"
                            persistence.observedSpanDays < policy.analyzer.birth.minSpanDays -> "persistence_span"
                            else -> "not_ready"
                        },
                    )
            }
        }

        proposals += planCapture(
            input = input,
            graph = graph,
            previous = previousProposals,
            changes = recentChanges,
            policy = policy,
            now = now,
            galaxies = activeGalaxies,
            membersByGalaxy = membersByGalaxy,
            galaxiesByAtom = galaxiesByAtom,
        )
        proposals += planMerge(
            graph = graph,
            previous = previousProposals,
            changes = recentChanges,
            policy = policy,
            now = now,
            galaxies = activeGalaxies,
            membersByGalaxy = membersByGalaxy,
            observations = observations,
        )
        proposals += planSplit(
            input = input,
            graph = graph,
            previous = previousProposals,
            changes = recentChanges,
            policy = policy,
            now = now,
            galaxies = activeGalaxies,
            membersByGalaxy = membersByGalaxy,
            observations = observations,
        )
        proposals += planArchive(
            input = input,
            previous = previousProposals,
            policy = policy,
            now = now,
            galaxies = activeGalaxies,
            membersByGalaxy = membersByGalaxy,
        )
        proposals += planFollowAtomId(
            input = input,
            previous = previousProposals,
            policy = policy,
            now = now,
            galaxies = activeGalaxies,
            membersByGalaxy = membersByGalaxy,
        )

        return ProposalPlanningResult(
            proposals =
            proposals.distinctBy { it.kind to it.fingerprint }
                .sortedWith(compareBy<AnalyzerProposal>({ it.kind.name }, { it.fingerprint })),
            nebulae =
            nebulae.distinctBy { it.fingerprint }
                .sortedWith(compareBy<AnalyzerNebula>({ it.clusterLabel }, { it.fingerprint })),
            observations =
            observations.distinctBy { it.kind to it.fingerprint }
                .sortedWith(compareBy<PreviousProposalSnapshot>({ it.kind.name }, { it.fingerprint })),
        )
    }

    private fun planCapture(
        input: UniverseAnalysisInput,
        graph: AffinityGraph,
        previous: List<PreviousProposalSnapshot>,
        changes: List<RecentStructureChange>,
        policy: MemoryUniversePolicy,
        now: Long,
        galaxies: List<GalaxyAnalysisSnapshot>,
        membersByGalaxy: Map<String, Set<String>>,
        galaxiesByAtom: Map<String, Set<String>>,
    ): List<AnalyzerProposal> {
        val result = mutableListOf<AnalyzerProposal>()
        input.atoms.asSequence()
            .filter { it.state != MemoryAtomState.TOMBSTONED && galaxiesByAtom[it.id].isNullOrEmpty() }
            .sortedBy { it.id }
            .forEach { atom ->
                val ranked =
                    galaxies.mapNotNull { galaxy ->
                        if (heldOrFixed(galaxy, now)) return@mapNotNull null
                        val affinity = affinityToMembers(atom.id, membersByGalaxy[galaxy.id].orEmpty(), graph)
                        galaxy to affinity
                    }.sortedWith(
                        compareByDescending<Pair<GalaxyAnalysisSnapshot, Double>> { it.second }.thenBy { it.first.id }
                    )
                val best = ranked.firstOrNull() ?: return@forEach
                val second = ranked.getOrNull(1)?.second ?: 0.0
                val ratio = if (second <= 0.0) Double.POSITIVE_INFINITY else best.second / second
                if (best.second < policy.analyzer.capture.minAffinity || ratio < policy.analyzer.capture.ratio) {
                    return@forEach
                }
                val manuallyRemoved =
                    changes.any {
                        it.kind == "UNASSIGN" &&
                            it.actorKind in setOf("USER", "AIRE") &&
                            best.first.id in it.galaxyIds &&
                            atom.id in it.memberIds
                    }
                if (manuallyRemoved) return@forEach

                val memberIds = setOf(atom.id)
                val persistence =
                    persistence(
                        identity(
                            UniverseProposalKind.CAPTURE,
                            memberIds,
                            sourceIds = emptyList(),
                            targetId = best.first.id,
                        ),
                        previous,
                        now,
                    )
                val payload =
                    UniverseProposalPayload(
                        targetId = best.first.id,
                        atomIds = listOf(atom.id),
                        expectedRevisions = mapOf(best.first.id to best.first.revision),
                    )
                val basis =
                    UniverseProposalBasis(
                        memberIds = listOf(atom.id),
                        affinity = best.second,
                        affinityRatio = ratio,
                        runsObserved = persistence.runs,
                    )
                val candidate =
                    proposal(
                        UniverseProposalKind.CAPTURE,
                        best.second,
                        persistence,
                        payload,
                        basis,
                        memberIds,
                    )
                if (!rejected(candidate, memberIds, previous, policy, now)) result += candidate
            }
        return result
    }

    private fun planMerge(
        graph: AffinityGraph,
        previous: List<PreviousProposalSnapshot>,
        changes: List<RecentStructureChange>,
        policy: MemoryUniversePolicy,
        now: Long,
        galaxies: List<GalaxyAnalysisSnapshot>,
        membersByGalaxy: Map<String, Set<String>>,
        observations: MutableList<PreviousProposalSnapshot>,
    ): List<AnalyzerProposal> {
        val result = mutableListOf<AnalyzerProposal>()
        for (leftIndex in galaxies.indices) {
            for (rightIndex in leftIndex + 1 until galaxies.size) {
                val left = galaxies[leftIndex]
                val right = galaxies[rightIndex]
                if (heldOrFixed(left, now) || heldOrFixed(right, now)) continue
                val leftMembers = membersByGalaxy[left.id].orEmpty()
                val rightMembers = membersByGalaxy[right.id].orEmpty()
                if (leftMembers.isEmpty() || rightMembers.isEmpty()) continue
                val overlap = jaccard(leftMembers, rightMembers)
                val cross = crossAffinity(leftMembers, rightMembers, graph)
                if (overlap < policy.analyzer.merge.minOverlap && cross < policy.analyzer.merge.minCross) continue
                val union = leftMembers + rightMembers
                val mergeFloor = policy.analyzer.split.maxCohesion + policy.analyzer.hysteresisCohesionGap
                if (cohesion(union, graph) < mergeFloor) continue

                val target =
                    listOf(left to leftMembers.size, right to rightMembers.size)
                        .sortedWith(
                            compareByDescending<Pair<GalaxyAnalysisSnapshot, Int>> { it.second }.thenBy { it.first.id }
                        )
                        .first().first
                val source = if (target.id == left.id) right else left
                val persistence =
                    persistence(
                        identity(
                            UniverseProposalKind.MERGE,
                            union,
                            sourceIds = listOf(source.id),
                            targetId = target.id,
                        ),
                        previous,
                        now,
                    )
                val mergeObservation =
                    proposal(
                        UniverseProposalKind.MERGE,
                        max(overlap, cross),
                        persistence,
                        UniverseProposalPayload(
                            sourceIds = listOf(source.id),
                            targetId = target.id,
                            atomIds = union.sorted(),
                            expectedRevisions =
                            mapOf(source.id to source.revision, target.id to target.revision).toSortedMap(),
                        ),
                        UniverseProposalBasis(
                            memberIds = union.sorted(),
                            cohesion = cohesion(union, graph),
                            overlap = overlap,
                            crossAffinity = cross,
                            runsObserved = persistence.runs,
                        ),
                        union,
                    )
                observations += observation(mergeObservation)
                if (persistence.runs < policy.analyzer.merge.persistenceRuns) continue

                val reversedSplit =
                    changes.filter { it.kind == "SPLIT" || it.kind == "SPIN_OFF" }
                        .filter { source.id in it.galaxyIds && target.id in it.galaxyIds }
                        .maxByOrNull { it.occurredAt }
                if (reversedSplit != null) {
                    if (jaccard(union, reversedSplit.memberIds) >= 0.7) continue
                    if (persistence.runs < policy.analyzer.merge.persistenceRuns * 2) continue
                }

                val payload =
                    UniverseProposalPayload(
                        sourceIds = listOf(source.id),
                        targetId = target.id,
                        atomIds = union.sorted(),
                        expectedRevisions =
                        mapOf(source.id to source.revision, target.id to target.revision).toSortedMap(),
                    )
                val basis =
                    UniverseProposalBasis(
                        memberIds = union.sorted(),
                        cohesion = cohesion(union, graph),
                        overlap = overlap,
                        crossAffinity = cross,
                        runsObserved = persistence.runs,
                    )
                val candidate =
                    proposal(
                        UniverseProposalKind.MERGE,
                        max(overlap, cross),
                        persistence,
                        payload,
                        basis,
                        union,
                    )
                if (!rejected(candidate, union, previous, policy, now)) result += candidate
            }
        }
        return result
    }

    private fun planSplit(
        input: UniverseAnalysisInput,
        graph: AffinityGraph,
        previous: List<PreviousProposalSnapshot>,
        changes: List<RecentStructureChange>,
        policy: MemoryUniversePolicy,
        now: Long,
        galaxies: List<GalaxyAnalysisSnapshot>,
        membersByGalaxy: Map<String, Set<String>>,
        observations: MutableList<PreviousProposalSnapshot>,
    ): List<AnalyzerProposal> {
        val result = mutableListOf<AnalyzerProposal>()
        galaxies.forEach { galaxy ->
            if (heldOrFixed(galaxy, now)) return@forEach
            val members = membersByGalaxy[galaxy.id].orEmpty()
            if (members.size < policy.analyzer.split.minSize) return@forEach
            val currentCohesion = cohesion(members, graph)
            if (currentCohesion > policy.analyzer.split.maxCohesion) return@forEach

            val subgraph = induced(graph, members)
            val detected = ClusterDetector.detect(subgraph, params = policy.analyzer)
            if (detected.clusters.size < 2) return@forEach
            val activeMap = mapOf(galaxy.id to members)
            val validGroups =
                detected.clusters.mapNotNull { cluster ->
                    val substantive =
                        cluster.atomIds.filterTo(linkedSetOf()) { id ->
                            input.atoms.firstOrNull { it.id == id }?.isSubstantive() == true
                        }
                    val metrics = clusterMetrics(substantive, input, subgraph, activeMap)
                    if (birthMetricsPass(metrics, policy)) cluster.atomIds.sorted() else null
                }
            if (validGroups.size < 2 || validGroups.flatten().toSet() != members.intersect(graph.atomIds.toSet())) {
                return@forEach
            }

            val persistence =
                persistence(
                    identity(
                        UniverseProposalKind.SPLIT,
                        members,
                        sourceIds = listOf(galaxy.id),
                        targetId = null,
                        groups = validGroups,
                    ),
                    previous,
                    now,
                )
            val observationGroups =
                validGroups.sortedWith(
                    compareByDescending<List<String>> { it.size }
                        .thenBy { it.firstOrNull().orEmpty() }
                ).mapIndexed { index, atomIds ->
                    ProposalGroup("子星系 " + (index + 1), atomIds)
                }
            val splitObservation =
                proposal(
                    UniverseProposalKind.SPLIT,
                    1.0 - currentCohesion.coerceIn(0.0, 1.0),
                    persistence,
                    UniverseProposalPayload(
                        sourceIds = listOf(galaxy.id),
                        groups = observationGroups,
                        retireSource = true,
                        expectedRevisions = mapOf(galaxy.id to galaxy.revision),
                    ),
                    UniverseProposalBasis(
                        memberIds = members.sorted(),
                        cohesion = currentCohesion,
                        runsObserved = persistence.runs,
                        observedSpanDays = persistence.observedSpanDays,
                        facts = mapOf("subcluster_count" to observationGroups.size.toString()),
                    ),
                    members,
                )
            observations += observation(splitObservation)
            if (persistence.runs < policy.analyzer.birth.persistenceRuns ||
                persistence.observedSpanDays < policy.analyzer.birth.minSpanDays
            ) {
                return@forEach
            }

            val reversedMerge =
                changes.filter { it.kind == "MERGE" }
                    .filter { galaxy.id in it.galaxyIds }
                    .maxByOrNull { it.occurredAt }
            if (reversedMerge != null) {
                if (jaccard(members, reversedMerge.memberIds) >= 0.7) return@forEach
                if (persistence.runs < policy.analyzer.birth.persistenceRuns * 2) return@forEach
            }

            val groups =
                validGroups.sortedWith(
                    compareByDescending<List<String>> { it.size }.thenBy { it.firstOrNull().orEmpty() }
                )
                    .mapIndexed { index, atomIds -> ProposalGroup("子星系 " + (index + 1), atomIds) }
            val payload =
                UniverseProposalPayload(
                    sourceIds = listOf(galaxy.id),
                    groups = groups,
                    retireSource = true,
                    expectedRevisions = mapOf(galaxy.id to galaxy.revision),
                )
            val basis =
                UniverseProposalBasis(
                    memberIds = members.sorted(),
                    cohesion = currentCohesion,
                    runsObserved = persistence.runs,
                    observedSpanDays = persistence.observedSpanDays,
                    facts = mapOf("subcluster_count" to groups.size.toString()),
                )
            val candidate =
                proposal(
                    UniverseProposalKind.SPLIT,
                    1.0 - currentCohesion.coerceIn(0.0, 1.0),
                    persistence,
                    payload,
                    basis,
                    members,
                )
            if (!rejected(candidate, members, previous, policy, now)) result += candidate
        }
        return result
    }

    private fun planArchive(
        input: UniverseAnalysisInput,
        previous: List<PreviousProposalSnapshot>,
        policy: MemoryUniversePolicy,
        now: Long,
        galaxies: List<GalaxyAnalysisSnapshot>,
        membersByGalaxy: Map<String, Set<String>>,
    ): List<AnalyzerProposal> {
        val atoms = input.atoms.associateBy { it.id }
        return galaxies.mapNotNull { galaxy ->
            if (heldOrFixed(galaxy, now)) return@mapNotNull null
            val members = membersByGalaxy[galaxy.id].orEmpty()
            if (members.isEmpty() || members.any { atoms[it]?.state != MemoryAtomState.TOMBSTONED }) {
                return@mapNotNull null
            }
            val persistence =
                persistence(
                    identity(
                        UniverseProposalKind.ARCHIVE,
                        members,
                        sourceIds = listOf(galaxy.id),
                        targetId = null,
                    ),
                    previous,
                    now,
                )
            val payload =
                UniverseProposalPayload(
                    sourceIds = listOf(galaxy.id),
                    atomIds = members.sorted(),
                    expectedRevisions = mapOf(galaxy.id to galaxy.revision),
                )
            val basis =
                UniverseProposalBasis(
                    memberIds = members.sorted(),
                    runsObserved = persistence.runs,
                    facts = mapOf("all_members_tombstoned" to "true"),
                )
            val candidate =
                proposal(
                    UniverseProposalKind.ARCHIVE,
                    1.0,
                    persistence,
                    payload,
                    basis,
                    members,
                )
            candidate.takeUnless { rejected(it, members, previous, policy, now) }
        }
    }

    private fun planFollowAtomId(
        input: UniverseAnalysisInput,
        previous: List<PreviousProposalSnapshot>,
        policy: MemoryUniversePolicy,
        now: Long,
        galaxies: List<GalaxyAnalysisSnapshot>,
        membersByGalaxy: Map<String, Set<String>>,
    ): List<AnalyzerProposal> {
        val galaxyById = galaxies.associateBy { it.id }
        val activeIds = galaxyById.keys
        val membershipsByAtom =
            membersByGalaxy.entries.flatMap { (galaxyId, atomIds) -> atomIds.map { it to galaxyId } }
                .groupBy({ it.first }, { it.second })
        val oldAtoms =
            input.atoms.filter {
                it.state == MemoryAtomState.TOMBSTONED &&
                    it.id.startsWith("md_") &&
                    it.sourceKind == "MARKDOWN" &&
                    !it.sourceRef.isNullOrBlank()
            }.sortedBy { it.id }
        val newByPath =
            input.atoms.filter {
                it.state != MemoryAtomState.TOMBSTONED &&
                    it.id.startsWith("md_") &&
                    it.sourceKind == "MARKDOWN" &&
                    !it.sourceRef.isNullOrBlank()
            }.groupBy { it.sourceRef }
        val usedNew = hashSetOf<String>()
        val result = mutableListOf<AnalyzerProposal>()

        oldAtoms.forEach { old ->
            val oldGalaxyIds = membershipsByAtom[old.id].orEmpty().filter { it in activeIds }.sorted()
            if (oldGalaxyIds.isEmpty()) return@forEach
            if (oldGalaxyIds.any { heldOrFixed(galaxyById.getValue(it), now) }) return@forEach
            val best =
                newByPath[old.sourceRef].orEmpty()
                    .filter { it.id !in usedNew }
                    .map { it to textSimilarity(old.statement, it.statement) }
                    .sortedWith(compareByDescending<Pair<MemoryAtom, Double>> { it.second }.thenBy { it.first.id })
                    .firstOrNull() ?: return@forEach
            if (best.second < policy.analyzer.followAtomMinSimilarity) return@forEach
            val already = membershipsByAtom[best.first.id].orEmpty().toSet()
            if (oldGalaxyIds.all { it in already }) return@forEach
            usedNew += best.first.id

            val memberIds = setOf(old.id, best.first.id)
            val persistence =
                persistence(
                    identity(
                        UniverseProposalKind.FOLLOW_ATOM_ID,
                        memberIds,
                        sourceIds = oldGalaxyIds,
                        targetId = null,
                        oldAtomId = old.id,
                        newAtomId = best.first.id,
                    ),
                    previous,
                    now,
                )
            val payload =
                UniverseProposalPayload(
                    sourceIds = oldGalaxyIds,
                    oldAtomId = old.id,
                    newAtomId = best.first.id,
                    expectedRevisions = oldGalaxyIds.associateWith { galaxyById.getValue(it).revision }.toSortedMap(),
                )
            val basis =
                UniverseProposalBasis(
                    memberIds = memberIds.sorted(),
                    similarity = best.second,
                    runsObserved = persistence.runs,
                    facts = mapOf("markdown_path" to requireNotNull(old.sourceRef)),
                )
            val candidate =
                proposal(
                    UniverseProposalKind.FOLLOW_ATOM_ID,
                    best.second,
                    persistence,
                    payload,
                    basis,
                    memberIds,
                )
            if (!rejected(candidate, memberIds, previous, policy, now)) result += candidate
        }
        return result
    }

    internal fun clusterMetrics(
        memberIds: Set<String>,
        input: UniverseAnalysisInput,
        graph: AffinityGraph,
        membersByGalaxy: Map<String, Set<String>>,
    ): ClusterMetrics {
        val atoms = input.atoms.associateBy { it.id }
        val substantive = memberIds.mapNotNull(atoms::get).filter { it.isSubstantive() }
        val days =
            substantive.map { ((it.occurredAt ?: it.createdAt) / DAY_MS) }.toSet()
        val span =
            if (days.isEmpty()) {
                0
            } else {
                (days.maxOrNull()!! - days.minOrNull()!!).coerceAtMost(
                    Int.MAX_VALUE.toLong()
                ).toInt()
            }
        val sources =
            input.sources.asSequence()
                .filter {
                    it.atomId in memberIds &&
                        it.kind in setOf(SourceAffinityKind.CONVERSATION, SourceAffinityKind.MARKDOWN)
                }
                .map { it.kind to it.sourceId }
                .toSet()
        val overlap =
            membersByGalaxy.entries.map { (galaxyId, members) -> galaxyId to jaccard(memberIds, members) }
                .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
                .firstOrNull()
        return ClusterMetrics(
            substantiveSize = substantive.size,
            cohesion = cohesion(memberIds, graph),
            distinctDays = days.size,
            distinctSources = sources.size,
            spanDays = span,
            maxOverlap = overlap?.second ?: 0.0,
            maxOverlapGalaxyId = overlap?.first,
        )
    }

    internal fun cohesion(memberIds: Set<String>, graph: AffinityGraph): Double {
        if (memberIds.isEmpty()) return 0.0
        var internal = 0.0
        var external = 0.0
        undirectedEdges(graph).forEach { (pair, weight) ->
            val left = pair.first in memberIds
            val right = pair.second in memberIds
            when {
                left && right -> internal += weight
                left || right -> external += weight
            }
        }
        val total = internal + external
        return if (total <= 0.0) 0.0 else internal / total
    }

    internal fun crossAffinity(
        left: Set<String>,
        right: Set<String>,
        graph: AffinityGraph,
    ): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val smaller = if (left.size <= right.size) left else right
        val larger = if (smaller === left) right else left
        return smaller.sorted().sumOf { atomId ->
            graph.neighborsOf(atomId)
                .asSequence()
                .filter { it.atomId in larger }
                .maxOfOrNull { it.weight } ?: 0.0
        } / smaller.size
    }

    private fun affinityToMembers(atomId: String, members: Set<String>, graph: AffinityGraph): Double =
        graph.neighborsOf(atomId).filter { it.atomId in members }.sumOf { it.weight }

    private fun birthMetricsPass(metrics: ClusterMetrics, policy: MemoryUniversePolicy): Boolean {
        val p = policy.analyzer.birth
        return metrics.substantiveSize >= p.minSubstantiveSize &&
            metrics.cohesion >= p.minCohesion &&
            metrics.distinctDays >= p.minDistinctDays &&
            metrics.distinctSources >= p.minDistinctSources &&
            metrics.spanDays >= p.minSpanDays &&
            metrics.maxOverlap <= p.maxOverlap
    }

    private fun heldOrFixed(galaxy: GalaxyAnalysisSnapshot, now: Long): Boolean =
        galaxy.lockLevel == "FIXED" || (galaxy.manualHoldUntil?.let { it > now } == true)

    private data class ProposalIdentity(
        val kind: UniverseProposalKind,
        val memberIds: Set<String>,
        val sourceIds: List<String>,
        val targetId: String?,
        val oldAtomId: String?,
        val newAtomId: String?,
        val groups: List<List<String>>,
    )

    private data class Persistence(
        val runs: Int,
        val firstSeenAt: Long,
        val lastSeenAt: Long,
        val observedSpanDays: Int,
        val identity: ProposalIdentity,
    )

    private fun identity(
        kind: UniverseProposalKind,
        memberIds: Set<String>,
        sourceIds: List<String>,
        targetId: String?,
        oldAtomId: String? = null,
        newAtomId: String? = null,
        groups: List<List<String>> = emptyList(),
    ) =
        ProposalIdentity(
            kind = kind,
            memberIds = memberIds,
            sourceIds = sourceIds.distinct().sorted(),
            targetId = targetId,
            oldAtomId = oldAtomId,
            newAtomId = newAtomId,
            groups = groups.map { it.distinct().sorted() }.sortedBy { it.joinToString("\u001f") },
        )

    private fun persistence(
        identity: ProposalIdentity,
        previous: List<PreviousProposalSnapshot>,
        now: Long,
    ): Persistence {
        val match =
            previous.asSequence()
                .filter { it.kind == identity.kind && it.status in setOf("PENDING", "OBSERVING") }
                .filter { sameTargets(identity, it) }
                .map { it to jaccard(identity.memberIds, it.memberIds) }
                .filter { it.second >= 0.6 }
                .sortedWith(
                    compareByDescending<Pair<PreviousProposalSnapshot, Double>> { it.second }
                        .thenByDescending { it.first.lastSeenAt }
                        .thenBy { it.first.fingerprint }
                )
                .firstOrNull()?.first
        val first = match?.firstSeenAt ?: now
        val runs = (match?.runsObserved ?: 0) + 1
        val span = ((now - first).coerceAtLeast(0L) / DAY_MS).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return Persistence(runs, first, now, span, identity)
    }

    private fun proposal(
        kind: UniverseProposalKind,
        score: Double,
        persistence: Persistence,
        payload: UniverseProposalPayload,
        basis: UniverseProposalBasis,
        memberIds: Set<String>,
    ): AnalyzerProposal {
        val fingerprint = fingerprint(persistence.identity)
        return AnalyzerProposal(
            kind = kind,
            fingerprint = fingerprint,
            score = score,
            runsObserved = persistence.runs,
            firstSeenAt = persistence.firstSeenAt,
            lastSeenAt = persistence.lastSeenAt,
            payload = payload,
            basis = basis.copy(memberIds = memberIds.sorted(), runsObserved = persistence.runs),
        )
    }

    private fun observation(candidate: AnalyzerProposal): PreviousProposalSnapshot =
        PreviousProposalSnapshot(
            kind = candidate.kind,
            fingerprint = candidate.fingerprint,
            status = "OBSERVING",
            memberIds = candidate.basis.memberIds.toSet(),
            sourceIds = candidate.payload.sourceIds,
            targetId = candidate.payload.targetId,
            oldAtomId = candidate.payload.oldAtomId,
            newAtomId = candidate.payload.newAtomId,
            runsObserved = candidate.runsObserved,
            firstSeenAt = candidate.firstSeenAt,
            lastSeenAt = candidate.lastSeenAt,
        )

    private fun rejected(
        candidate: AnalyzerProposal,
        memberIds: Set<String>,
        previous: List<PreviousProposalSnapshot>,
        policy: MemoryUniversePolicy,
        now: Long,
    ): Boolean {
        val identity =
            identity(
                kind = candidate.kind,
                memberIds = memberIds,
                sourceIds = candidate.payload.sourceIds,
                targetId = candidate.payload.targetId,
                oldAtomId = candidate.payload.oldAtomId,
                newAtomId = candidate.payload.newAtomId,
                groups = candidate.payload.groups.map { it.atomIds },
            )
        return previous.asSequence()
            .filter { it.kind == candidate.kind && it.status == "REJECTED" && sameTargets(identity, it) }
            .any { rejected ->
                if (rejected.decidedByActorId == USER_ACTOR_ID) {
                    rejected.fingerprint == candidate.fingerprint || jaccard(memberIds, rejected.memberIds) >= 0.5
                } else {
                    rejected.fingerprint == candidate.fingerprint &&
                        rejected.decidedAt?.let {
                            now < it + policy.rejectionCooldownDays.toLong() * DAY_MS
                        } == true
                }
            }
    }

    private fun sameTargets(identity: ProposalIdentity, previous: PreviousProposalSnapshot): Boolean =
        identity.sourceIds == previous.sourceIds.distinct().sorted() &&
            identity.targetId == previous.targetId &&
            identity.oldAtomId == previous.oldAtomId &&
            identity.newAtomId == previous.newAtomId

    private fun fingerprint(identity: ProposalIdentity): String {
        val groupPart = identity.groups.joinToString("|") { it.joinToString(",") }
        val value =
            listOf(
                identity.kind.name,
                identity.sourceIds.joinToString(","),
                identity.targetId.orEmpty(),
                identity.oldAtomId.orEmpty(),
                identity.newAtomId.orEmpty(),
                identity.memberIds.sorted().joinToString(","),
                groupPart,
            ).joinToString("\u001f")
        return MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun induced(graph: AffinityGraph, members: Set<String>): AffinityGraph {
        val ids = graph.atomIds.filter { it in members }.sorted()
        return AffinityGraph(
            atomIds = ids,
            neighbors =
            ids.associateWith { atomId ->
                graph.neighborsOf(atomId).filter { it.atomId in members }
            },
        )
    }

    private fun undirectedEdges(graph: AffinityGraph): Map<Pair<String, String>, Double> {
        val result = linkedMapOf<Pair<String, String>, Double>()
        graph.atomIds.sorted().forEach { atomId ->
            graph.neighborsOf(atomId).forEach { neighbor ->
                val key = if (atomId <= neighbor.atomId) atomId to neighbor.atomId else neighbor.atomId to atomId
                result[key] = max(result[key] ?: 0.0, neighbor.weight)
            }
        }
        return result
    }

    internal fun jaccard(left: Set<String>, right: Set<String>): Double {
        if (left.isEmpty() && right.isEmpty()) return 1.0
        val union = left + right
        if (union.isEmpty()) return 0.0
        return left.intersect(right).size.toDouble() / union.size
    }

    internal fun textSimilarity(left: String, right: String): Double {
        val a = left.filterNot(Char::isWhitespace).lowercase()
        val b = right.filterNot(Char::isWhitespace).lowercase()
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0
        val leftPairs = a.windowed(2).toSet()
        val rightPairs = b.windowed(2).toSet()
        if (leftPairs.isEmpty() || rightPairs.isEmpty()) return 0.0
        return 2.0 * leftPairs.intersect(rightPairs).size / (leftPairs.size + rightPairs.size)
    }

    private fun MemoryAtom.isSubstantive(): Boolean {
        if (state == MemoryAtomState.TOMBSTONED || (confidence != null && confidence < 0.3)) return false
        val chinese = statement.count { it.code in 0x3400..0x9FFF }
        if (chinese >= 6) return true
        val englishWords =
            Regex("[A-Za-z]+(?:'[A-Za-z]+)?").findAll(statement).count()
        return englishWords >= 3
    }
}
