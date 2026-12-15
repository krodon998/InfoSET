package me.rerere.rikkahub.data.memory.universe.analyzer

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.datastore.GraphEdgeStyle
import me.rerere.rikkahub.data.model.MemoryAtom

@Serializable
enum class UniverseProposalKind {
    BIRTH,
    CAPTURE,
    MERGE,
    SPLIT,
    ARCHIVE,
    FOLLOW_ATOM_ID,
}

data class GalaxyAnalysisSnapshot(
    val id: String,
    val status: String,
    val revision: Int,
    val lockLevel: String = "OPEN",
    val manualHoldUntil: Long? = null,
)

data class UniverseAnalysisInput(
    val memoryId: String,
    val atoms: List<MemoryAtom>,
    val galaxies: List<GalaxyAnalysisSnapshot> = emptyList(),
    val memberships: List<ActiveGalaxyMembership> = emptyList(),
    val coRecall: List<RecallCoOccurrence> = emptyList(),
    val sources: List<SourceAffinityRef> = emptyList(),
    val graphEdgeStyles: Map<String, GraphEdgeStyle> = emptyMap(),
    val embeddings: Map<String, List<Double>> = emptyMap(),
)

@Serializable
data class PreviousProposalSnapshot(
    val kind: UniverseProposalKind,
    val fingerprint: String,
    val status: String,
    val memberIds: Set<String>,
    val sourceIds: List<String> = emptyList(),
    val targetId: String? = null,
    val oldAtomId: String? = null,
    val newAtomId: String? = null,
    val runsObserved: Int = 1,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val decidedAt: Long? = null,
    val decidedByActorId: String? = null,
)

data class RecentStructureChange(
    val kind: String,
    val actorKind: String,
    val galaxyIds: Set<String>,
    val memberIds: Set<String>,
    val occurredAt: Long,
)

@Serializable
data class ProposalGroup(
    val name: String,
    val atomIds: List<String>,
)

@Serializable
data class UniverseProposalPayload(
    val sourceIds: List<String> = emptyList(),
    val targetId: String? = null,
    val atomIds: List<String> = emptyList(),
    val groups: List<ProposalGroup> = emptyList(),
    val retireSource: Boolean = false,
    val oldAtomId: String? = null,
    val newAtomId: String? = null,
    val expectedRevisions: Map<String, Int> = emptyMap(),
)

@Serializable
data class UniverseProposalBasis(
    val memberIds: List<String> = emptyList(),
    val substantiveSize: Int? = null,
    val cohesion: Double? = null,
    val distinctDays: Int? = null,
    val distinctSources: Int? = null,
    val spanDays: Int? = null,
    val observedSpanDays: Int? = null,
    val maxOverlap: Double? = null,
    val affinity: Double? = null,
    val affinityRatio: Double? = null,
    val overlap: Double? = null,
    val crossAffinity: Double? = null,
    val similarity: Double? = null,
    val runsObserved: Int = 1,
    val facts: Map<String, String> = emptyMap(),
)

@Serializable
data class AnalyzerProposal(
    val kind: UniverseProposalKind,
    val fingerprint: String,
    val score: Double,
    val runsObserved: Int,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val payload: UniverseProposalPayload,
    val basis: UniverseProposalBasis,
)

@Serializable
data class ClusterMetrics(
    val substantiveSize: Int,
    val cohesion: Double,
    val distinctDays: Int,
    val distinctSources: Int,
    val spanDays: Int,
    val maxOverlap: Double,
    val maxOverlapGalaxyId: String? = null,
)

@Serializable
data class AnalyzerNebula(
    val clusterLabel: String,
    val memberIds: List<String>,
    val fingerprint: String,
    val runsObserved: Int,
    val firstSeenAt: Long,
    val lastSeenAt: Long,
    val metrics: ClusterMetrics,
    val reason: String,
)

@Serializable
data class UniverseAnalysisMetrics(
    val atomCount: Int,
    val activeGalaxyCount: Int,
    val edgeCount: Int,
    val clusterCount: Int,
    val proposalCount: Int,
    val nebulaCount: Int,
)

@Serializable
data class AnalysisResult(
    val proposals: List<AnalyzerProposal>,
    val nebulae: List<AnalyzerNebula>,
    val metrics: UniverseAnalysisMetrics,
    @kotlinx.serialization.Transient
    val observations: List<PreviousProposalSnapshot> = emptyList(),
)
