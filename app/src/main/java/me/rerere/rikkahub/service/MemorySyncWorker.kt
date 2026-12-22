package me.rerere.rikkahub.service

import android.content.Context
import androidx.room.withTransaction
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.GalaxySyncSource
import me.rerere.rikkahub.data.memory.universe.GalaxySyncV2ApplyResult
import me.rerere.rikkahub.data.memory.universe.GalaxySyncV2ChangeImportResult
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncConflictChoice
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncV2Codec
import me.rerere.rikkahub.data.memory.universe.sync.GalaxySyncV2Layout
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryFile
import androidx.work.*
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

// A dream and the periodic job can finish together. Serialize their read/compare/write
// cycles and recheck the active library, time window, binding and categories at run time.
private val syncRun = Mutex()
private const val SYNC_LIBRARY = "dream_library"

internal fun enqueueDreamSync(context: Context, library: String) =
    scheduleDreamSync(context, library, 30, ExistingWorkPolicy.KEEP)

private fun scheduleDreamSync(context: Context, library: String, delay: Long, mode: ExistingWorkPolicy) {
    val request = OneTimeWorkRequestBuilder<MemorySyncWorker>()
        .setInitialDelay(delay, TimeUnit.SECONDS)
        .setInputData(workDataOf(SYNC_LIBRARY to library))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(
        "infoset-dream-sync/$library", mode, request,
    )
}

internal fun gitBlobId(content: String): String {
    val bytes = content.toByteArray()
    val sha = MessageDigest.getInstance("SHA-1")
    sha.update("blob ${bytes.size}\u0000".toByteArray())
    return sha.digest(bytes).joinToString("") { "%02x".format(it) }
}

internal enum class MemorySyncAction { IDENTICAL, PUSH, PULL, CONFLICT }

internal fun memorySyncAction(
    oldLocal: String?, oldRemote: String?, local: String?, remote: String?,
): MemorySyncAction = when {
    local == remote || (local == oldLocal && remote == oldRemote) -> MemorySyncAction.IDENTICAL
    local != null && remote == oldRemote && (remote != null || oldLocal == null) -> MemorySyncAction.PUSH
    remote != null && local == oldLocal && (local != null || oldRemote == null) -> MemorySyncAction.PULL
    else -> MemorySyncAction.CONFLICT
}

private fun encoded(atom: MemoryAtom) = JsonInstant.encodeToString(atom.copy(sourceExcerpt = null))
private fun encoded(galaxy: MemoryGalaxy) = JsonInstant.encodeToString(galaxy.copy(atomIds = galaxy.atomIds.toSortedSet()))

internal fun memoryGalaxyEligibleForV1Sync(galaxy: MemoryGalaxy): Boolean =
    galaxy.status == "ACTIVE" || galaxy.status == "REVIEW"

internal fun memorySyncCategoryRoot(
    policy: MemorySyncPolicy,
    library: String,
    category: MemorySyncCategory,
): String =
    "${policy.root(library)}/" +
        if (category == MemorySyncCategory.GALAXIES) GalaxySyncV2Layout.ROOT_LABEL else category.label

internal enum class GalaxySyncV2PathKind {
    GALAXY,
    CHANGE,
}

internal fun galaxySyncV2PathKind(path: String): GalaxySyncV2PathKind? {
    val parts = path.split('/')
    if (parts.size != 2 || !parts[1].endsWith(".json") || parts[1].removeSuffix(".json").isBlank()) return null
    return when (parts[0]) {
        "galaxies" -> GalaxySyncV2PathKind.GALAXY
        "changes" -> GalaxySyncV2PathKind.CHANGE
        else -> null
    }
}

internal fun appendOnlyGalaxyChangeAction(local: String?, remote: String?): MemorySyncAction =
    when {
        local == null && remote == null -> MemorySyncAction.IDENTICAL
        local != null && remote == null -> MemorySyncAction.PUSH
        local == null && remote != null -> MemorySyncAction.PULL
        local == remote -> MemorySyncAction.IDENTICAL
        else -> MemorySyncAction.CONFLICT
    }

class MemorySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val db: AppDatabase by inject()
    private val store: SettingsStore by inject()
    private val github: GitHubHomeGateway by inject()
    private val home: DaddyHomeRepository by inject()
    private val ledgers: MemoryRepository by inject()
    private val atoms: AtomicMemoryRepository by inject()
    private val galaxies: MemoryGalaxyRepository by inject()
    private val galaxyService: MemoryGalaxyService by inject()
    private val galaxyV2Codec = GalaxySyncV2Codec()
    private val checkpoints = context.getSharedPreferences("github_memory_sync_checkpoints", Context.MODE_PRIVATE)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        syncRun.withLock { synchronize(inputData.getString(SYNC_LIBRARY)) }
    }

    private suspend fun synchronize(requested: String?): Result {
        var failed = false
        for ((library, policy) in store.awaitLoaded().memorySync) {
            if (requested != null && requested != library) continue
            fun deferOutsideWindow(): Boolean {
                val delay = policy.nextWindowDelaySeconds(java.time.ZonedDateTime.now()) ?: return true
                if (delay == 0L) return false
                if (requested == library && store.settingsFlow.value.memorySync[library] == policy) {
                    // KEEP would discard the follow-up while this same unique worker is active.
                    scheduleDreamSync(applicationContext, library, delay, ExistingWorkPolicy.APPEND_OR_REPLACE)
                    checkpoints.edit().putString("status/$library", "待同步 · 等待下一个允许时段").apply()
                }
                return true
            }
            if (deferOutsideWindow()) continue
            try {
                val binding = policy.bindingId?.let { requireNotNull(home.getRepositoryBinding(it)) { "同步仓库已解绑" } }
                    ?: github.memoryBinding()
                val branch = binding.defaultBranch ?: github.inspectRepository(binding.id).defaultBranch
                val revision = github.resolveRevision(binding.id, branch)
                var pushed = 0
                var pulled = 0
                val conflicts = mutableListOf<String>()
                val pendingGalaxyStates = mutableListOf<suspend () -> Unit>()
                val pendingGalaxyChanges = mutableListOf<suspend () -> Unit>()
                for (category in policy.categories) {
                    fun permitted() = store.settingsFlow.value.memorySync[library] == policy && policy.permits(LocalDateTime.now().hour)
                    if (!permitted()) break
                    home.requireCapability(DaddyCapability.MEMORY_READ)
                    val root = memorySyncCategoryRoot(policy, library, category)
                    val remoteFiles = github.listSyncFiles(binding.id, root, revision)
                    // A scoped atom must neither leave its assistant/project nor be restored from a remote copy.
                    val scopedIds = if (category == MemorySyncCategory.ATOMS) atoms.recallScopes(library).keys else emptySet()
                    val entries = when (category) {
                        MemorySyncCategory.LEDGER -> ledgers.getFiles(library)
                            .filterNot { it.path == AIRE_LEDGER_LOCAL }
                            .associate { it.path.trimStart('/') to it.content }
                        MemorySyncCategory.ATOMS -> atoms.getAtoms(library).filter { it.sourceKind != "MARKDOWN" }
                            .associate { "${it.id}.json" to encoded(it) }
                        MemorySyncCategory.GALAXIES -> galaxyV2Entries(library)
                    }
                    for (file in entries.keys + remoteFiles.keys) {
                        if (!permitted()) break
                        if (category == MemorySyncCategory.LEDGER &&
                            (MemoryFile.normalizePath(file) != "/$file" || "/$file" == AIRE_LEDGER_LOCAL)) continue
                        if (category == MemorySyncCategory.ATOMS &&
                            ('/' in file || !file.endsWith(".json") || file.removeSuffix(".json") in scopedIds)) continue
                        val galaxyKind =
                            if (category == MemorySyncCategory.GALAXIES) galaxySyncV2PathKind(file) ?: continue else null
                        val path = "$root/$file"
                        val legacyKey = "${binding.id}/${binding.pathPrefix.orEmpty()}/$branch/$path"
                        val key =
                            if (category == MemorySyncCategory.GALAXIES) {
                                GalaxySyncV2Layout.checkpointKey(
                                    library = library,
                                    bindingId = binding.id,
                                    pathPrefix = binding.pathPrefix,
                                    branch = branch,
                                    path = path,
                                )
                            } else if (policy.directory == null) {
                                legacyKey
                            } else {
                                "$library/$legacyKey"
                            }
                        val content = entries[file]
                        if (category == MemorySyncCategory.LEDGER && content != null &&
                            !MemoryFile("/$file", content, 0L).segmentMatches(null, null, null)) continue
                        val local = content?.let(::gitBlobId)
                        val remote = remoteFiles[file]
                        val oldRemote = checkpoints.getString(key, null)
                        val oldLocal = checkpoints.getString("local/$key", oldRemote)
                        fun record(localHash: String?, remoteHash: String?) {
                            check(checkpoints.edit().putString(key, remoteHash).putString("local/$key", localHash).commit())
                        }
                        val baseAction =
                            if (galaxyKind == GalaxySyncV2PathKind.CHANGE) {
                                appendOnlyGalaxyChangeAction(local, remote)
                            } else {
                                memorySyncAction(oldLocal, oldRemote, local, remote)
                            }
                        val resolvedChoice =
                            if (
                                galaxyKind == GalaxySyncV2PathKind.GALAXY &&
                                    remote != null &&
                                    local != remote
                            ) {
                                val galaxyId = file.substringAfter("galaxies/").removeSuffix(".json")
                                galaxyService.resolvedSyncConflictChoice(library, galaxyId, remote)
                            } else {
                                null
                            }
                        val action =
                            if (
                                resolvedChoice == GalaxySyncConflictChoice.KEEP_LOCAL ||
                                    resolvedChoice == GalaxySyncConflictChoice.UNION_MEMBERSHIPS
                            ) {
                                MemorySyncAction.PUSH
                            } else {
                                baseAction
                            }
                        when (action) {
                            MemorySyncAction.CONFLICT -> {
                                if (
                                    galaxyKind == GalaxySyncV2PathKind.GALAXY &&
                                        content != null &&
                                        remote != null
                                ) {
                                    val data = github.readTextFile(binding.id, path, revision)
                                    check(data.sha == remote && gitBlobId(data.text) == remote)
                                    home.requireCapability(DaddyCapability.MEMORY_WRITE)
                                    galaxyService.recordSyncConflict(
                                        library = library,
                                        local = galaxyV2Codec.decodeGalaxy(content),
                                        remote = galaxyV2Codec.decodeGalaxy(data.text),
                                        source = GalaxySyncSource(binding.id, branch, path),
                                        localHash = local,
                                        remoteHash = remote,
                                    )
                                }
                                conflicts.add(path)
                            }
                            MemorySyncAction.PUSH -> {
                                home.requireCapability(DaddyCapability.MEMORY_READ)
                                if (!permitted()) break
                                if (category == MemorySyncCategory.ATOMS &&
                                    atoms.hasRecallScope(file.removeSuffix(".json"))) continue
                                github.writeTextFile(binding.id, path, requireNotNull(content), "同步${category.label}", branch, remote)
                                pushed++
                                record(local, local)
                            }
                            MemorySyncAction.PULL -> {
                                val download: suspend () -> Unit = {
                                    if (permitted()) {
                                        val data = github.readTextFile(binding.id, path, revision)
                                        check(data.sha == remote && gitBlobId(data.text) == remote)
                                        home.requireCapability(DaddyCapability.MEMORY_WRITE)
                                        if (permitted()) {
                                            if (category == MemorySyncCategory.GALAXIES) {
                                                val outcome =
                                                    applyGalaxyV2Download(
                                                        library = library,
                                                        file = file,
                                                        expected = content,
                                                        text = data.text,
                                                        source =
                                                            GalaxySyncSource(
                                                                bindingId = binding.id,
                                                                branch = branch,
                                                                path = path,
                                                            ),
                                                    )
                                                if (outcome.saved == null) {
                                                    if (
                                                        outcome.conflict &&
                                                            galaxyKind == GalaxySyncV2PathKind.GALAXY
                                                    ) {
                                                        galaxyService.recordSyncConflict(
                                                            library = library,
                                                            local = content?.let(galaxyV2Codec::decodeGalaxy),
                                                            remote = galaxyV2Codec.decodeGalaxy(data.text),
                                                            source = GalaxySyncSource(binding.id, branch, path),
                                                            localHash = local,
                                                            remoteHash = remote,
                                                        )
                                                    }
                                                    conflicts.add(path)
                                                } else {
                                                    record(gitBlobId(outcome.saved), remote)
                                                    pulled++
                                                }
                                            } else {
                                                val saved = applyDownload(library, category, file, content, data.text)
                                                if (saved == null) conflicts.add(path) else {
                                                    record(gitBlobId(saved), remote)
                                                    pulled++
                                                }
                                            }
                                        }
                                    }
                                }
                                // Memberships can refer to atoms downloaded later in the user's priority order.
                                when (galaxyKind) {
                                    GalaxySyncV2PathKind.GALAXY -> pendingGalaxyStates.add(download)
                                    GalaxySyncV2PathKind.CHANGE -> pendingGalaxyChanges.add(download)
                                    null -> download()
                                }
                            }
                            MemorySyncAction.IDENTICAL -> if (oldLocal != local || oldRemote != remote) record(local, remote)
                        }
                    }
                }
                pendingGalaxyStates.forEach { it() }
                pendingGalaxyChanges.forEach { it() }
                if (store.settingsFlow.value.memorySync[library] != policy || deferOutsideWindow()) continue
                val state = "上传 $pushed 项 · 下载 $pulled 项" +
                    if (conflicts.isEmpty()) "" else " · ${conflicts.size} 项待核对：${conflicts.first()}"
                checkpoints.edit().putString("status/$library", "${LocalDateTime.now().withNano(0)} · $state").apply()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val retry = runAttemptCount < 3
                val stage = if (retry) "待同步 · 等待重试" else "同步未完成 · 等待下次同步"
                checkpoints.edit().putString("status/$library", "$stage · ${e.javaClass.simpleName}").apply()
                failed = retry
            }
        }
        return if (failed) Result.retry() else Result.success()
    }

    private suspend fun galaxyV2Entries(library: String): Map<String, String> {
        val galaxyDao = db.memoryGalaxyDao()
        val universeDao = db.memoryUniverseDao()
        val output = linkedMapOf<String, String>()
        for (row in galaxyDao.getGalaxies(library).sortedBy { it.id }) {
            output[GalaxySyncV2Layout.galaxyRelativePath(row.id)] =
                galaxyV2Codec.encodeGalaxy(
                    galaxyV2Codec.galaxyFile(
                        galaxy = row,
                        memberships = galaxyDao.getMembershipsForGalaxy(row.id),
                        aliases = universeDao.aliasesForGalaxy(row.id),
                    )
                )
        }
        var offset = 0
        while (true) {
            val batch = universeDao.changes(library, limit = 200, offset = offset)
            if (batch.isEmpty()) break
            for (change in batch.sortedBy { it.id }) {
                output[GalaxySyncV2Layout.changeRelativePath(change.id)] =
                    galaxyV2Codec.encodeChange(galaxyV2Codec.changeFile(change))
            }
            offset += batch.size
            if (batch.size < 200) break
        }
        return output
    }

    private suspend fun currentGalaxyV2Content(library: String, galaxyId: String): String? {
        val galaxyDao = db.memoryGalaxyDao()
        val row = galaxyDao.getGalaxy(galaxyId) ?: return null
        if (row.memoryId != library) return null
        return galaxyV2Codec.encodeGalaxy(
            galaxyV2Codec.galaxyFile(
                galaxy = row,
                memberships = galaxyDao.getMembershipsForGalaxy(galaxyId),
                aliases = db.memoryUniverseDao().aliasesForGalaxy(galaxyId),
            )
        )
    }

    private data class GalaxyV2DownloadOutcome(
        val saved: String?,
        val conflict: Boolean = false,
    )

    private suspend fun applyGalaxyV2Download(
        library: String,
        file: String,
        expected: String?,
        text: String,
        source: GalaxySyncSource,
    ): GalaxyV2DownloadOutcome =
        when (galaxySyncV2PathKind(file)) {
            GalaxySyncV2PathKind.GALAXY -> {
                val remote = galaxyV2Codec.decodeGalaxy(text)
                val id = file.substringAfter("galaxies/").removeSuffix(".json")
                require(remote.galaxy.id == id && remote.galaxy.memoryId == library)
                val expectedRevision = expected?.let { galaxyV2Codec.decodeGalaxy(it).galaxy.revision }
                when (galaxyService.applySyncedGalaxyV2(library, remote, expectedRevision, source)) {
                    GalaxySyncV2ApplyResult.APPLIED ->
                        GalaxyV2DownloadOutcome(currentGalaxyV2Content(library, id))
                    GalaxySyncV2ApplyResult.CONFLICT ->
                        GalaxyV2DownloadOutcome(null, conflict = true)
                    GalaxySyncV2ApplyResult.MISSING_ATOMS ->
                        GalaxyV2DownloadOutcome(null)
                }
            }

            GalaxySyncV2PathKind.CHANGE -> {
                val remote = galaxyV2Codec.decodeChange(text)
                val id = file.substringAfter("changes/").removeSuffix(".json")
                require(remote.change.id == id && remote.change.memoryId == library)
                when (galaxyService.importSyncedChange(library, remote, source)) {
                    GalaxySyncV2ChangeImportResult.IMPORTED,
                    GalaxySyncV2ChangeImportResult.IDENTICAL ->
                        GalaxyV2DownloadOutcome(galaxyV2Codec.encodeChange(remote))
                    GalaxySyncV2ChangeImportResult.CONFLICT ->
                        GalaxyV2DownloadOutcome(null, conflict = true)
                }
            }

            null -> GalaxyV2DownloadOutcome(null)
        }

    private suspend fun applyDownload(
        library: String, category: MemorySyncCategory, file: String, expected: String?, text: String,
    ): String? {
        if (category == MemorySyncCategory.LEDGER) {
            if (!MemoryFile("/$file", text, 0L).segmentMatches(null, null, null)) return null
            val version = expected?.let { MemoryFile(file, it, 0).version } ?: MemoryRepository.NEW_FILE_VERSION
            return when (val result = ledgers.writeFile(library, file, text, version)) {
                is MemoryWriteResult.Success -> text
                is MemoryWriteResult.Conflict -> null
                is MemoryWriteResult.Rejected -> error(result.reason)
            }
        }
        val id = file.removeSuffix(".json")
        return db.withTransaction {
            if (category == MemorySyncCategory.ATOMS) {
                if (atoms.hasRecallScope(id)) return@withTransaction null
                val atom = JsonInstant.decodeFromString<MemoryAtom>(text).copy(memoryId = library)
                require(atom.id == id && atom.sourceKind != "MARKDOWN")
                val row = db.memoryAtomDao().getAtom(id)
                require(row == null || (row.memoryId == library && row.sourceKind != "MARKDOWN"))
                val current = atoms.getAtom(library, id)
                if (current?.let(::encoded) != expected) return@withTransaction null
                val excerpt = current?.takeIf { it.sourceRef == atom.sourceRef && it.sourceKind == atom.sourceKind &&
                    atom.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED }?.sourceExcerpt
                atoms.upsert(atom.copy(sourceExcerpt = excerpt))
                encoded(atom)
            } else {
                error("GALAXIES v2 downloads use applyGalaxyV2Download")
            }
        }
    }
}
