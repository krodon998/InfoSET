package me.rerere.rikkahub.data.sync

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.migration.SettingsJsonMigrator
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.MediaCreationFiles
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Shared archive format and restore lifecycle for local, WebDAV and S3 backups. */
internal data class BackupContentFingerprint(
    val appId: String,
    val bytes: Long,
    val sha256: String,
)

class BackupManager(
    private val context: Context,
    private val database: AppDatabase,
    private val settingsStore: SettingsStore,
    private val json: Json,
) {
    private val restoreMutex = Mutex()
    private val backupKeys = BackupRecoveryKeyStore(context)

    suspend fun createBackup(includeDatabase: Boolean, includeFiles: Boolean): File =
        createBackup(BackupSelection.legacy(includeDatabase, includeFiles))

    suspend fun createBackup(selection: BackupSelection, progress: (String) -> Unit = {}): File = withContext(Dispatchers.IO) {
        val safeSelection = selection.validated()
        progress("检查备份范围")
        val recoveryCode = backupKeys.read()
        val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
        val archive = File.createTempFile("backup_${timestamp}_", ".zip", context.cacheDir)
        val staging = Files.createTempDirectory(context.cacheDir.toPath(), "backup-").toFile()
        try {
            val settings = settingsStore.awaitLoaded()
            var schemaVersion: Int? = null
            ZipOutputStream(ProtectedBackupArchive.output(archive, recoveryCode)).use { zip ->
                if (BackupCategory.SETTINGS in safeSelection.categories) {
                    zip.putNextEntry(ZipEntry("settings.json"))
                    val settingsJson = json.encodeSettings(settings, settingsStore.launchCountFlow.first())
                    zip.write(settingsJson.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                if (BackupCategory.APP_DATA in safeSelection.categories) {
                    progress("拍摄数据库快照")
                    val snapshot = File(staging, SQLiteConfiguration.DATABASE_NAME)
                    createDatabaseSnapshot(snapshot)
                    progress("整理与校验备份数据")
                    val export = if (safeSelection.isAllApps) {
                        File(staging, "full-export.db").also {
                            schemaVersion = SelectiveDatabaseRestore.exportWholeDatabase(context, snapshot, it)
                        }
                    } else {
                        schemaVersion = SelectiveDatabaseRestore.snapshotSchemaVersion(context, snapshot)
                        File(staging, "selected-export.db").also {
                            SelectiveDatabaseRestore.exportSelectedApps(context, snapshot, it, safeSelection.appIds)
                        }
                    }
                    progress("封装数据库")
                    addFile(zip, export, DatabaseBackup.ARCHIVE_DATABASE)
                }
                if (BackupCategory.FILES in safeSelection.categories) {
                    var copied = 0
                    progress("保存本地附件")
                    for (folder in ATTACHMENT_FOLDERS) {
                        val directory = File(context.filesDir, folder)
                        val files = if (folder in NESTED_ATTACHMENT_FOLDERS) {
                            directory.walkTopDown().asSequence()
                        } else {
                            directory.listFiles().orEmpty().asSequence()
                        }
                        for (file in files.filter { it.isFile }) {
                            currentCoroutineContext().ensureActive()
                            // A media result still being downloaded is incomplete and gets renamed when it finishes.
                            if (folder == FileFolders.MEDIA_CREATION &&
                                file.name.endsWith(MediaCreationFiles.PARTIAL_SUFFIX)
                            ) {
                                continue
                            }
                            val relative = file.relativeTo(directory).invariantSeparatorsPath
                            PendingRestore.resolveInside(directory, relative)
                            addFile(zip, file, "$folder/$relative")
                            copied++
                            if (copied % 16 == 0) progress("已封装 $copied 个附件")
                        }
                    }
                }
                progress("写入备份清单")
                zip.putNextEntry(ZipEntry(InfoSetBackupManifest.ARCHIVE_PATH))
                zip.write(
                    json.encodeToString(
                        InfoSetBackupManifest(
                            createdAt = System.currentTimeMillis(),
                            databaseSchemaVersion = schemaVersion,
                            selection = safeSelection,
                        )
                    ).toByteArray(Charsets.UTF_8)
                )
                zip.closeEntry()
            }
            archive
        } catch (e: Throwable) {
            archive.delete()
            // A decoder or SQLite exception can quote the failing row.
            if (BackupCategory.APP_DATA in safeSelection.categories &&
                e is Exception && e !is kotlinx.coroutines.CancellationException) {
                throw IllegalStateException(if (safeSelection.isAllApps)
                    "Could not export app data" else "Could not export selected app data")
            }
            throw e
        } finally {
            staging.deleteRecursively()
        }
    }

    internal suspend fun createMigrationPreparation(privatePass: CharArray, progress: (String) -> Unit):
        MigrationPreparationResult =
        MigrationPreparationCollector(context, database, settingsStore, json, backupKeys.read())
            .create(privatePass, progress)

    internal suspend fun fingerprintCurrentApp(appId: String): BackupContentFingerprint =
        withContext(Dispatchers.IO) {
            val selection = BackupSelection(
                categories = listOf(BackupCategory.APP_DATA),
                appIds = listOf(appId),
            ).validated()
            val staging = Files.createTempDirectory(context.cacheDir.toPath(), "fingerprint-current-").toFile()
            try {
                val snapshot = File(staging, SQLiteConfiguration.DATABASE_NAME)
                createDatabaseSnapshot(snapshot)
                val selected = File(staging, "selected.db")
                SelectiveDatabaseRestore.exportSelectedApps(context, snapshot, selected, selection.appIds)
                SelectiveDatabaseRestore.fingerprint(context, selected, appId)
            } finally {
                staging.deleteRecursively()
            }
        }

    internal suspend fun fingerprintSingleAppArchive(archive: File): BackupContentFingerprint =
        withContext(Dispatchers.IO) {
            val staging = Files.createTempDirectory(context.cacheDir.toPath(), "fingerprint-archive-").toFile()
            try {
                ProtectedBackupArchive.read(
                    archive,
                    staging,
                    backupKeys::read,
                    requireProtected = true,
                ) { zip ->
                    val manifestEntry = requireNotNull(zip.getEntry(InfoSetBackupManifest.ARCHIVE_PATH))
                    val manifest = zip.getInputStream(manifestEntry).bufferedReader().use {
                        json.decodeFromString<InfoSetBackupManifest>(it.readText())
                    }
                    val selection = manifest.selection.validated()
                    require(selection.isSingleAppExport)
                    val databaseEntry = requireNotNull(zip.getEntry(DatabaseBackup.ARCHIVE_DATABASE))
                    val extracted = File(staging, "selected.db")
                    zip.getInputStream(databaseEntry).use { input ->
                        FileOutputStream(extracted).use { output -> input.copyTo(output) }
                    }
                    SelectiveDatabaseRestore.fingerprint(context, extracted, selection.appIds.single())
                }
            } finally {
                staging.deleteRecursively()
            }
        }

    internal suspend fun inspectSingleApp(archive: File): InfoSetBackupManifest = withContext(Dispatchers.IO) {
        ProtectedBackupArchive.read(archive, context.cacheDir, backupKeys::read, requireProtected = true) { zip ->
            val entry = requireNotNull(zip.getEntry(InfoSetBackupManifest.ARCHIVE_PATH))
            require(entry.size in 1L..65536L)
            val manifest = zip.getInputStream(entry).bufferedReader().use { json.decodeFromString<InfoSetBackupManifest>(it.readText()) }
            require(manifest.selection.validated().isSingleAppExport)
            requireNotNull(zip.getEntry(DatabaseBackup.ARCHIVE_DATABASE))
            manifest
        }
    }

    suspend fun stageRestore(archive: File, includeDatabase: Boolean, includeFiles: Boolean) =
        stageRestore(archive, BackupSelection.legacy(includeDatabase, includeFiles))

    suspend fun stageRestore(archive: File, selection: BackupSelection) =
        withContext(Dispatchers.IO) {
            restoreMutex.withLock {
                val requested = selection.validated()
                val restore = pendingRestore(context)
                val staging = restore.createStagingDirectory()
                try {
                    val payload = File(staging, "payload")
                    val stagedDatabase = File(payload, "database/${SQLiteConfiguration.DATABASE_NAME}")
                    val stagedSelectiveDatabase = File(
                        payload,
                        "selective/${SQLiteConfiguration.DATABASE_NAME}",
                    )
                    val seen = mutableSetOf<String>()
                    var restoredEntries = 0
                    ProtectedBackupArchive.read(archive, staging, backupKeys::read) { zip ->
                        require(zip.getEntry(MigrationPreparationManifest.ENTRY) == null) {
                            "搬家准备包不是普通备份，不能在旧家恢复"
                        }
                        val manifest = zip.getEntry(InfoSetBackupManifest.ARCHIVE_PATH)?.let { entry ->
                            zip.getInputStream(entry).bufferedReader().use { reader ->
                                json.decodeFromString<InfoSetBackupManifest>(reader.readText())
                            }
                        }
                        val available = manifest?.selection?.validated() ?: BackupSelection(
                            categories = buildList {
                                if (zip.getEntry("settings.json") != null) add(BackupCategory.SETTINGS)
                                if (zip.getEntry(DatabaseBackup.ARCHIVE_DATABASE) != null) {
                                    add(BackupCategory.APP_DATA)
                                }
                                if (zip.entries().asSequence().any { isAttachmentOrFalse(it.name) }) {
                                    add(BackupCategory.FILES)
                                }
                            },
                        )
                        val effective = BackupSelection(
                            categories = requested.categories.filter { it in available.categories },
                            appIds = requested.appIds.filter { it in available.appIds },
                        ).validated()
                        val selectiveDatabase = BackupCategory.APP_DATA in effective.categories &&
                            !(manifest?.restoresWholeDatabase(requested) ?: effective.isAllApps)
                        val selectedDatabase = if (selectiveDatabase) {
                            stagedSelectiveDatabase
                        } else {
                            stagedDatabase
                        }
                        for (entry in zip.entries()) {
                            currentCoroutineContext().ensureActive()
                            if (entry.isDirectory) continue
                            val target = when (entry.name) {
                                InfoSetBackupManifest.ARCHIVE_PATH -> null
                                "settings.json" -> if (BackupCategory.SETTINGS in effective.categories) {
                                    File(staging, "settings.json")
                                } else {
                                    null
                                }
                                DatabaseBackup.ARCHIVE_DATABASE ->
                                    if (BackupCategory.APP_DATA in effective.categories) selectedDatabase else null
                                DatabaseBackup.WAL ->
                                    if (BackupCategory.APP_DATA in effective.categories) {
                                        File(selectedDatabase.path + "-wal")
                                    } else {
                                        null
                                    }
                                DatabaseBackup.SHM -> null // Rebuilt by SQLite; never restore shared-memory state.
                                else -> if (BackupCategory.FILES in effective.categories &&
                                    isAttachment(entry.name)
                                ) {
                                    PendingRestore.resolveInside(File(payload, "files"), entry.name)
                                } else {
                                    null
                                }
                            } ?: continue
                            require(seen.add(entry.name)) { "Duplicate backup entry: ${entry.name}" }
                            check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs()) {
                                "Cannot create backup staging directory"
                            }
                            zip.getInputStream(entry).use { input ->
                                FileOutputStream(target).use { output ->
                                    input.copyTo(output)
                                    output.fd.sync()
                                }
                            }
                            restoredEntries++
                        }
                        if (selectiveDatabase) {
                            PendingRestore.writeDurably(
                                File(staging, SELECTIVE_SELECTION_FILE),
                                json.encodeToString(effective.appIds),
                            )
                        }
                    }
                    require(restoredEntries > 0) { "No selected data found in the backup" }
                    val databaseForRestore = listOf(stagedDatabase, stagedSelectiveDatabase)
                        .firstOrNull(File::exists)
                    val databaseWal = databaseForRestore?.let { File(it.path + "-wal") }
                    require(databaseWal == null || !databaseWal.exists() || databaseForRestore?.exists() == true) {
                        "Backup WAL has no matching database"
                    }
                    if (databaseForRestore != null) {
                        DatabaseBackup.normalize(context, databaseForRestore)
                        // Reject unsupported schemas before publishing; run supported old migrations on the copy.
                        val room = AppDatabaseFactory.create(context, databaseForRestore.absolutePath)
                        try {
                            DatabaseBackup.checkpoint(room.openHelper.writableDatabase)
                        } finally {
                            room.close()
                        }
                        DatabaseBackup.removeSidecars(databaseForRestore)
                    }

                    val settingsFile = File(staging, "settings.json")
                    if (settingsFile.exists()) {
                        val migrated = SettingsJsonMigrator.migrate(settingsFile.readText())
                        val settings = json.decodeFromString<Settings>(migrated)
                        require(!settings.init) { "Backup contains uninitialized settings" }
                        // Persist the migrated value once, including generated IDs, for restart/retry consistency.
                        PendingRestore.writeDurably(
                            settingsFile,
                            json.encodeSettings(settings, json.launchCountOf(migrated))
                        )
                    }
                    currentCoroutineContext().ensureActive()
                    restore.publish(staging)
                } finally {
                    staging.deleteRecursively()
                }
            }
        }

    private fun createDatabaseSnapshot(destination: File) {
        try {
            DatabaseBackup.createSnapshot(database.openHelper.writableDatabase, destination)
        } catch (e: Exception) {
            // 迁移失败、降级安装时 Room 打不开库，应用一碰数据库就崩，只能进安全模式导出。
            // 迁移在事务里，失败会回滚，盘上还是迁移前的完整数据，直接从文件拍快照
            Log.w(TAG, "Room snapshot failed, falling back to the database file")
            check(!destination.exists() || destination.delete()) { "Cannot remove partial snapshot" }
            try {
                DatabaseBackup.createFileSnapshot(
                    context,
                    context.getDatabasePath(SQLiteConfiguration.DATABASE_NAME),
                    destination
                )
            } catch (fallback: Exception) {
                e.addSuppressed(fallback)
                throw e
            }
        }
    }

    private fun isAttachment(name: String): Boolean {
        val folder = name.substringBefore('/')
        if (folder !in ATTACHMENT_FOLDERS || '/' !in name) return false
        val relative = name.substringAfter('/')
        require(relative.isNotBlank()) { "Invalid backup attachment: $name" }
        require(folder in NESTED_ATTACHMENT_FOLDERS || '/' !in relative) { "Invalid backup attachment: $name" }
        return true
    }

    private fun isAttachmentOrFalse(name: String): Boolean =
        runCatching { isAttachment(name) }.getOrDefault(false)

    private suspend fun addFile(zip: ZipOutputStream, file: File, name: String) {
        // Already compressed attachments gain essentially nothing from a second
        // DEFLATE pass. Keep data/manifest compression and all ZIP entry formats
        // compatible with the existing reader; level 0 is still DEFLATE.
        val media = file.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp", "gif",
            "mp4", "m4a", "mp3", "aac", "ogg", "flac", "zip", "pdf", "heic", "avif")
        zip.setLevel(if (media) java.util.zip.Deflater.NO_COMPRESSION else java.util.zip.Deflater.DEFAULT_COMPRESSION)
        zip.putNextEntry(ZipEntry(name))
        val buffer = ByteArray(128 * 1024)
        file.inputStream().buffered().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val size = input.read(buffer)
                if (size < 0) break
                zip.write(buffer, 0, size)
            }
        }
        zip.closeEntry()
        zip.setLevel(java.util.zip.Deflater.DEFAULT_COMPRESSION)
    }

    companion object {
        private const val TAG = "BackupManager"
        internal const val SELECTIVE_SELECTION_FILE = "selective-selection.json"

        internal val ATTACHMENT_FOLDERS =
            listOf(
                FileFolders.UPLOAD,
                FileFolders.MOMENT_IMAGES,
                FileFolders.MOMENT_VIDEOS,
                FileFolders.AVATARS,
                FileFolders.WALLPAPERS,
                FileFolders.STICKERS,
                FileFolders.SKILLS,
                FileFolders.FONTS,
                FileFolders.MEDIA_CREATION,
            )

        /** Backed up with their subdirectories; the other folders only contain top-level files. */
        private val NESTED_ATTACHMENT_FOLDERS = setOf(FileFolders.SKILLS, FileFolders.MEDIA_CREATION)

        // 启动次数不在 Settings 里，备份文件里仍放在 settings.json 的这个字段，和旧备份保持一致
        private const val LAUNCH_COUNT_KEY = "launchCount"

        private fun Json.encodeSettings(settings: Settings, launchCount: Int): String {
            val fields = BackupSettingsProjection.export(encodeToJsonElement(settings).jsonObject) + (LAUNCH_COUNT_KEY to JsonPrimitive(launchCount))
            return encodeToString(JsonObject(fields))
        }

        // 更早的备份没有这个字段，按 0 恢复，和它还在 Settings 里时的默认值一致
        private fun Json.launchCountOf(settingsJson: String): Int =
            parseToJsonElement(settingsJson).jsonObject[LAUNCH_COUNT_KEY]?.jsonPrimitive?.intOrNull ?: 0

        private fun pendingRestore(context: Context) = PendingRestore(
            context = context,
            root = File(context.noBackupFilesDir, "backup-restore"),
            databaseFile = context.getDatabasePath(SQLiteConfiguration.DATABASE_NAME),
            filesDir = context.filesDir,
        )

        /** Must finish before Koin, Room, SettingsStore or any background consumers are initialized. */
        suspend fun applyPendingRestore(context: Context, json: Json): Boolean = withContext(Dispatchers.IO) {
            pendingRestore(context).apply { settingsJson ->
                SettingsStore.restoreBeforeInitialization(
                    context = context,
                    settings = json.decodeFromString<Settings>(settingsJson),
                    launchCount = json.launchCountOf(settingsJson),
                )
            }
        }
    }
}
