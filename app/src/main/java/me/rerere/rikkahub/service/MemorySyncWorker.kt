package me.rerere.rikkahub.service

import android.content.Context
import androidx.room.withTransaction
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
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

class MemorySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val db: AppDatabase by inject()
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
                val binding = policy.bindingId?.let { requireNotNull(home.getRepositoryBinding(it)) { "同步仓库已解绑" } }
                    ?: github.memoryBinding()
                val branch = binding.defaultBranch ?: github.inspectRepository(binding.id).defaultBranch
                val revision = github.resolveRevision(binding.id, branch)
                var pushed = 0
                var pulled = 0
                val conflicts = mutableListOf<String>()
                val pendingGalaxies = mutableListOf<suspend () -> Unit>()
                for (category in policy.categories) {
                    fun permitted() = store.settingsFlow.value.memorySync[library] == policy && policy.permits(LocalDateTime.now().hour)
                    if (!permitted()) break
                    home.requireCapability(DaddyCapability.MEMORY_READ)
                    val root = "${policy.root(library)}/${category.label}"
                    val remoteFiles = github.listSyncFiles(binding.id, root, revision)
                    val entries = when (category) {
                        MemorySyncCategory.LEDGER -> ledgers.getFiles(library).associate { it.path.trimStart('/') to it.content }
                        MemorySyncCategory.ATOMS -> atoms.getAtoms(library).filter { it.sourceKind != "MARKDOWN" }
                            .associate { "${it.id}.json" to encoded(it) }
                        MemorySyncCategory.GALAXIES -> galaxies.observe(library).first()
                            .filter(::memoryGalaxyEligibleForV1Sync)
                            .associate { "${it.id}.json" to encoded(it) }
                    }
                    for (file in entries.keys + remoteFiles.keys) {
                        if (!permitted()) break
                        if (category == MemorySyncCategory.LEDGER && MemoryFile.normalizePath(file) != "/$file") continue
                        if (category != MemorySyncCategory.LEDGER && ('/' in file || !file.endsWith(".json"))) continue
                        val path = "$root/$file"
                        val legacyKey = "${binding.id}/${binding.pathPrefix.orEmpty()}/$branch/$path"
                        val key = if (policy.directory == null) legacyKey else "$library/$legacyKey"
                        val content = entries[file]
                        val local = content?.let(::gitBlobId)
                        val remote = remoteFiles[file]
                        val oldRemote = checkpoints.getString(key, null)
                        val oldLocal = checkpoints.getString("local/$key", oldRemote)
                        fun record(localHash: String?, remoteHash: String?) {
                            check(checkpoints.edit().putString(key, remoteHash).putString("local/$key", localHash).commit())
                        }
                        when (memorySyncAction(oldLocal, oldRemote, local, remote)) {
                            MemorySyncAction.CONFLICT -> conflicts.add(path)
                            MemorySyncAction.PUSH -> {
                                home.requireCapability(DaddyCapability.MEMORY_READ)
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
                                            val saved = applyDownload(library, category, file, content, data.text)
                                            if (saved == null) conflicts.add(path) else {
                                                record(gitBlobId(saved), remote)
                                                pulled++
                                            }
                                        }
                                    }
                                }
                                // Memberships can refer to atoms downloaded later in the user's priority order.
                                if (category == MemorySyncCategory.GALAXIES) pendingGalaxies.add(download) else download()
                            }
                            MemorySyncAction.IDENTICAL -> if (oldLocal != local || oldRemote != remote) record(local, remote)
                        }
                    }
                }
                pendingGalaxies.forEach { it() }
                val state = "上传 $pushed 项 · 下载 $pulled 项" +
                    if (conflicts.isEmpty()) "" else " · ${conflicts.size} 项待核对：${conflicts.first()}"
                checkpoints.edit().putString("status/$library", "${LocalDateTime.now().withNano(0)} · $state").apply()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                checkpoints.edit().putString("status/$library", "待同步 · ${e.message.orEmpty().take(180)}").apply()
                failed = true
            }
        }
        if (failed) Result.retry() else Result.success()
    }

    private suspend fun applyDownload(
        library: String, category: MemorySyncCategory, file: String, expected: String?, text: String,
    ): String? {
        if (category == MemorySyncCategory.LEDGER) {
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
                val galaxy = JsonInstant.decodeFromString<MemoryGalaxy>(text).copy(memoryId = library)
                require(galaxy.id == id && galaxy.name.isNotBlank())
                val dao = db.memoryGalaxyDao()
                val row = dao.getGalaxy(id)
                require(row == null || row.memoryId == library)
                val members = dao.getMembershipsForGalaxy(id).associateBy { it.atomId }
                val local = row?.let {
                    encoded(
                        MemoryGalaxy(
                            it.id, library, it.name, it.description, it.colorKey,
                            it.createdByActorId, it.createdAt, it.updatedAt, members.keys,
                            it.seedKey, it.status, it.lockLevel, it.revision,
                        )
                    )
                }
                if (local != expected || galaxy.atomIds.any { atoms.getAtom(library, it) == null }) return@withTransaction null
                dao.upsertGalaxy(
                    if (row == null) {
                        MemoryGalaxyEntity(
                            id = id,
                            memoryId = library,
                            name = galaxy.name,
                            description = galaxy.description,
                            colorKey = galaxy.colorKey,
                            createdByActorId = galaxy.createdByActorId,
                            createdAt = galaxy.createdAt,
                            updatedAt = galaxy.updatedAt,
                            status = "REVIEW",
                            origin = "LEGACY_TOOL",
                        )
                    } else {
                        row.copy(
                            name = galaxy.name,
                            description = galaxy.description,
                            colorKey = galaxy.colorKey,
                            createdByActorId = galaxy.createdByActorId,
                            createdAt = galaxy.createdAt,
                            updatedAt = galaxy.updatedAt,
                        )
                    }
                )
                (members.keys - galaxy.atomIds).forEach { dao.deleteMembership(id, it) }
                (galaxy.atomIds - members.keys).forEach {
                    dao.insertMembership(
                        MemoryGalaxyMembershipEntity(
                            galaxyId = id,
                            atomId = it,
                            addedByActorId = galaxy.createdByActorId,
                            createdAt = galaxy.updatedAt,
                            updatedAt = galaxy.updatedAt,
                        )
                    )
                }
                encoded(galaxy)
            }
        }
    }
}
