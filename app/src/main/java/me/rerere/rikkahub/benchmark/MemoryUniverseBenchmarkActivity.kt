package me.rerere.rikkahub.benchmark

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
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
import me.rerere.rikkahub.data.memory.MemoryUniverseFixtures
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.ui.pages.software.MemoryDisplayMode
import me.rerere.rikkahub.ui.pages.software.MemoryStarMap
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import me.rerere.rikkahub.ui.pages.software.universe.MemoryUniverseScreen
import me.rerere.rikkahub.ui.theme.RikkahubTheme
import org.koin.android.ext.android.inject

/**
 * Macrobenchmark-only surface for the existing MemoryStarMap. The manifest entry exists in all
 * variants so the benchmark package can address it, while the runtime gate prevents fixture
 * installation in github/release/preview builds.
 */
class MemoryUniverseBenchmarkActivity : ComponentActivity() {
    private val atomsRepository by inject<AtomicMemoryRepository>()
    private val database by inject<me.rerere.rikkahub.data.db.AppDatabase>()
    private var atoms by mutableStateOf<List<MemoryAtom>?>(null)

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
        val startArchive = intent.getBooleanExtra(EXTRA_START_ARCHIVE, false)
        val memoryId =
            if (p8Evidence) {
                MemoryUniverseFixtures.P8_EVIDENCE_MEMORY_ID
            } else {
                "bench:" + atomCount
            }

        setContent {
            RikkahubTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .semantics { testTagsAsResourceId = true },
                    contentAlignment = Alignment.Center,
                ) {
                    val current = atoms
                    when {
                        current == null -> CircularProgressIndicator(Modifier.testTag("memory.benchmark.loading"))
                        prepareOnly -> Text("prepared", Modifier.testTag("memory.benchmark.prepared"))
                        useV2 ->
                            MemoryUniverseScreen(
                                memoryId = memoryId,
                                modifier = Modifier.fillMaxSize(),
                                initialMode =
                                    if (startArchive) {
                                        MemoryDisplayMode.ARCHIVE
                                    } else {
                                        MemoryDisplayMode.SKY
                                    },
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

        lifecycleScope.launch(Dispatchers.IO) {
            if (p8Evidence) {
                MemoryUniverseFixtures.installP8OverviewEvidence(database)
            } else {
                MemoryUniverseFixtures.install(database, atomCount)
            }
            val loaded =
                atomsRepository
                    .getAtoms(memoryId)
                    .filter { it.state != MemoryAtomState.TOMBSTONED }
            withContext(Dispatchers.Main) { atoms = loaded }
        }
    }

    companion object {
        const val EXTRA_ATOM_COUNT = "atomCount"
        const val EXTRA_PREPARE_ONLY = "prepareOnly"
        const val EXTRA_USE_V2 = "useV2"
        const val EXTRA_P8_EVIDENCE = "p8Evidence"
        const val EXTRA_START_ARCHIVE = "startArchive"
    }
}
