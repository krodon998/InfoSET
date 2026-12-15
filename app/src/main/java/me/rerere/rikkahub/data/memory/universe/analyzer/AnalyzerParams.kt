package me.rerere.rikkahub.data.memory.universe.analyzer

import kotlinx.serialization.Serializable

@Serializable
data class UniverseAnalyzerParams(
    val birth: BirthAnalyzerParams = BirthAnalyzerParams(),
    val capture: CaptureAnalyzerParams = CaptureAnalyzerParams(),
    val merge: MergeAnalyzerParams = MergeAnalyzerParams(),
    val split: SplitAnalyzerParams = SplitAnalyzerParams(),
    val hysteresisCohesionGap: Double = 0.15,
    val maxNeighborsPerAtom: Int = 12,
    val maxLabelPropagationRounds: Int = 20,
    val labelStickiness: Double = 0.15,
    val coRecallWindowDays: Int = 180,
    val embeddingEnabled: Boolean = true,
    val followAtomMinSimilarity: Double = 0.82,
) {
    init {
        require(hysteresisCohesionGap >= 0.0)
        require(maxNeighborsPerAtom > 0)
        require(maxLabelPropagationRounds > 0)
        require(labelStickiness >= 0.0)
        require(coRecallWindowDays > 0)
        require(followAtomMinSimilarity in 0.0..1.0)
    }
}

@Serializable
data class BirthAnalyzerParams(
    val minSubstantiveSize: Int = 5,
    val minCohesion: Double = 0.45,
    val minDistinctDays: Int = 3,
    val minDistinctSources: Int = 2,
    val persistenceRuns: Int = 3,
    val minSpanDays: Int = 7,
    val maxOverlap: Double = 0.5,
)

@Serializable
data class CaptureAnalyzerParams(
    val minAffinity: Double = 1.0,
    val ratio: Double = 1.5,
)

@Serializable
data class MergeAnalyzerParams(
    val minOverlap: Double = 0.6,
    val minCross: Double = 0.5,
    val persistenceRuns: Int = 3,
)

@Serializable
data class SplitAnalyzerParams(
    val minSize: Int = 40,
    val maxCohesion: Double = 0.30,
)
