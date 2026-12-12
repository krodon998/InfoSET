package me.rerere.rikkahub.data.memory.universe.analyzer

import org.junit.Assert.assertEquals
import org.junit.Test

class LatestNebulaStateTest {
    @Test
    fun cacheIsProcessLocalAndKeyedByMemoryId() {
        LatestNebulaState.clear("a")
        LatestNebulaState.clear("b")
        val nebula =
            AnalyzerNebula(
                clusterLabel = "cluster",
                memberIds = listOf("m1", "m2", "m3"),
                fingerprint = "fp",
                runsObserved = 2,
                firstSeenAt = 1L,
                lastSeenAt = 2L,
                metrics = ClusterMetrics(3, .8, 3, 2, 4, .1, null),
                reason = "forming",
            )

        LatestNebulaState.update("a", listOf(nebula))

        assertEquals(listOf(nebula), LatestNebulaState.latest("a"))
        assertEquals(emptyList<AnalyzerNebula>(), LatestNebulaState.latest("b"))
        LatestNebulaState.clear("a")
    }
}
