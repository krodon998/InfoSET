package me.rerere.rikkahub.data.memory.universe.analyzer

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.UniverseAutoMode
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

private const val UNIVERSE_ANALYSIS_WORK = "infoset-memory-universe-analysis"

suspend fun observeUniverseAnalysisSchedule(
    context: Context,
    store: SettingsStore,
) {
    val manager = WorkManager.getInstance(context)
    store.settingsFlow
        .filterNot { it.init }
        .map { settings ->
            settings.memoryUniversePolicies.values.any { it.autoMode == UniverseAutoMode.SUGGEST }
        }
        .distinctUntilChanged()
        .collect { enabled ->
            if (enabled) {
                // 聚类/提案是纯本地计算；命名与 embedding 只是可选增强，失败会确定性降级。
                // 不要求"设备空闲 + 充电"：这两个门槛在真机上几乎永远凑不齐，会把每天一次的
                // 本地分析卡死在排队里，新话题的原子因此长期无人提议归属（drift 只增不减）。
                // 只需要网络可用即可，没网时命名/embedding 自行降级，不影响聚类提案。
                val constraints =
                    Constraints.Builder()
                        .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                        .build()
                manager.enqueueUniquePeriodicWork(
                    UNIVERSE_ANALYSIS_WORK,
                    ExistingPeriodicWorkPolicy.UPDATE,
                    PeriodicWorkRequestBuilder<UniverseAnalysisWorker>(24, TimeUnit.HOURS)
                        .setConstraints(constraints)
                        .build(),
                )
            } else {
                manager.cancelUniqueWork(UNIVERSE_ANALYSIS_WORK)
            }
        }
}

class UniverseAnalysisWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params), KoinComponent {
    private val runner: UniverseAnalysisRunner by inject()
    private val settingsStore: SettingsStore by inject()
    private val atoms: me.rerere.rikkahub.data.repository.AtomicMemoryRepository by inject()

    override suspend fun doWork(): Result = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { doGuardedWork() }

    private suspend fun doGuardedWork(): Result =
        withContext(Dispatchers.IO) {
            val policies = settingsStore.awaitLoaded().memoryUniversePolicies
            var failed = false
            for ((memoryId, policy) in policies.toSortedMap()) {
                // Tombstone hygiene is independent of autoMode: a tombstone whose every
                // reference is gone is pure scan cost. Delete it before analysis so the
                // analyzer never reads rows nothing points at anymore.
                try {
                    atoms.purgeUnreferencedTombstones(memoryId)
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Throwable) {
                    Log.w("UniverseAnalysisWorker", "tombstone purge failed for $memoryId", failure)
                    failed = true
                }
                if (policy.autoMode != UniverseAutoMode.SUGGEST) continue
                try {
                    runner.run(memoryId)
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Throwable) {
                    Log.w("UniverseAnalysisWorker", "analysis failed for $memoryId", failure)
                    failed = true
                }
            }
            if (failed) Result.retry() else Result.success()
        }
}
