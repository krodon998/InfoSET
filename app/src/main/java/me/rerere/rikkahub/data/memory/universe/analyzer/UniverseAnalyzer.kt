package me.rerere.rikkahub.data.memory.universe.analyzer

import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy

object UniverseAnalyzer {
    fun analyze(
        input: UniverseAnalysisInput,
        previousProposals: List<PreviousProposalSnapshot>,
        recentChanges: List<RecentStructureChange>,
        policy: MemoryUniversePolicy,
        now: Long,
    ): AnalysisResult {
        require(input.memoryId.isNotBlank()) { "memoryId must not be blank" }

        val activeGalaxyIds =
            input.galaxies.asSequence()
                .filter { it.status == "ACTIVE" }
                .map { it.id }
                .toSet()
        val activeMemberships =
            input.memberships.filter { it.galaxyId in activeGalaxyIds }
        val sourceFacts =
            (input.sources + primarySourceFacts(input))
                .distinctBy { Triple(it.atomId, it.kind, it.sourceId) }
                .sortedWith(compareBy<SourceAffinityRef>({ it.atomId }, { it.kind.name }, { it.sourceId }))
        val enrichedInput = input.copy(memberships = activeMemberships, sources = sourceFacts)
        val graph =
            AffinityGraphBuilder.build(
                AffinityGraphInput(
                    atoms = input.atoms,
                    activeMemberships = activeMemberships,
                    coRecall = input.coRecall.filter { it.destination != "RECALL_INSPECTOR" },
                    sources = sourceFacts,
                    graphEdgeStyles = input.graphEdgeStyles,
                    embeddings = input.embeddings,
                ),
                policy.analyzer,
            )
        val anchors =
            activeMemberships.asSequence()
                .filter { it.role == "ANCHOR" }
                .sortedWith(compareBy<ActiveGalaxyMembership>({ it.atomId }, { it.galaxyId }))
                .associate { it.atomId to it.galaxyId }
        val detection = ClusterDetector.detect(graph, anchors, policy.analyzer)
        val planning =
            ProposalPlanner.plan(
                input = enrichedInput,
                graph = graph,
                clusters = detection.clusters,
                previousProposals = previousProposals,
                recentChanges = recentChanges,
                policy = policy,
                now = now,
            )
        val edgeCount =
            buildSet {
                graph.atomIds.forEach { atomId ->
                    graph.neighborsOf(atomId).forEach { neighbor ->
                        add(if (atomId <= neighbor.atomId) atomId to neighbor.atomId else neighbor.atomId to atomId)
                    }
                }
            }.size
        return AnalysisResult(
            proposals = planning.proposals,
            nebulae = planning.nebulae,
            observations = planning.observations,
            metrics =
                UniverseAnalysisMetrics(
                    atomCount = graph.atomIds.size,
                    activeGalaxyCount = activeGalaxyIds.size,
                    edgeCount = edgeCount,
                    clusterCount = detection.clusters.size,
                    proposalCount = planning.proposals.size,
                    nebulaCount = planning.nebulae.size,
                ),
        )
    }

    private fun primarySourceFacts(input: UniverseAnalysisInput): List<SourceAffinityRef> =
        buildList {
            input.atoms.sortedBy { it.id }.forEach { atom ->
                val kind = atom.sourceKind?.trim()?.uppercase() ?: return@forEach
                val ref = atom.sourceRef?.trim()?.takeIf(String::isNotEmpty) ?: return@forEach
                when (kind) {
                    "CHAT" -> {
                        if ('#' in ref) {
                            add(SourceAffinityRef(atom.id, SourceAffinityKind.MESSAGE, ref))
                        }
                        add(SourceAffinityRef(atom.id, SourceAffinityKind.CONVERSATION, ref.substringBefore('#')))
                    }
                    "MARKDOWN" ->
                        add(SourceAffinityRef(atom.id, SourceAffinityKind.MARKDOWN, ref))
                }
            }
        }
}
