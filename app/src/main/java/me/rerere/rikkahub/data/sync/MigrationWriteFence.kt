package me.rerere.rikkahub.data.sync

import android.content.Context
import android.os.FileObserver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap
import java.util.Collections
import android.system.Os
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import me.rerere.rikkahub.data.runtime.ModelAttemptStatus
import me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus
import me.rerere.rikkahub.data.runtime.RuntimePersistedState
import me.rerere.rikkahub.utils.JsonInstant
import kotlinx.serialization.Serializable

/** This is a temporary old-install capture guard, not a migration permission or a cutover. */
internal class MigrationFenceException(val reason: String) : IllegalStateException(reason)

/** Admission and freeze use the same monitor; a task either already owns a lease or cannot start.
 * No work is cancelled or silently retried. New callbacks wait for release before claiming work.
 * A process death releases every lease; the on-disk generation marker never reopens an export. */
internal class MigrationAdmission {
    private val lock = java.lang.Object()
    private var activities = 0
    private var closing: CompletableDeferred<Unit>? = null
    private var racedLocalMutation = false
    private val _capturing = MutableStateFlow(false)
    val capturing = _capturing.asStateFlow()

    inner class Activity internal constructor() : Closeable {
        private val closed = AtomicBoolean(false)
        override fun close() {
            if (closed.compareAndSet(false, true)) synchronized(lock) {
                check(activities > 0)
                activities--
            }
        }
    }

    inner class Freeze internal constructor(private val signal: CompletableDeferred<Unit>) : Closeable {
        private val closed = AtomicBoolean(false)
        override fun close() {
            if (closed.compareAndSet(false, true)) synchronized(lock) {
                check(closing === signal)
                closing = null
                racedLocalMutation = false
                _capturing.value = false
                lock.notifyAll()
                signal.complete(Unit)
            }
        }
    }

    suspend fun enter(): Activity {
        while (true) {
            currentCoroutineContext().ensureActive()
            val pending = synchronized(lock) {
                val current = closing
                if (current == null) {
                    activities++
                    return Activity()
                }
                current
            }
            pending.await()
        }
    }

    /** Only called on the HTTP dispatch thread, before any transmission. No sleep-and-send race. */
    fun enterHttp(cancelled: () -> Boolean): Activity = synchronized(lock) {
        while (closing != null) {
            if (cancelled()) throw InterruptedIOException("Request cancelled before migration gate released")
            try { lock.wait(100) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Request interrupted before migration gate released")
            }
        }
        if (cancelled()) throw InterruptedIOException("Request cancelled before dispatch")
        activities++
        Activity()
    }

    /** Synchronous UI/file writes must never stall the main thread. Let the edit complete, but
     * atomically invalidate the capture from its first mutation, even when bytes later match. */
    fun enterLocalMutation(): Activity = synchronized(lock) {
        if (closing != null) racedLocalMutation = true
        activities++
        Activity()
    }

    fun localMutationRaced(): Boolean = synchronized(lock) { racedLocalMutation }

    fun freeze(): Freeze = synchronized(lock) {
        if (closing != null) throw MigrationFenceException("MIGRATION_CAPTURE_ALREADY_ACTIVE")
        if (activities != 0) throw MigrationFenceException("MIGRATION_WORK_STILL_ACTIVE")
        val signal = CompletableDeferred<Unit>()
        closing = signal
        racedLocalMutation = false
        _capturing.value = true
        Freeze(signal)
    }
}

internal object MigrationActivityGate {
    private val admission = MigrationAdmission()
    private val editorChanges = AtomicLong()
    private val inspectors = ConcurrentHashMap<UUID, () -> Boolean>()
    /** Synchronous editor mutations may not suspend; invalidate any concurrent capture. */
    fun editorChanged() { editorChanges.incrementAndGet() }
    fun editorEpoch(): Long = editorChanges.get()
    fun registerQuiescence(check: () -> Boolean): Closeable {
        val id = UUID.randomUUID()
        inspectors[id] = check
        return Closeable { inspectors.remove(id) }
    }
    fun requireQuiescentEditors() {
        if (inspectors.values.any { !it() }) throw MigrationFenceException("MIGRATION_UNFLUSHED_EDITOR_DATA")
    }
    val capturing get() = admission.capturing
    suspend fun enter() = admission.enter()
    fun enterHttp(cancelled: () -> Boolean) = admission.enterHttp(cancelled)
    fun freeze() = admission.freeze()
    fun localMutationRaced() = admission.localMutationRaced()
    fun beginLocalMutation() = admission.enterLocalMutation()
    inline fun <T> withLocalMutation(block: () -> T): T = beginLocalMutation().use { block() }
    suspend inline fun <T> withActivity(block: () -> T): T = enter().use { block() }
}

/** History evidence only: no id in this list grants permission to restart a task on a new install. */
@Serializable
internal data class MigrationRuntimeDisposition(
    val taskId: String,
    val oldStatus: String,
    val attemptIds: List<String>,
    val needsManualReconciliation: Boolean,
    val activation: String = "NEVER_REPLAY_FROM_MIGRATION",
)

internal fun migrationDispositions(state: RuntimePersistedState): List<MigrationRuntimeDisposition> {
    if (state.tasks.map { it.taskId }.toSet().size != state.tasks.size ||
        state.attempts.map { it.id }.toSet().size != state.attempts.size) {
        throw MigrationFenceException("MIGRATION_RUNTIME_DUPLICATE_ID")
    }
    val grouped = state.attempts.groupBy { it.taskId }
    val terminal = setOf(RuntimeExecutionStatus.COMPLETED, RuntimeExecutionStatus.FAILED, RuntimeExecutionStatus.CANCELLED)
    val tasks = state.tasks.map { task ->
        val attempts = grouped[task.taskId].orEmpty()
        MigrationRuntimeDisposition(task.taskId, task.status.name, attempts.map { it.id },
            task.status !in terminal || task.activeToolLease != null || task.currentAttemptId != null ||
                attempts.any { it.status == ModelAttemptStatus.RUNNING })
    }
    // Even an attempt that lost its parent cannot be promoted to a runnable task.
    return tasks + grouped.filterKeys { id -> tasks.none { it.taskId == id } }.map { (id, attempts) ->
        MigrationRuntimeDisposition(id, "MISSING_PARENT", attempts.map { it.id }, true)
    }
}

/** Exact local capture coverage. Per-domain completeness must be established by the caller's
 * independently enumerated expected inputs, not inferred from how many files happened to copy. */
@Serializable
internal data class MigrationLocalInputCoverage(
    val stableLocalInventory: Boolean,
    val editorsQuiescent: Boolean,
    val databaseSnapshotStaged: Boolean,
    val declaredRawInputs: Int,
    val verifiedRawInputs: Int,
    val missingRequiredRawInputs: Int,
    val unclaimedLocalFiles: Int,
    val scopeComplete: Boolean,
    val scope: String = "DECLARED_LOCAL_INPUTS_ONLY",
    val missingCoverage: List<String>,
)

@Serializable
internal data class MigrationFenceProof(
    val generation: String,
    val startedAt: Long,
    val validatedAt: Long,
    val monitoredPaths: Int,
    val stagedFiles: Int,
    val dispositions: List<MigrationRuntimeDisposition>,
    val localInputs: MigrationLocalInputCoverage,
    /** Never represent the cooperative guards as proof of all writers or an external cutoff. */
    val allWritersProven: Boolean = false,
    val limitations: List<String> = listOf(
        "LOCAL_STAGED_GENERATION_ONLY",
        "UNSTAGED_OR_TRANSFORMED_INPUTS_REQUIRE_DOMAIN_PROOF",
        "EXTERNAL_AND_SYSTEM_OWNED_WRITERS_NOT_FROZEN",
        "NEW_INSTALL_MUST_HOLD_ALL_OLD_OPERATIONS",
    ),
)

/** Durable on-disk marker is history, never authorization. Writes use atomic replacement. */
internal class MigrationGenerationMarker(private val directory: File) {
    private val file = android.util.AtomicFile(File(directory, "last-generation"))
    fun mark(generation: String, phase: String, now: Long) {
        check(directory.isDirectory || directory.mkdirs())
        val stream = file.startWrite()
        try {
            stream.write("$generation\n$phase\n$now\n".toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
    }
    fun phase(): String? = if (file.baseFile.exists()) {
        file.openRead().bufferedReader().use { it.readLine(); it.readLine() }
    } else null
}

/** Baseline hashes stay only in process memory. Paths and content hashes never go to diagnostics. */
internal data class MigrationFileStamp(val size: Long, val sha256: String, val modified: Long, val key: String?)

/** Path-free counters only. Size is an estimate, never proof of coverage. */
internal data class MigrationFenceProgress(
    val phase: String,
    val bytesProcessed: Long,
    val filesProcessed: Int,
    val estimatedSourceBytes: Long?,
    val stagingFreeBytes: Long,
    val captureTimeoutMs: Long?,
)

internal object MigrationWriteFence {
    private const val MIN_CAPTURE_MS = 10 * 60_000L
    private const val MAX_CAPTURE_MS = 120 * 60_000L
    private const val FREE_RESERVE_BYTES = 16 * 1024 * 1024L
    private const val FENCE_DIRECTORY = "migration-write-fence"
    private const val MAX_WATCHES = 8192
    private val EVENTS = FileObserver.MODIFY or FileObserver.ATTRIB or FileObserver.CLOSE_WRITE or
        FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.CREATE or FileObserver.DELETE or
        FileObserver.DELETE_SELF or FileObserver.MOVE_SELF

    data class Captured<T>(val value: T, val proof: MigrationFenceProof)

    internal class ProgressReporter(private val staging: File, private val callback: (MigrationFenceProgress) -> Unit) {
        private var phase = "ESTIMATE"
        private var bytes = 0L
        private var files = 0
        private var estimate: Long? = null
        private var timeout: Long? = null
        private var last = 0L
        @Synchronized fun begin(value: String) {
            phase = value; bytes = 0; files = 0; last = 0
            emit(force = true)
        }
        @Synchronized fun ensurePhase(value: String) {
            if (phase != value) begin(value)
        }
        @Synchronized fun estimated(size: Long, time: Long) {
            estimate = size; timeout = time
            emit(force = true)
        }
        @Synchronized fun advance(count: Long, file: Boolean = false) {
            bytes = (bytes + count).coerceAtLeast(bytes)
            if (file) files++
            emit(force = false)
        }
        private fun emit(force: Boolean) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (force || now - last >= 250) {
                last = now
                callback(MigrationFenceProgress(phase, bytes, files, estimate, staging.usableSpace, timeout))
            }
        }
    }

    internal class Scope internal constructor(
        val generation: String,
        private val baseline: Map<String, MigrationFileStamp>,
        private val staging: File,
        private val changed: AtomicBoolean,
        private val editorEpoch: Long,
        private val captureDatabase: (suspend (File) -> Unit)? = null,
        private val databaseSizeEstimate: Long = 0,
        private val progress: ProgressReporter? = null,
    ) {
        private val required = Collections.synchronizedSet(mutableSetOf<String>())
        private val copied = Collections.synchronizedSet(mutableSetOf<String>())
        private val verifiedTargets = ConcurrentHashMap<String, MigrationFileStamp>()
        private val databaseTarget = AtomicBoolean(false)
        val stagedFiles: Int get() = copied.size
        suspend fun checkpoint() {
            currentCoroutineContext().ensureActive()
            if (changed.get() || MigrationActivityGate.localMutationRaced() || editorEpoch != MigrationActivityGate.editorEpoch())
                throw MigrationFenceException("MIGRATION_SOURCE_CHANGED")
        }
        suspend fun expectFile(source: File): String {
            checkpoint()
            return stampOf(source).sha256
        }
        /** The exporter enumerates its expected raw source files independently before copying. */
        suspend fun declareRawInput(source: File) {
            checkpoint()
            stampOf(source)
            required += source.canonicalPath
        }
        private fun stampOf(source: File): MigrationFileStamp {
            if (Files.isSymbolicLink(source.toPath())) throw MigrationFenceException("MIGRATION_SOURCE_ALIAS")
            return baseline[source.canonicalPath] ?: throw MigrationFenceException("MIGRATION_UNMONITORED_SOURCE")
        }
        suspend fun verifyCopiedFile(source: File, staged: File) = withContext(Dispatchers.IO) {
            checkpoint()
            val expected = stampOf(source)
            requireStaged(staged)
            progress?.ensurePhase("STAGE_RAW")
            val actual = fingerprint(staged) { count -> progress?.advance(count) }
            if (actual.size != expected.size || actual.sha256 != expected.sha256)
                throw MigrationFenceException("MIGRATION_STAGED_BYTES_CHANGED")
            declareRawInput(source)
            copied += source.canonicalPath
            verifiedTargets[staged.canonicalPath] = actual
            checkpoint()
        }
        suspend fun stageDatabaseSnapshot(target: File) = withContext(Dispatchers.IO) {
            checkpoint()
            requireStaged(target)
            if (target.exists() || !databaseTarget.compareAndSet(false, true))
                throw MigrationFenceException("MIGRATION_STAGING_EXISTS")
            try {
                requireSpace(target, databaseSizeEstimate)
                progress?.begin("STAGE_DATABASE")
                val capture = captureDatabase ?: throw MigrationFenceException("MIGRATION_DATABASE_NOT_RESERVED")
                capture(target)
                verifiedTargets[target.canonicalPath] = fingerprint(target) { count -> progress?.advance(count) }
                checkpoint()
            } catch (failure: Throwable) {
                databaseTarget.set(false)
                target.delete()
                throw failure
            }
        }
        suspend fun stageFile(source: File, target: File) = withContext(Dispatchers.IO) {
            checkpoint()
            val expected = stampOf(source)
            requireStaged(target)
            progress?.ensurePhase("STAGE_RAW")
            requireSpace(target, expected.size)
            if (target.exists()) throw MigrationFenceException("MIGRATION_STAGING_EXISTS")
            val temp = File.createTempFile("stage-", ".tmp", target.parentFile)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                source.inputStream().use { input -> FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        checkpoint()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        size += count
                        progress?.advance(count.toLong())
                    }
                    output.fd.sync()
                } }
                val sha = digest.digest().joinToString("") { "%02x".format(it) }
                if (size != expected.size || sha != expected.sha256)
                    throw MigrationFenceException("MIGRATION_STAGED_BYTES_CHANGED")
                checkpoint()
                if (!temp.renameTo(target)) throw MigrationFenceException("MIGRATION_STAGING_PUBLISH_FAILED")
                // Verify bytes during the copy, then actually re-read the final target before
                // returning proof. No additional full read of its temporary file.
                declareRawInput(source)
                copied += source.canonicalPath
                verifiedTargets[target.canonicalPath] = MigrationFileStamp(size, sha, target.lastModified(), null)
                progress?.advance(0, file = true)
            } finally { temp.delete() }
        }
        /** Called only after pre/post source comparison and while the original writer reservation
         * remains active. Detect accidental staged artifact mutation after the first copy check. */
        internal suspend fun finishLocalCoverage(): MigrationLocalInputCoverage = withContext(Dispatchers.IO) {
            checkpoint()
            progress?.begin("VERIFY_STAGED")
            verifiedTargets.forEach { (path, expected) ->
                val target = File(path)
                requireStaged(target)
                val actual = fingerprint(target) { count -> progress?.advance(count) }
                if (actual.size != expected.size || actual.sha256 != expected.sha256)
                    throw MigrationFenceException("MIGRATION_STAGED_BYTES_CHANGED")
                progress?.advance(0, file = true)
            }
            val declared = synchronized(required) { required.toSet() }
            val verified = synchronized(copied) { copied.toSet() }
            val missing = declared - verified
            val unclaimed = baseline.keys.count { !it.endsWith("/") && it !in declared }
            val reasons = buildList {
                if (!databaseTarget.get()) add("DATABASE_SNAPSHOT_NOT_ATTESTED")
                if (missing.isNotEmpty()) add("DECLARED_RAW_INPUTS_NOT_VERIFIED")
                if (unclaimed > 0) add("UNCLAIMED_INPUTS_REQUIRE_DOMAIN_INVENTORY")
            }
            checkpoint()
            MigrationLocalInputCoverage(
                true, true, databaseTarget.get(), declared.size, verified.size, missing.size,
                unclaimed,
                databaseTarget.get() && missing.isEmpty(), missingCoverage = reasons,
            )
        }
        private fun requireSpace(file: File, bytes: Long) {
            val available = file.parentFile!!.usableSpace
            if (bytes < 0 || available <= FREE_RESERVE_BYTES || bytes > available - FREE_RESERVE_BYTES)
                throw MigrationFenceException("MIGRATION_STAGING_DISK_BUDGET")
        }

        private fun requireStaged(file: File) {
            val path = file.canonicalFile.toPath()
            if (!path.startsWith(staging.canonicalFile.toPath()) || file.canonicalFile == staging.canonicalFile ||
                Files.isSymbolicLink(file.toPath()) || !file.parentFile!!.isDirectory) {
                throw MigrationFenceException("MIGRATION_STAGING_OUTSIDE_PRIVATE_CACHE")
            }
        }
    }

    /** Freeze guarded activity; independently reserve the actual SQLite writer connection, then
     * watch and hash durable local stores before and after staging. The callback must produce
     * private staged artifacts only. It must not invoke live writers, network, or publish a ZIP.
     * On any exception/cancel/timeout no proof is returned. Keep the old app usable in finally. */
    suspend fun <T> withFrozenSnapshot(
        context: Context,
        database: AppDatabase,
        settingsStore: SettingsStore,
        onProgress: (MigrationFenceProgress) -> Unit = {},
        capture: suspend (Scope) -> T,
    ): Captured<T> {
        settingsStore.awaitLoaded()
        val progress = ProgressReporter(context.cacheDir, onProgress)
        val databasePath = withContext(Dispatchers.IO) { database.openHelper.writableDatabase.path }
            ?: throw MigrationFenceException("MIGRATION_DATABASE_NOT_FILE_BACKED")
        val primary = File(databasePath).canonicalFile
        val lockDirectory = File(context.noBackupFilesDir, FENCE_DIRECTORY)
        // Metadata-only estimate before locking the source. This estimate does not authorize
        // a partial archive and may be stale by the time actual capture begins.
        progress.begin("ESTIMATE")
        val estimatedFiles = estimate(durableRoots(context), exclusions(context, primary, lockDirectory), progress)
        val estimatedBytes = (estimatedFiles + primary.length() + File(primary.path + "-wal").length())
            .coerceAtLeast(estimatedFiles)
        val timeout = (MIN_CAPTURE_MS + (estimatedBytes / (512 * 1024L)).coerceAtMost(MAX_CAPTURE_MS / 1000) * 1000)
            .coerceAtMost(MAX_CAPTURE_MS)
        progress.estimated(estimatedBytes, timeout)
        val executor = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "migration-capture") }
        return executor.asCoroutineDispatcher().use { dispatcher ->
            withContext(dispatcher) {
                withTimeout(timeout) {
                    if (!lockDirectory.isDirectory && !lockDirectory.mkdirs())
                        throw MigrationFenceException("MIGRATION_MARKER_UNAVAILABLE")
                    RandomAccessFile(File(lockDirectory, "lock"), "rw").use { file ->
                        val lock = try { file.channel.tryLock() } catch (_: java.nio.channels.OverlappingFileLockException) { null }
                            ?: throw MigrationFenceException("MIGRATION_CAPTURE_ALREADY_ACTIVE")
                        lock.use {
                            MigrationActivityGate.freeze().use {
                                captureLocked(context, database, settingsStore, lockDirectory, progress, capture)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun <T> captureLocked(context: Context, database: AppDatabase, settingsStore: SettingsStore,
        lockDirectory: File, progress: ProgressReporter, capture: suspend (Scope) -> T): Captured<T> {
        val started = System.currentTimeMillis()
        val generation = UUID.randomUUID().toString()
        val marker = MigrationGenerationMarker(lockDirectory)
        marker.mark(generation, "CAPTURING", started)
        var validated = false
        val watches = ArrayList<FileObserver>()
        try {
            // Open the Room database before reserving its writer; initialization can itself write.
            val databasePath = database.openHelper.writableDatabase.path
                ?: throw MigrationFenceException("MIGRATION_DATABASE_NOT_FILE_BACKED")
            val primary = File(databasePath).canonicalFile
            if (!primary.isFile) throw MigrationFenceException("MIGRATION_DATABASE_NOT_FILE_BACKED")
            MigrationActivityGate.requireQuiescentEditors()
            val editorEpoch = MigrationActivityGate.editorEpoch()
            val changed = AtomicBoolean(false)
            val excluded = exclusions(context, primary, lockDirectory)
            val roots = durableRoots(context)
            val configuration = SQLiteConfiguration.configure(context,
                SQLiteDatabaseConfiguration(primary.absolutePath,
                    SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING))
            val captured = SQLiteDatabase.openDatabase(configuration, null) {
                throw MigrationFenceException("MIGRATION_DATABASE_CORRUPT")
            }.use { reserved ->
                // Reserved WAL writer excludes another transaction while allowing Room's VACUUM
                // snapshot read on a separate connection. Never call setTransactionSuccessful.
                // This dedicated dispatcher keeps begin/end on the same SQLite thread.
                reserved.query("PRAGMA busy_timeout=1000").use { it.moveToFirst() }
                reserved.beginTransactionNonExclusive()
                try {
                    val inodeBefore = Os.stat(primary.absolutePath).let { it.st_dev to it.st_ino }
                    progress.begin("HASH_BEFORE")
                    val baseline = scan(roots, excluded, changed, watches, watch = true, progress = progress)
                    val settingsBefore = settingsStore.awaitLoaded()
                    val scope = Scope(generation, baseline, context.cacheDir, changed, editorEpoch, captureDatabase = { target ->
                        DatabaseBackup.createFileSnapshot(context, primary, target)
                        val config = SQLiteConfiguration.configure(context,
                            SQLiteDatabaseConfiguration(target.absolutePath, SQLiteDatabase.OPEN_READONLY))
                        SQLiteDatabase.openDatabase(config, null, null).use { snapshot ->
                            snapshot.query("PRAGMA quick_check").use { cursor ->
                                if (!cursor.moveToFirst() || cursor.getString(0) != "ok")
                                    throw MigrationFenceException("MIGRATION_STAGED_DATABASE_INVALID")
                            }
                        }
                    }, databaseSizeEstimate = primary.length(), progress = progress)
                    val dispositions = readRuntime(context)
                    scope.checkpoint()
                    progress.begin("STAGE_RAW")
                    val value = capture(scope)
                    scope.checkpoint()
                    progress.begin("HASH_AFTER")
                    val after = scan(roots, excluded, changed, watches, watch = false, progress = progress)
                    val inodeAfter = Os.stat(primary.absolutePath).let { it.st_dev to it.st_ino }
                    MigrationActivityGate.requireQuiescentEditors()
                    if (baseline != after || settingsBefore != settingsStore.awaitLoaded() || inodeBefore != inodeAfter ||
                        dispositions != readRuntime(context)) throw MigrationFenceException("MIGRATION_SOURCE_CHANGED")
                    val localCoverage = scope.finishLocalCoverage()
                    val safe = System.currentTimeMillis()
                    val proof = MigrationFenceProof(generation, started, safe, baseline.size, scope.stagedFiles, dispositions, localCoverage)
                    Captured(value, proof)
                } finally { reserved.endTransaction() }
            }
            // Publication remains in the guarded process. The marker is only an audit record;
            // success here can never make any staged file or old task externally runnable.
            currentCoroutineContext().ensureActive()
            if (changed.get() || MigrationActivityGate.localMutationRaced() || editorEpoch != MigrationActivityGate.editorEpoch())
                throw MigrationFenceException("MIGRATION_SOURCE_CHANGED")
            marker.mark(generation, "VALIDATED_LOCAL", captured.proof.validatedAt)
            progress.begin("VALIDATED_LOCAL")
            validated = true
            return captured
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: MigrationFenceException) { throw e }
        catch (_: Exception) { throw MigrationFenceException("MIGRATION_CAPTURE_FAILED_OR_BUSY") }
        finally {
            watches.forEach { it.stopWatching() }
            // No proof survives an interrupted generation as a runnable plan. Leave a small
            // durable disposition marker for diagnosis; never copy it into a migration archive.
            if (!validated) runCatching { marker.mark(generation, "ABORTED", System.currentTimeMillis()) }
        }
    }

    private fun readRuntime(context: Context): List<MigrationRuntimeDisposition> {
        val file = File(context.noBackupFilesDir, "runtime/runtime-state.json")
        if (!file.exists()) return emptyList()
        return try {
            migrationDispositions(JsonInstant.decodeFromString<RuntimePersistedState>(file.readText(Charsets.UTF_8)))
        } catch (_: Exception) { throw MigrationFenceException("MIGRATION_RUNTIME_EVIDENCE_UNREADABLE") }
    }

    private fun durableRoots(context: Context): List<File> = (listOf(context.dataDir) +
        context.getExternalFilesDirs(null).filterNotNull().filter { it.exists() } +
        context.externalMediaDirs.filter { it.exists() }).map { it.canonicalFile }.distinct().let { all ->
        all.filter { root -> all.none { other -> other != root && root.toPath().startsWith(other.toPath()) } }
    }

    /** Cache and Android's ephemeral or derived OS state is not a portable business input. */
    private fun exclusions(context: Context, primary: File, marker: File): Set<String> = setOf(
        context.cacheDir.canonicalPath, context.codeCacheDir.canonicalPath,
        File(context.dataDir, "app_webview").canonicalPath,
        File(context.dataDir, "lib").canonicalPath,
        marker.canonicalPath, primary.canonicalPath,
        primary.canonicalPath + "-wal", primary.canonicalPath + "-shm", primary.canonicalPath + "-journal",
    ) + listOf(context.noBackupFilesDir, context.getDatabasePath("androidx.work.workdb").parentFile!!).flatMap { dir ->
        listOf("", "-wal", "-shm", "-journal").map { suffix -> File(dir, "androidx.work.workdb$suffix").canonicalPath }
    }

    private fun excludedPath(file: File, excluded: Set<String>): Boolean =
        excluded.any { path -> file.absolutePath == path || file.absolutePath.startsWith("$path/") }

    private suspend fun estimate(roots: List<File>, excluded: Set<String>, progress: ProgressReporter): Long =
        withContext(Dispatchers.IO) {
            var bytes = 0L
            var directories = 0
            suspend fun visit(file: File) {
                currentCoroutineContext().ensureActive()
                if (excludedPath(file, excluded)) return
                if (Files.isSymbolicLink(file.toPath())) throw MigrationFenceException("MIGRATION_SOURCE_ALIAS")
                if (file.isDirectory) {
                    if (++directories > MAX_WATCHES) throw MigrationFenceException("MIGRATION_WATCH_LIMIT")
                    val children = file.listFiles() ?: throw MigrationFenceException("MIGRATION_SOURCE_UNREADABLE")
                    children.forEach { visit(it) }
                } else if (file.isFile) {
                    val length = file.length()
                    bytes = (bytes + length).coerceAtLeast(bytes)
                    progress.advance(length, file = true)
                } else throw MigrationFenceException("MIGRATION_PREFLIGHT_CHANGED_RETRY")
            }
            roots.forEach { visit(it) }
            bytes
        }

    private suspend fun scan(roots: List<File>, excluded: Set<String>, changed: AtomicBoolean,
        watches: MutableList<FileObserver>, watch: Boolean, progress: ProgressReporter): Map<String, MigrationFileStamp> =
        withContext(Dispatchers.IO) {
            val result = linkedMapOf<String, MigrationFileStamp>()
            suspend fun visit(file: File) {
                currentCoroutineContext().ensureActive()
                if (changed.get()) throw MigrationFenceException("MIGRATION_SOURCE_CHANGED")
                if (excludedPath(file, excluded)) return
                if (Files.isSymbolicLink(file.toPath())) throw MigrationFenceException("MIGRATION_SOURCE_ALIAS")
                if (file.isDirectory) {
                    if (watch) {
                        if (watches.size >= MAX_WATCHES) throw MigrationFenceException("MIGRATION_WATCH_LIMIT")
                        @Suppress("DEPRECATION") val observer = object : FileObserver(file.absolutePath, EVENTS) {
                            override fun onEvent(event: Int, path: String?) {
                                if (path == null || !excludedPath(File(file, path), excluded)) changed.set(true)
                            }
                        }
                        observer.startWatching()
                        watches += observer
                    }
                    // Directories, even empty ones, participate in generation comparison.
                    result[file.canonicalPath + "/"] = MigrationFileStamp(-1, "", 0, null)
                    val children = file.listFiles() ?: throw MigrationFenceException("MIGRATION_SOURCE_UNREADABLE")
                    children.sortedBy { it.name }.forEach { visit(it) }
                } else if (file.isFile) {
                    result[file.canonicalPath] = fingerprint(file) { count -> progress.advance(count) }
                    progress.advance(0, file = true)
                } else throw MigrationFenceException("MIGRATION_SOURCE_UNREADABLE")
            }
            roots.forEach { visit(it) }
            currentCoroutineContext().ensureActive()
            if (changed.get()) throw MigrationFenceException("MIGRATION_SOURCE_CHANGED")
            result
        }

    private suspend fun fingerprint(file: File, onBytes: (Long) -> Unit = {}): MigrationFileStamp {
        fun attributes() = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        val first = attributes()
        if (!first.isRegularFile || first.isSymbolicLink) throw MigrationFenceException("MIGRATION_SOURCE_ALIAS")
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                digest.update(buffer, 0, count)
                onBytes(count.toLong())
            }
        }
        val last = attributes()
        if (bytes != first.size() || bytes != last.size() || first.lastModifiedTime() != last.lastModifiedTime() ||
            first.fileKey() != last.fileKey()) throw MigrationFenceException("MIGRATION_SOURCE_CHANGED")
        return MigrationFileStamp(bytes, digest.digest().joinToString("") { "%02x".format(it) },
            last.lastModifiedTime().toMillis(), last.fileKey()?.toString())
    }
}
