package me.rerere.rikkahub.data.memory.universe.analyzer

data class DetectedCluster(
    val label: String,
    val atomIds: List<String>,
)

data class ClusterDetectionResult(
    val clusters: List<DetectedCluster>,
    val labels: Map<String, String>,
    val iterations: Int,
)

object ClusterDetector {
    fun detect(
        graph: AffinityGraph,
        activeAnchorGalaxyByAtom: Map<String, String> = emptyMap(),
        params: UniverseAnalyzerParams = UniverseAnalyzerParams(),
    ): ClusterDetectionResult {
        val labels = graph.atomIds
            .sorted()
            .associateWithTo(linkedMapOf()) { atomId ->
                activeAnchorGalaxyByAtom[atomId] ?: atomId
            }
        var iterations = 0

        repeat(params.maxLabelPropagationRounds) {
            iterations = it + 1
            var changed = false
            graph.atomIds.sorted().forEach { atomId ->
                val current = labels.getValue(atomId)
                val scores = mutableMapOf<String, Double>()
                graph.neighborsOf(atomId).forEach { neighbor ->
                    val label = labels.getValue(neighbor.atomId)
                    scores[label] = (scores[label] ?: 0.0) + neighbor.weight
                }
                scores[current] = (scores[current] ?: 0.0) + params.labelStickiness
                val winner = scores.entries
                    .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
                    .firstOrNull()
                    ?.key ?: current
                if (winner != current) {
                    labels[atomId] = winner
                    changed = true
                }
            }
            if (!changed) {
                return result(labels, iterations)
            }
        }
        return result(labels, iterations)
    }

    private fun result(labels: Map<String, String>, iterations: Int): ClusterDetectionResult {
        val clusters = labels.entries
            .groupBy({ it.value }, { it.key })
            .map { (label, ids) -> DetectedCluster(label, ids.sorted()) }
            .sortedBy { it.label }
        return ClusterDetectionResult(clusters, labels.toSortedMap(), iterations)
    }
}
