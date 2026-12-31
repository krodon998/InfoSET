package me.rerere.rikkahub.data.files

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.core.net.toFile
import androidx.core.net.toUri
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.common.android.Logging
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.db.entity.ManagedFileEntity
import me.rerere.rikkahub.data.repository.FilesRepository
import me.rerere.rikkahub.utils.exportImage
import me.rerere.rikkahub.utils.exportImageFile
import me.rerere.rikkahub.utils.getActivity
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class FilesManager(
    private val context: Context,
    private val repository: FilesRepository,
    private val appScope: AppScope,
) {
    companion object {
        private const val TAG = "FilesManager"
    }

    suspend fun saveManagedFromUri(
        folder: String,
        uri: Uri,
        displayName: String? = null,
        mimeType: String? = null,
    ): ManagedFileEntity = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val video = folder == FileFolders.MOMENT_VIDEOS
            if (video) {
                require(uri.scheme == "content" && !uri.authority.isNullOrBlank())
                require(getFileMimeType(uri) == "video/mp4")
            }
            val resolvedName = if (video) "此刻视频.mp4" else displayName ?: getFileNameFromUri(uri) ?: "file"
            val resolvedMime = if (video) "video/mp4" else mimeType ?: getFileMimeType(uri) ?: "application/octet-stream"
            val target = createTargetFile(folder, resolvedName, resolvedMime)
            if (video) check(MomentVideoStorage.owns(context.filesDir, buildRelativePath(folder, target)))
            val temporary = File.createTempFile("managed-import-", ".part", context.cacheDir)
            try {
                val stream = requireNotNull(context.contentResolver.openInputStream(uri)) { "Source cannot be opened" }
                stream.use { input ->
                    if (video) {
                        MomentVideoStorage.stage(input, temporary)
                        val extractor = android.media.MediaExtractor()
                        try {
                            extractor.setDataSource(temporary.absolutePath)
                            require((0 until extractor.trackCount).any { track ->
                                val format = extractor.getTrackFormat(track)
                                val transfer = android.media.MediaFormat.KEY_COLOR_TRANSFER
                                format.getString(android.media.MediaFormat.KEY_MIME) == "video/avc" &&
                                    (!format.containsKey(transfer) || format.getInteger(transfer) !in setOf(
                                        android.media.MediaFormat.COLOR_TRANSFER_ST2084, android.media.MediaFormat.COLOR_TRANSFER_HLG,
                                    ))
                            }) { "Expected an SDR H.264 video track" }
                        } finally {
                            extractor.release()
                        }
                    } else temporary.outputStream().use { output -> input.copyTo(output) }
                }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                withContext(kotlinx.coroutines.NonCancellable) {
                    check(temporary.renameTo(target)) { "Could not store managed file" }
                    try {
                        createManagedFileEntity(
                            folder = folder, file = target, displayName = resolvedName, mimeType = resolvedMime,
                        )
                    } catch (error: Exception) {
                        target.delete()
                        throw error
                    }
                }
            } finally {
                temporary.delete()
            }
        }
    }

    suspend fun saveManagedFromBytes(
        folder: String,
        bytes: ByteArray,
        displayName: String,
        mimeType: String = "application/octet-stream",
    ): ManagedFileEntity = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val target = createTargetFile(folder, displayName, mimeType)
            target.writeBytes(bytes)
            createManagedFileEntity(
                folder = folder,
                file = target,
                displayName = displayName,
                mimeType = mimeType,
            )
        }
    }

    suspend fun saveManagedText(
        folder: String,
        text: String,
        displayName: String = "pasted_text.txt",
        mimeType: String = "text/plain",
    ): ManagedFileEntity = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val target = createTargetFile(folder, displayName, mimeType)
            target.writeText(text)
            createManagedFileEntity(
                folder = folder,
                file = target,
                displayName = displayName,
                mimeType = mimeType,
            )
        }
    }

    fun observe(folder: String = FileFolders.UPLOAD): Flow<List<ManagedFileEntity>> =
        repository.listByFolder(folder)

    suspend fun list(folder: String = FileFolders.UPLOAD): List<ManagedFileEntity> =
        repository.listByFolder(folder).first()

    suspend fun get(id: Long): ManagedFileEntity? = repository.getById(id)

    fun observeByRelativePath(relativePath: String) = repository.observeByPath(relativePath)

    suspend fun getByRelativePath(relativePath: String): ManagedFileEntity? = repository.getByPath(relativePath)

    fun getFile(entity: ManagedFileEntity): File =
        File(context.filesDir, entity.relativePath)

    /**
     * Copies a managed asset into another ownership folder.
     * Sticker messages use this to own an upload copy while the reusable source remains in STICKERS.
     */
    suspend fun copyManagedFile(
        source: ManagedFileEntity,
        targetFolder: String,
    ): ManagedFileEntity = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val sourceFile = getFile(source)
            require(sourceFile.isFile) { "Managed source file is missing: ${source.relativePath}" }
            val target = createTargetFile(targetFolder, source.displayName, source.mimeType)
            sourceFile.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            createManagedFileEntity(
                folder = targetFolder,
                file = target,
                displayName = source.displayName,
                mimeType = source.mimeType,
            )
        }
    }

    fun createManagedFilesByContents(folder: String, uris: List<Uri>): List<Uri> {
        val migrationLease = me.rerere.rikkahub.data.sync.MigrationActivityGate.beginLocalMutation()
        try {
            val newUris = mutableListOf<Uri>()
            val dir = context.filesDir.resolve(folder)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            uris.forEach { uri ->
                runCatching {
                    val sourceName = getFileNameFromUri(uri) ?: uri.lastPathSegment ?: "file"
                    val sourceMime = getFileMimeType(uri)
                    val fileName = buildUuidFileName(displayName = sourceName, mimeType = sourceMime)
                    val file = dir.resolve(fileName)
                    if (!file.exists()) {
                        file.createNewFile()
                    }
                    val inputStream = context.contentResolver.openInputStream(uri)
                        ?: error("Failed to open input stream for $uri")
                    inputStream.use { input ->
                        file.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    val guessedMime = sourceMime ?: guessMimeType(file, sourceName)
                    trackManagedFile(
                        folder = folder,
                        file = file,
                        displayName = sourceName,
                        mimeType = guessedMime
                    )
                    newUris.add(file.toUri())
                }.onFailure {
                    it.printStackTrace()
                    Log.e(TAG, "createManagedFilesByContents: Failed to save file from $uri", it)
                    Logging.log(
                        TAG,
                        "createManagedFilesByContents: Failed to save file from $uri ${it.message} | ${it.stackTraceToString()}"
                    )
                }
            }
            return newUris
        } finally { migrationLease.close() }
    }

    fun createChatFilesByContents(uris: List<Uri>): List<Uri> =
        createManagedFilesByContents(FileFolders.UPLOAD, uris)

    fun createAvatarFilesByContents(uris: List<Uri>): List<Uri> =
        createManagedFilesByContents(FileFolders.AVATARS, uris)

    suspend fun reclassifyLegacyAvatars(activeAvatarUrl: String?) = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val activePath = activeAvatarUrl
                ?.takeIf { it.startsWith("file:") }
                ?.let { runCatching { Uri.parse(it).toFile() }.getOrNull() }
                ?.let { FileUtils.getRelativePathInFilesDir(context.filesDir, it) }
            // A chat crop, wallpaper and historical avatar can all have the same filename prefix.
            // Undo the old inference without deleting or moving the user's chat files.
            repository.listByFolder(FileFolders.AVATARS).first()
                .filter { it.relativePath.startsWith(FileFolders.UPLOAD + "/") && it.relativePath != activePath }
                .forEach { repository.update(it.copy(folder = FileFolders.UPLOAD)) }
            repository.listByFolder(FileFolders.UPLOAD).first()
                .filter { entity -> entity.mimeType.startsWith("image/") && entity.relativePath == activePath }
                .forEach { entity -> repository.update(entity.copy(folder = FileFolders.AVATARS)) }
        }
    }

    suspend fun forgetProfileImage(id: Long) = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val row = repository.getById(id) ?: return@withContext
            if (row.folder != FileFolders.AVATARS) return@withContext
            val root = File(context.filesDir,FileFolders.AVATARS).canonicalFile
            if (getFile(row).canonicalFile.parentFile == root) delete(id)
            else repository.update(row.copy(folder = FileFolders.UPLOAD))
        }
    }

    suspend fun markAvatarUsed(id: Long) = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val avatar = repository.getById(id) ?: return@withContext
            repository.update(avatar.copy(updatedAt = System.currentTimeMillis()))
        }
    }

    fun createChatFilesByByteArrays(
        byteArrays: List<ByteArray>,
        displayName: String = "image.png",
        mimeType: String = "image/png",
    ): List<Uri> {
        val migrationLease = me.rerere.rikkahub.data.sync.MigrationActivityGate.beginLocalMutation()
        try {
            val newUris = mutableListOf<Uri>()
            val dir = context.filesDir.resolve(FileFolders.UPLOAD)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            byteArrays.forEach { byteArray ->
                val fileName = buildUuidFileName(displayName = displayName, mimeType = mimeType)
                val file = dir.resolve(fileName)
                if (!file.exists()) {
                    file.createNewFile()
                }
                val newUri = file.toUri()
                file.outputStream().use { outputStream ->
                    outputStream.write(byteArray)
                }
                trackManagedFile(
                    folder = FileFolders.UPLOAD,
                    file = file,
                    displayName = displayName,
                    mimeType = mimeType
                )
                newUris.add(newUri)
            }
            return newUris
        } finally { migrationLease.close() }
    }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun convertBase64ImagePartToLocalFile(message: UIMessage): UIMessage =
        withContext(Dispatchers.IO) {
            message.copy(
                parts = message.parts.map { part ->
                    when (part) {
                        is UIMessagePart.Image -> {
                            if (part.url.startsWith("data:image")) {
                                val sourceByteArray = Base64.decode(part.url.substringAfter("base64,").toByteArray())
                                val bitmap = BitmapFactory.decodeByteArray(sourceByteArray, 0, sourceByteArray.size)
                                val byteArray = FileUtils.compressBitmapToPng(bitmap)
                                val urls = createChatFilesByByteArrays(listOf(byteArray))
                                Log.i(
                                    TAG,
                                    "convertBase64ImagePartToLocalFile: convert base64 img to ${urls.joinToString(", ")}"
                                )
                                part.copy(
                                    url = urls.first().toString(),
                                )
                            } else {
                                part
                            }
                        }

                        else -> part
                    }
                }
            )
        }

    fun deleteChatFiles(uris: List<Uri>): Int {
        val migrationLease = me.rerere.rikkahub.data.sync.MigrationActivityGate.beginLocalMutation()
        try {
            val relativePaths = mutableSetOf<String>()
            val uploadPrefix = FileFolders.UPLOAD.trimEnd('/') + "/"
            uris.filter { it.toString().startsWith("file:") }.forEach { uri ->
                val file = runCatching { uri.toFile() }.getOrNull() ?: return@forEach
                val relative = getRelativePathInFilesDir(file) ?: return@forEach
                // Chat attachments are owned only inside the managed upload folder.
                // Never unlink an arbitrary external file:// URI supplied by imported history.
                if (!relative.startsWith(uploadPrefix)) return@forEach
                if (!file.isFile || !file.delete()) return@forEach
                relativePaths.add(relative)
            }
            if (relativePaths.isNotEmpty()) {
                val pendingRegistration = me.rerere.rikkahub.data.sync.MigrationActivityGate.beginLocalMutation()
                appScope.launch(Dispatchers.IO) {
                    relativePaths.forEach { path ->
                        repository.deleteByPath(path)
                    }
                }.invokeOnCompletion { pendingRegistration.close() }
            }
            return relativePaths.size
        } finally { migrationLease.close() }
    }

    suspend fun countChatFiles(): Pair<Int, Long> = withContext(Dispatchers.IO) {
        val dir = context.filesDir.resolve(FileFolders.UPLOAD)
        if (!dir.exists()) {
            return@withContext Pair(0, 0)
        }
        val files = dir.listFiles() ?: return@withContext Pair(0, 0)
        val count = files.size
        val size = files.sumOf { it.length() }
        Pair(count, size)
    }

    fun createChatTextFile(text: String): UIMessagePart.Document {
        val migrationLease = me.rerere.rikkahub.data.sync.MigrationActivityGate.beginLocalMutation()
        try {
            val dir = context.filesDir.resolve(FileFolders.UPLOAD)
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val fileName = buildUuidFileName(displayName = "pasted_text.txt", mimeType = "text/plain")
            val file = dir.resolve(fileName)
            file.writeText(text)
            trackManagedFile(
                folder = FileFolders.UPLOAD,
                file = file,
                displayName = "pasted_text.txt",
                mimeType = "text/plain"
            )
            return UIMessagePart.Document(
                url = file.toUri().toString(),
                fileName = "pasted_text.txt",
                mime = "text/plain"
            )
        } finally { migrationLease.close() }
    }

    fun getImagesDir(): File {
        val dir = context.filesDir.resolve("images")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun createImageFileFromBase64(base64Data: String, filePath: String): File {
        val migrationLease = me.rerere.rikkahub.data.sync.MigrationActivityGate.beginLocalMutation()
        try {
            val data = if (base64Data.startsWith("data:image")) {
                base64Data.substringAfter("base64,")
            } else {
                base64Data
            }

            val byteArray = Base64.decode(data.toByteArray())
            val file = File(filePath)
            file.parentFile?.mkdirs()
            file.writeBytes(byteArray)
            return file
        } finally { migrationLease.close() }
    }

    fun listImageFiles(): List<File> {
        val imagesDir = getImagesDir()
        return imagesDir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in listOf("png", "jpg", "jpeg", "webp") }
            ?.toList()
            ?: emptyList()
    }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun saveMessageImage(activityContext: Context, image: String) = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val activity = requireNotNull(activityContext.getActivity()) { "Activity not found" }
            when {
                image.startsWith("data:image") -> {
                    val byteArray = Base64.decode(image.substringAfter("base64,").toByteArray())
                    val bitmap = BitmapFactory.decodeByteArray(byteArray, 0, byteArray.size)
                    activityContext.exportImage(activity, bitmap)
                }

                image.startsWith("file:") -> {
                    val file = image.toUri().toFile()
                    activityContext.exportImageFile(activity, file)
                }

                image.startsWith("/") -> {
                    activityContext.exportImageFile(activity, File(image))
                }

                image.startsWith("http") -> {
                    runCatching {
                        val url = URL(image)
                        val connection = url.openConnection() as HttpURLConnection
                        connection.connect()

                        if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                            val bitmap = BitmapFactory.decodeStream(connection.inputStream)
                            activityContext.exportImage(activity, bitmap)
                        } else {
                            Log.e(
                                TAG,
                                "saveMessageImage: Failed to download image from $image, response code: ${connection.responseCode}"
                            )
                        }
                    }.getOrNull()
                }

                else -> error("Invalid image format")
            }
        }
    }

    suspend fun syncFolder(
        folder: String = FileFolders.UPLOAD,
        recursive: Boolean = false,
    ): SyncResult = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val dir = File(context.filesDir, folder)
            val diskFiles = if (dir.exists()) {
                (if (recursive) dir.walkTopDown().toList() else dir.listFiles()?.toList())
                    ?.filter { it.isFile }
                    ?: return@withContext SyncResult(inserted = 0, removed = 0)
            } else {
                emptyList()
            }

            // 磁盘 -> 数据库：补录尚未登记的文件
            var inserted = 0
            val diskRelativePaths = HashSet<String>()
            diskFiles.forEach { file ->
                val relativePath = FileUtils.getRelativePathInFilesDir(context.filesDir, file)
                    ?: return@forEach
                diskRelativePaths.add(relativePath)
                val existing = repository.getByPath(relativePath)
                if (existing == null) {
                    val now = System.currentTimeMillis()
                    val displayName = file.name
                    val mimeType = guessMimeType(file, displayName)
                    repository.insert(
                        ManagedFileEntity(
                            folder = folder,
                            relativePath = relativePath,
                            displayName = displayName,
                            mimeType = mimeType,
                            sizeBytes = file.length(),
                            createdAt = file.lastModified().takeIf { it > 0 } ?: now,
                            updatedAt = now,
                        )
                    )
                    inserted += 1
                }
            }

            // 数据库 -> 磁盘：清理文件已不存在的孤儿记录
            var removed = 0
            repository.listByFolder(folder).first().forEach { entity ->
                if (entity.relativePath !in diskRelativePaths && !getFile(entity).isFile) {
                    removed += repository.deleteByPath(entity.relativePath)
                }
            }

            SyncResult(inserted = inserted, removed = removed)
        }
    }

    /** Collection lookup only. A post reader must separately authorize the parent post and membership. */
    internal suspend fun storedMomentVideo(path: String): File? = withContext(Dispatchers.IO) {
        val row = repository.getByPath(path) ?: return@withContext null
        try {
            MomentVideoStorage.readable(context.filesDir, row)
        } catch (_: java.io.IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    fun readableMomentImage(image: ManagedFileEntity): File? {
        if (image.folder != FileFolders.MOMENT_IMAGES) return null
        val file = getFile(image)
        return try {
            val folder = File(context.filesDir.canonicalFile, FileFolders.MOMENT_IMAGES)
            if (image.relativePath != "${FileFolders.MOMENT_IMAGES}/${file.name}") return null
            file.takeIf { it.canonicalFile.parentFile == folder && it.canonicalFile.name == it.name && it.isFile && it.canRead() }
        } catch (_: java.io.IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    /** A SET gallery removal unlinks the source and leaves existing post memberships intact. */
    suspend fun removeMomentImage(image: ManagedFileEntity): Boolean = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val current = repository.getById(image.id) ?: return@withContext true
            if (current.folder != FileFolders.MOMENT_IMAGES || current.relativePath != image.relativePath) {
                return@withContext false
            }
            val directory = File(context.filesDir.canonicalFile, FileFolders.MOMENT_IMAGES)
            val file = getFile(current).canonicalFile
            if (file.parentFile != directory || current.relativePath != "${FileFolders.MOMENT_IMAGES}/${file.name}") {
                return@withContext false
            }
            if (file.exists() && (!file.isFile || !file.delete())) return@withContext false
            repository.deleteById(current.id)
            true
        }
    }

    suspend fun delete(id: Long, deleteFromDisk: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val entity = repository.getById(id) ?: return@withContext false
            if (deleteFromDisk) {
                runCatching { getFile(entity).delete() }
            }
            repository.deleteById(id) > 0
        }
    }

    /**
     * Persists the user-facing sticker order without adding another schema field.
     * Sticker rows are already ordered by createdAt DESC, so rewriting only that
     * ordering key keeps old databases and backups fully compatible.
     */
    suspend fun reorderStickers(orderedIds: List<Long>) = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val stickers = repository.listByFolder(FileFolders.STICKERS).first().associateBy { it.id }
            val base = System.currentTimeMillis() + orderedIds.size
            orderedIds.forEachIndexed { index, id ->
                stickers[id]?.let { sticker ->
                    repository.update(
                        sticker.copy(
                            createdAt = base - index,
                            updatedAt = System.currentTimeMillis(),
                        )
                    )
                }
            }
        }
    }

    suspend fun deleteAll(folder: String = FileFolders.UPLOAD): Boolean = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            val dir = File(context.filesDir, folder)
            val entries = dir.listFiles()
            if (dir.exists() && entries == null) {
                return@withContext false
            }

            var allDeletedFromDisk = true
            entries.orEmpty().forEach { entry ->
                if (!runCatching { entry.deleteRecursively() }.getOrDefault(false)) {
                    allDeletedFromDisk = false
                }
            }

            if (allDeletedFromDisk) {
                repository.deleteByFolder(folder)
                return@withContext true
            }

            repository.listByFolder(folder).first().forEach { entity ->
                if (!getFile(entity).exists()) {
                    repository.deleteById(entity.id)
                }
            }
            false
        }
    }

    suspend fun deleteOlderThan(
        folder: String = FileFolders.UPLOAD,
        cutoffMillis: Long,
    ): Boolean = withContext(Dispatchers.IO) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
            var allDeleted = true
            repository.listByFolder(folder).first()
                .filter { it.createdAt < cutoffMillis }
                .forEach { entity ->
                    val file = getFile(entity)
                    val deletedFromDisk = !file.exists() || runCatching {
                        file.deleteRecursively()
                    }.getOrDefault(false)

                    if (deletedFromDisk) {
                        if (repository.deleteById(entity.id) == 0) {
                            allDeleted = false
                        }
                    } else {
                        allDeleted = false
                    }
                }
            allDeleted
        }
    }

    private fun createTargetFile(folder: String, displayName: String, mimeType: String?): File {
        val dir = File(context.filesDir, folder)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return File(dir, FileUtils.buildUuidFileName(displayName = displayName, mimeType = mimeType))
    }

    private fun buildUuidFileName(displayName: String?, mimeType: String?): String =
        FileUtils.buildUuidFileName(displayName, mimeType)

    private suspend fun createManagedFileEntity(
        folder: String,
        file: File,
        displayName: String,
        mimeType: String,
    ): ManagedFileEntity {
        val now = System.currentTimeMillis()
        return repository.insert(
            ManagedFileEntity(
                folder = folder,
                relativePath = buildRelativePath(folder, file),
                displayName = displayName,
                mimeType = mimeType,
                sizeBytes = file.length(),
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    private fun trackManagedFile(folder: String, file: File, displayName: String, mimeType: String) {
        val relativePath = buildRelativePath(folder, file)
        val pendingRegistration = me.rerere.rikkahub.data.sync.MigrationActivityGate.beginLocalMutation()
        appScope.launch(Dispatchers.IO) {
            runCatching {
                val existing = repository.getByPath(relativePath)
                if (existing != null) {
                    return@runCatching
                }
                val now = System.currentTimeMillis()
                repository.insert(
                    ManagedFileEntity(
                        folder = folder,
                        relativePath = relativePath,
                        displayName = displayName,
                        mimeType = mimeType,
                        sizeBytes = file.length(),
                        createdAt = now,
                        updatedAt = now,
                    )
                )
            }.onFailure {
                Log.e(TAG, "trackManagedFile: Failed to track file ${file.absolutePath}", it)
                Logging.log(
                    TAG,
                    "trackManagedFile: Failed to track file ${file.absolutePath} ${it.message} | ${it.stackTraceToString()}"
                )
            }
        }.invokeOnCompletion { pendingRegistration.close() }
    }

    private fun buildRelativePath(folder: String, file: File): String =
        FileUtils.buildRelativePath(folder, file)

    private fun getRelativePathInFilesDir(file: File): String? =
        FileUtils.getRelativePathInFilesDir(context.filesDir, file)

    fun getFileNameFromUri(uri: Uri): String? =
        FileUtils.getFileNameFromUri(context, uri)

    fun getFileMimeType(uri: Uri): String? =
        FileUtils.getFileMimeType(context, uri)

    private fun guessMimeType(file: File, fileName: String): String =
        FileUtils.guessMimeType(file, fileName)
}

data class SyncResult(
    val inserted: Int,
    val removed: Int,
)

object FileFolders {
    const val MOMENT_VIDEOS = "moment_videos"
    const val MOMENT_IMAGES = "moment_images"
    const val UPLOAD = "upload"
    const val AVATARS = "avatars"
    const val WALLPAPERS = "wallpapers"
    const val STICKERS = "stickers"
    const val SKILLS = "skills"
    const val BUILTIN_SKILLS = "builtin_skills"
    const val FONTS = "fonts"
    const val TOOL_OUTPUTS = "tool_outputs"
    const val MEDIA_CREATION = "media_creation"
}

suspend fun FilesManager.saveUploadFromUri(
    uri: Uri,
    displayName: String? = null,
    mimeType: String? = null,
): ManagedFileEntity = saveManagedFromUri(
    folder = FileFolders.UPLOAD,
    uri = uri,
    displayName = displayName,
    mimeType = mimeType,
)

suspend fun FilesManager.saveUploadFromBytes(
    bytes: ByteArray,
    displayName: String,
    mimeType: String = "application/octet-stream",
): ManagedFileEntity = saveManagedFromBytes(
    folder = FileFolders.UPLOAD,
    bytes = bytes,
    displayName = displayName,
    mimeType = mimeType,
)

suspend fun FilesManager.saveUploadText(
    text: String,
    displayName: String = "pasted_text.txt",
    mimeType: String = "text/plain",
): ManagedFileEntity = saveManagedText(
    folder = FileFolders.UPLOAD,
    text = text,
    displayName = displayName,
    mimeType = mimeType,
)
