package me.rerere.rikkahub.data.memory.universe.analyzer

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UniverseAnalysisRunnerNebulaTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun dryRunDoesNotPolluteLatestNebulaWhileNormalRunDoes() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val dataStore =
                PreferenceDataStoreFactory.create(scope = scope) {
                    java.io.File(temp.root, "settings.preferences_pb")
                }
            val settings = SettingsStore(dataStore, scope)
            settings.awaitLoaded()
            val runner =
                UniverseAnalysisRunner(
                    source = EmptySource,
                    proposalPersistence = NoopPersistence,
                    settingsStore = settings,
                    clock = { 1_700_000_000_000L },
                )
            val sentinel =
                AnalyzerNebula(
                    clusterLabel = "sentinel",
                    memberIds = listOf("a", "b", "c"),
                    fingerprint = "sentinel",
                    runsObserved = 2,
                    firstSeenAt = 1L,
                    lastSeenAt = 2L,
                    metrics = ClusterMetrics(3, .7, 2, 2, 2, .1, null),
                    reason = "sentinel",
                )
            LatestNebulaState.update("m", listOf(sentinel))

            runner.analyzeDryRun("m")
            assertEquals(listOf(sentinel), LatestNebulaState.latest("m"))

            runner.run("m")
            assertEquals(emptyList<AnalyzerNebula>(), LatestNebulaState.latest("m"))
        } finally {
            LatestNebulaState.clear("m")
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    private object EmptySource : UniverseAnalysisSource {
        override suspend fun load(
            memoryId: String,
            now: Long,
            policy: MemoryUniversePolicy,
        ) = UniverseAnalysisInput(memoryId = memoryId, atoms = emptyList())

        override suspend fun recentChanges(memoryId: String): List<RecentStructureChange> = emptyList()

        override suspend fun proposals(memoryId: String): List<MemoryGalaxyProposalEntity> = emptyList()
    }

    private object NoopPersistence : UniverseProposalPersistence {
        override suspend fun reconcile(
            memoryId: String,
            result: AnalysisResult,
            current: UniverseAnalysisInput,
            policy: MemoryUniversePolicy,
            now: Long,
        ) = Unit
    }
}
