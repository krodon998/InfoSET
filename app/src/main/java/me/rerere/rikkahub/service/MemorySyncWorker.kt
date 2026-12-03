package me.rerere.rikkahub.service

import android.content.Context
import androidx.work.*
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.utils.JsonInstant
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

internal suspend fun observeMemorySyncSchedule(context: Context, store: SettingsStore) {
    val manager = WorkManager.getInstance(context)
    val name = "infoset-memory-github-sync"
    store.settingsFlow.filterNot { it.init }.map { s -> s.memorySync.values.any { it.enabled && it.categories.isNotEmpty() } }
        .distinctUntilChanged().collect { enabled ->
            if (enabled) {
                val constraints = Constraints.Builder().setRequiresDeviceIdle(true).setRequiredNetworkType(NetworkType.CONNECTED).build()
                manager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<MemorySyncWorker>(30, TimeUnit.MINUTES).setConstraints(constraints).build())
            } else manager.cancelUniqueWork(name)
        }
}

internal fun gitBlobId(content: String): String {
    val bytes = content.toByteArray()
    val sha = MessageDigest.getInstance("SHA-1")
    sha.update("blob ${bytes.size}\u0000".toByteArray())
    return sha.digest(bytes).joinToString("") { "%02x".format(it) }
}

internal enum class MemoryUploadAction { IDENTICAL, PUSH, CONFLICT }
internal fun memoryUploadAction(previous: String?, local: String, remote: String?): MemoryUploadAction = when {
    local == remote -> MemoryUploadAction.IDENTICAL
    remote == previous -> MemoryUploadAction.PUSH
    else -> MemoryUploadAction.CONFLICT
}

class MemorySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val store: SettingsStore by inject()
    private val github: GitHubHomeGateway by inject()
    private val home: DaddyHomeRepository by inject()
    private val ledgers: MemoryRepository by inject()
    private val atoms: AtomicMemoryRepository by inject()
    private val galaxies: MemoryGalaxyRepository by inject()
    private val checkpoints = context.getSharedPreferences("github_memory_sync_checkpoints", Context.MODE_PRIVATE)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        var failed = false
        for ((library, policy) in store.awaitLoaded().memorySync) {
            if (!policy.permits(LocalDateTime.now().hour) || policy.categories.isEmpty()) continue
            try {
                val binding = github.memoryBinding()
                val branch = binding.defaultBranch ?: github.inspectRepository(binding.id).defaultBranch
                var pushed = 0
                val conflicts = mutableListOf<String>()
                for (category in policy.categories) {
                    val root = "InfoSET/忆脉/$library/${category.label}"
                    val entries = when (category) {
                        MemorySyncCategory.LEDGER -> ledgers.getFiles(library).associate { it.path.trimStart('/') to it.content }
                        MemorySyncCategory.ATOMS -> atoms.getAtoms(library)
                            .filter { it.sourceKind != "MARKDOWN" }.associate {
                            "${it.id}.json" to JsonInstant.encodeToString(it.copy(sourceExcerpt = null))
                        }
                        MemorySyncCategory.GALAXIES -> galaxies.observe(library).first().associate {
                            "${it.id}.json" to JsonInstant.encodeToString(it.copy(atomIds = it.atomIds.toSortedSet()))
                        }
                    }
                    for ((file, content) in entries) {
                        fun permitted(): Boolean = store.settingsFlow.value.memorySync[library]?.let {
                            it.permits(LocalDateTime.now().hour) && category in it.categories
                        } == true
                        if (!permitted()) break
                        val path = "$root/$file"
                        val key = "${binding.id}/${binding.pathPrefix.orEmpty()}/$branch/$path"
                        val local = gitBlobId(content)
                        val previous = checkpoints.getString(key, null)
                        if (local == previous) continue
                        home.requireCapability(DaddyCapability.MEMORY_READ)
                        val remote = try { github.readTextFile(binding.id, path, branch).sha }
                        catch (e: GitHubHttpFailure) { if (e.status == 404) null else throw e }
                        when (memoryUploadAction(previous, local, remote)) {
                            MemoryUploadAction.CONFLICT -> { conflicts.add(path); continue }
                            MemoryUploadAction.PUSH -> {
                                if (!permitted()) break
                                github.writeTextFile(binding.id, path, content, "同步${category.label}", branch, remote)
                                pushed++
                            }
                            MemoryUploadAction.IDENTICAL -> Unit
                        }
                        check(checkpoints.edit().putString(key, local).commit())
                    }
                }
                val state = if (conflicts.isEmpty()) "已同步 · 本次更新 $pushed 项"
                    else "已更新 $pushed 项 · ${conflicts.size} 项有多端修改，保留双方版本：${conflicts.first()}"
                checkpoints.edit().putString("status/$library", "${LocalDateTime.now().withNano(0)} · $state").apply()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                checkpoints.edit().putString("status/$library", "待同步 · ${e.message.orEmpty().take(180)}").apply()
                failed = true
            }
        }
        if (failed) Result.retry() else Result.success()
    }
}
