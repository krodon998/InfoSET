package me.rerere.rikkahub.data.memory.universe

data class CalibrationSummary(
    val total: Int,
    val accepted: Int,
    val rejected: Int,
    val expired: Int,
    val stale: Int,
    val pending: Int,
    val kindDistribution: Map<String, Int>,
)

data class DefaultSeedStatus(
    val seedKey: String,
    val galaxyId: String,
    val displayName: String,
    val status: String,
    val revision: Int,
    val targetNames: List<String> = emptyList(),
)
