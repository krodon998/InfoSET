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
    manager.cancelUniqueWork(name)
    store.awaitLoaded().memorySync.keys.forEach { library ->
        manager.cancelUniqueWork("infoset-dream-sync/$library")
    }
}

// A dream and the periodic job can finish together. Serialize their read/compare/write
// cycles and recheck the active library, time window, binding and categories at run time.
private val syncRun = Mutex()
private const val SYNC_LIBRARY = "dream_library"

internal fun enqueueDreamSync(context: Context, library: String) {
    val manager = WorkManager.getInstance(context)
    manager.cancelUniqueWork("infoset-dream-sync/$library")
    val request = OneTimeWorkRequestBuilder<CanonicalLedgerWorker>()
        .setInputData(workDataOf(SYNC_LIBRARY to library))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
    manager.enqueueUniqueWork("canonical-ledger/$library", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
}

class CanonicalLedgerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val store by inject<SettingsStore>()
    private val canonical by inject<CanonicalLedgerSync>()
    override suspend fun doWork(): Result = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { doGuardedWork() }

    private suspend fun doGuardedWork(): Result {
        val library = inputData.getString(SYNC_LIBRARY) ?: return Result.failure()
        if (store.awaitLoaded().memorySync[library]?.canonicalWriteEnabled != true) return Result.success()
        val status = applicationContext.getSharedPreferences("github_memory_sync_checkpoints", Context.MODE_PRIVATE)
        return try {
            val result = canonical.synchronize(library)
            status.edit().putString("status/$library", result).apply()
            Result.success()
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) {
            val detail = error.message?.takeIf { it.startsWith("账本") || it.startsWith("总账本") ||
                it.startsWith("本机") || it.startsWith("远端") || it.startsWith("星系") || it.startsWith("决策") ||
                it.startsWith("请") || it.startsWith("仍") } ?: "请核对 GitHub 权限与连接"
            status.edit().putString("status/$library", "同步未完成 · $detail").apply()
            if (error is java.io.IOException && runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}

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

// The inventory never holds bodies. One change can contain two full-library undo snapshots.
internal class MemorySyncInventory(
    private val local: Set<String>,
    remote: Set<String>,
) {
    val paths = local.asSequence() + remote.asSequence().filterNot(local::contains)

    suspend fun readLocal(file: String, read: suspend (String) -> String?): String? =
        if (file in local) checkNotNull(read(file)) { "同步期间本地文件已变更" } else null
}

private data class PendingGalaxyDownload(
    val path: String,
    val file: String,
    val key: String,
    val remote: String,
    val expectedRevision: Int?,
)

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

    override suspend fun doWork(): Result = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { doGuardedWork() }

    private suspend fun doGuardedWork(): Result = withContext(Dispatchers.IO) {
        syncRun.withLock { synchronize(inputData.getString(SYNC_LIBRARY)) }
    }

    private suspend fun synchronize(requested: String?): Result {
        var failed = false
        for ((library, policy) in store.awaitLoaded().memorySync) {
            if (requested != null && requested != library) continue
            // Stop queued work from older releases before any repository lookup, inventory,
            // download, or upload. Never delete the existing remote backup files.
            if (!policy.legacyMirrorEnabled) {
                checkpoints.edit().putString("status/$library", "旧分项同步已停止 · 仅保留总账本接入").apply()
                continue
            }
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
                var conflicts = 0
                var firstConflict: String? = null
                fun conflict(path: String) {
                    conflicts++
                    if (firstConflict == null) firstConflict = path
                }
                fun permitted() = store.settingsFlow.value.memorySync[library] == policy && policy.permits(LocalDateTime.now().hour)
                fun record(key: String, localHash: String?, remoteHash: String?) {
                    check(checkpoints.edit().putString(key, remoteHash).putString("local/$key", localHash).commit())
                }
                suspend fun download(path: String, remote: String): String? {
                    if (!permitted()) return null
                    val data = github.readTextFile(binding.id, path, revision)
                    check(data.sha == remote && gitBlobId(data.text) == remote)
                    home.requireCapability(DaddyCapability.MEMORY_WRITE)
                    return data.text.takeIf { permitted() }
                }
                val pendingGalaxyStates = mutableListOf<PendingGalaxyDownload>()
                val pendingGalaxyChanges = mutableListOf<PendingGalaxyDownload>()
                for (category in policy.categories) {
                    if (!permitted()) break
                    home.requireCapability(DaddyCapability.MEMORY_READ)
                    val root = memorySyncCategoryRoot(policy, library, category)
                    val remoteFiles = github.listSyncFiles(binding.id, root, revision)
                    // A scoped atom must neither leave its assistant/project nor be restored from a remote copy.
                    val scopedIds = if (category == MemorySyncCategory.ATOMS) atoms.recallScopes(library).keys else emptySet()
                    val inventory = MemorySyncInventory(localSyncPaths(library, category), remoteFiles.keys)
                    for (file in inventory.paths) {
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
                        val content = inventory.readLocal(file) { localSyncContent(library, category, it) }
                        if (category == MemorySyncCategory.LEDGER && content != null &&
                            !MemoryFile("/$file", content, 0L).segmentMatches(null, null, null)) continue
                        val local = content?.let(::gitBlobId)
                        val remote = remoteFiles[file]
                        val oldRemote = checkpoints.getString(key, null)
                        val oldLocal = checkpoints.getString("local/$key", oldRemote)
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
                                conflict(path)
                            }
                            MemorySyncAction.PUSH -> {
                                home.requireCapability(DaddyCapability.MEMORY_READ)
                                if (!permitted()) break
                                if (category == MemorySyncCategory.ATOMS &&
                                    atoms.hasRecallScope(file.removeSuffix(".json"))) continue
                                github.writeTextFile(binding.id, path, requireNotNull(content), "同步${category.label}", branch, remote)
                                pushed++
                                record(key, local, local)
                            }
                            MemorySyncAction.PULL -> {
                                val sha = requireNotNull(remote)
                                if (galaxyKind == null) {
                                    val text = download(path, sha) ?: break
                                    val saved = applyDownload(library, category, file, content, text)
                                    if (saved == null) conflict(path) else {
                                        record(key, gitBlobId(saved), sha)
                                        pulled++
                                    }
                                } else {
                                    // Memberships may depend on atoms downloaded later. Keep the original
                                    // revision for compare-and-set, never the encoded galaxy or its members.
                                    val expected = content?.let { galaxyV2Codec.decodeGalaxy(it).galaxy.revision }
                                    val task = PendingGalaxyDownload(path, file, key, sha, expected)
                                    if (galaxyKind == GalaxySyncV2PathKind.GALAXY) pendingGalaxyStates.add(task)
                                    else pendingGalaxyChanges.add(task)
                                }
                            }
                            MemorySyncAction.IDENTICAL -> if (oldLocal != local || oldRemote != remote) record(key, local, remote)
                        }
                    }
                }
                for (task in pendingGalaxyStates.asSequence() + pendingGalaxyChanges.asSequence()) {
                    val text = download(task.path, task.remote) ?: break
                    val source = GalaxySyncSource(binding.id, branch, task.path)
                    val outcome = applyGalaxyV2Download(library, task.file, task.expectedRevision, text, source)
                    if (outcome.saved == null) {
                        if (outcome.conflict && galaxySyncV2PathKind(task.file) == GalaxySyncV2PathKind.GALAXY) {
                            // Ask the service to snapshot the actual conflicting local version in its transaction.
                            galaxyService.recordSyncConflict(
                                library = library,
                                local = null,
                                remote = galaxyV2Codec.decodeGalaxy(text),
                                source = source,
                                localHash = null,
                                remoteHash = task.remote,
                            )
                        }
                        conflict(task.path)
                    } else {
                        record(task.key, gitBlobId(outcome.saved), task.remote)
                        pulled++
                    }
                }
                if (store.settingsFlow.value.memorySync[library] != policy || deferOutsideWindow()) continue
                val state = "上传 $pushed 项 · 下载 $pulled 项" +
                    if (conflicts == 0) "" else " · $conflicts 项待核对：$firstConflict"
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

    private suspend fun localSyncPaths(library: String, category: MemorySyncCategory): Set<String> =
        buildSet {
            when (category) {
                MemorySyncCategory.LEDGER -> db.memoryDao().syncFilePaths(library).forEach {
                    if (it != AIRE_LEDGER_LOCAL) add(it.trimStart('/'))
                }
                MemorySyncCategory.ATOMS -> db.memoryAtomDao().syncAtomIds(library).forEach { add("$it.json") }
                MemorySyncCategory.GALAXIES -> {
                    db.memoryGalaxyDao().syncGalaxyIds(library).forEach { add(GalaxySyncV2Layout.galaxyRelativePath(it)) }
                    // Preserve the previous order within each 200-ID page without loading any undo snapshots.
                    db.memoryUniverseDao().syncChangeIds(library).asSequence().chunked(200).forEach { page ->
                        page.sorted().forEach { add(GalaxySyncV2Layout.changeRelativePath(it)) }
                    }
                }
            }
        }

    private suspend fun localSyncContent(library: String, category: MemorySyncCategory, file: String): String? =
        when (category) {
            MemorySyncCategory.LEDGER -> ledgers.getFile(library, file)?.content
            MemorySyncCategory.ATOMS -> atoms.getAtom(library, file.removeSuffix(".json"))
                ?.takeUnless { it.sourceKind == "MARKDOWN" }?.let(::encoded)
            MemorySyncCategory.GALAXIES -> {
                val id = file.substringAfter('/').removeSuffix(".json")
                when (galaxySyncV2PathKind(file)) {
                    GalaxySyncV2PathKind.GALAXY -> currentGalaxyV2Content(library, id)
                    GalaxySyncV2PathKind.CHANGE -> db.memoryUniverseDao().change(id)
                        ?.takeIf { it.memoryId == library }?.let(galaxyV2Codec::encodeChangeEntity)
                    null -> null
                }
            }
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
        expectedRevision: Int?,
        text: String,
        source: GalaxySyncSource,
    ): GalaxyV2DownloadOutcome =
        when (galaxySyncV2PathKind(file)) {
            GalaxySyncV2PathKind.GALAXY -> {
                val remote = galaxyV2Codec.decodeGalaxy(text)
                val id = file.substringAfter("galaxies/").removeSuffix(".json")
                require(remote.galaxy.id == id && remote.galaxy.memoryId == library)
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
