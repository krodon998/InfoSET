package me.rerere.rikkahub.benchmark

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.memory.MemoryUniverseFixtures
import me.rerere.rikkahub.data.memory.universe.analyzer.AnalysisResult
import me.rerere.rikkahub.data.memory.universe.analyzer.RoomUniverseAnalysisSource
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalyzer
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.MemoryStarMap
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import me.rerere.rikkahub.ui.pages.software.universe.MemoryUniverseScreen
import me.rerere.rikkahub.ui.pages.software.universe.OverviewSceneInputs
import me.rerere.rikkahub.ui.pages.software.universe.SceneBuilder
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSceneMode
import me.rerere.rikkahub.ui.pages.software.universe.UniverseViewport
import me.rerere.rikkahub.ui.theme.RikkahubTheme
import org.koin.android.ext.android.inject
import kotlin.math.ceil
import kotlin.system.measureNanoTime

/**
 * Macrobenchmark-only surface for the existing MemoryStarMap. The manifest entry exists in all
 * variants so the benchmark package can address it, while the runtime gate prevents fixture
 * installation in github/release/preview builds.
 */
class MemoryUniverseBenchmarkActivity : ComponentActivity() {
    private val atomsRepository by inject<AtomicMemoryRepository>()
    private val database by inject<me.rerere.rikkahub.data.db.AppDatabase>()
    private var atoms by mutableStateOf<List<MemoryAtom>?>(null)
    private var p13CpuMetrics by mutableStateOf<String?>(null)

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BuildConfig.BUILD_TYPE !in setOf("nonMinifiedRelease", "benchmarkRelease")) {
            finish()
            return
        }
        SkyRenderHealth(this).clearForRetry()
        val atomCount = intent.getIntExtra(EXTRA_ATOM_COUNT, 100)
        val prepareOnly = intent.getBooleanExtra(EXTRA_PREPARE_ONLY, false)
        val useV2 = intent.getBooleanExtra(EXTRA_USE_V2, false)
        val p8Evidence = intent.getBooleanExtra(EXTRA_P8_EVIDENCE, false)
        val p12EventHeavy = intent.getBooleanExtra(EXTRA_P12_EVENT_HEAVY, false)
        val startArchive = intent.getBooleanExtra(EXTRA_START_ARCHIVE, false)
        val p13CpuMetricsMode = intent.getBooleanExtra(EXTRA_P13_CPU_METRICS, false)
        val memoryId =
            when {
                p8Evidence -> MemoryUniverseFixtures.P8_EVIDENCE_MEMORY_ID
                p12EventHeavy -> "bench:p12:" + atomCount
                else -> "bench:" + atomCount
            }

        setContent {
            CompositionLocalProvider(LocalSettings provides Settings()) {
                RikkahubTheme {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .semantics { testTagsAsResourceId = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        val current = atoms
                        when {
                            p13CpuMetricsMode && p13CpuMetrics == null ->
                                CircularProgressIndicator(Modifier.testTag("memory.benchmark.loading"))
                            p13CpuMetricsMode ->
                                Text(
                                    requireNotNull(p13CpuMetrics),
                                    Modifier.testTag("memory.benchmark.p13.metrics"),
                                )
                            current == null -> CircularProgressIndicator(Modifier.testTag("memory.benchmark.loading"))
                            prepareOnly -> Text("prepared", Modifier.testTag("memory.benchmark.prepared"))
                            useV2 ->
                                MemoryUniverseScreen(
                                    memoryId = memoryId,
                                    modifier = Modifier.fillMaxSize(),
                                    initialArchive = startArchive,
                                )
                            else ->
                                MemoryStarMap(
                                    memoryId = "bench:" + atomCount,
                                    atoms = current,
                                    modifier = Modifier.fillMaxSize(),
                                )
                        }
                    }
                }
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            when {
                p8Evidence -> MemoryUniverseFixtures.installP8OverviewEvidence(database)
                p12EventHeavy -> MemoryUniverseFixtures.installP12EventHeavy(database, atomCount)
                else -> MemoryUniverseFixtures.install(database, atomCount)
            }
            val loaded =
                atomsRepository
                    .getAtoms(memoryId)
                    .filter { it.state != MemoryAtomState.TOMBSTONED }
            val metrics =
                if (p13CpuMetricsMode) {
                    p13CpuMetrics(memoryId, atomCount, loaded)
                } else {
                    null
                }
            withContext(Dispatchers.Main) {
                atoms = loaded
                p13CpuMetrics = metrics
            }
        }
    }

    private suspend fun p13CpuMetrics(
        memoryId: String,
        atomCount: Int,
        loadedAtoms: List<MemoryAtom>,
    ): String {
        val galaxyDao = database.memoryGalaxyDao()
        val galaxies = galaxyDao.getGalaxies(memoryId)
        val memberships = galaxies.flatMap { galaxy -> galaxyDao.getMembershipsForGalaxy(galaxy.id) }
        val snapshot =
            buildUniverseSnapshot(
                memoryId = memoryId,
                atoms = loadedAtoms,
                galaxies = galaxies,
                memberships = memberships,
                events = emptyList(),
                proposals = emptyList(),
            )
        val viewport = UniverseViewport(1080f, 2400f)
        val overview =
            OverviewSceneInputs(
                currentFocusGalaxyId = null,
                nowMillis = System.currentTimeMillis(),
            )

        repeat(2) {
            SceneBuilder.build(
                snapshot = snapshot,
                viewport = viewport,
                mode = UniverseSceneMode.OVERVIEW,
                overviewInputs = overview,
            )
        }
        val sceneSamples =
            LongArray(9) {
                measureNanoTime {
                    SceneBuilder.build(
                        snapshot = snapshot,
                        viewport = viewport,
                        mode = UniverseSceneMode.OVERVIEW,
                        overviewInputs = overview,
                    )
                }
            }.sortedArray()

        val now = System.currentTimeMillis()
        val policy = MemoryUniversePolicy()
        val analyzerInput =
            RoomUniverseAnalysisSource(database, atomsRepository).load(memoryId, now, policy)
        lateinit var analysis: AnalysisResult
        val analyzerNanos =
            measureNanoTime {
                analysis =
                    UniverseAnalyzer.analyze(
                        input = analyzerInput,
                        previousProposals = emptyList(),
                        recentChanges = emptyList(),
                        policy = policy,
                        now = now,
                    )
            }

        fun percentile(values: LongArray, value: Double): Double {
            val index = (ceil(values.size * value).toInt() - 1).coerceIn(0, values.lastIndex)
            return values[index] / 1_000_000.0
        }
        fun ms(value: Long): Double = value / 1_000_000.0
        fun fmt(value: Double): String =
            String.format(java.util.Locale.US, "%.3f", value)

        val evidence =
            "atoms=$atomCount" +
                " scene_p50_ms=" + fmt(percentile(sceneSamples, 0.50)) +
                " scene_p90_ms=" + fmt(percentile(sceneSamples, 0.90)) +
                " analyzer_ms=" + fmt(ms(analyzerNanos)) +
                " clusters=" + analysis.metrics.clusterCount +
                " proposals=" + analysis.metrics.proposalCount
        Log.i("P13CpuPerf", evidence)
        return evidence
    }

    companion object {
        const val EXTRA_ATOM_COUNT = "atomCount"
        const val EXTRA_PREPARE_ONLY = "prepareOnly"
        const val EXTRA_USE_V2 = "useV2"
        const val EXTRA_P8_EVIDENCE = "p8Evidence"
        const val EXTRA_P12_EVENT_HEAVY = "p12EventHeavy"
        const val EXTRA_START_ARCHIVE = "startArchive"
        const val EXTRA_P13_CPU_METRICS = "p13CpuMetrics"
    }
}
