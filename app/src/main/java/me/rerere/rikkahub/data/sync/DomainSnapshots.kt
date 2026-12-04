package me.rerere.rikkahub.data.sync

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.uuid.Uuid

@Serializable
internal data class DomainSnapshot(
    val id: String,
    val appId: String,
    val createdAt: Long,
    val bytes: Long,
    val sha256: String,
)

/** Only receipts enter chat. The payload stays in private storage and uses the UI backup format. */
internal class DomainSnapshots(private val directory: File, private val manager: BackupManager) {
    private val restoreLock = Mutex()
    private val receiveLock = Mutex()
    private fun root(actor: Uuid) = File(directory, actor.toString())
    private fun selection(appId: String) = BackupSelection(listOf(BackupCategory.APP_DATA), listOf(appId)).validated()

    suspend fun create(actor: Uuid, appId: String): DomainSnapshot = withContext(Dispatchers.IO) {
        val scope = selection(appId)
        val root = root(actor)
        check(root.isDirectory || root.mkdirs() || root.isDirectory)
        val id = UUID.randomUUID().toString()
        val staging = Files.createTempDirectory(root.toPath(), ".creating-").toFile()
        try {
            val payload = File(staging, "backup")
            val archive = manager.createBackup(scope)
            try {
                archive.copyTo(payload)
            } finally {
                archive.delete()
            }
            val entry = DomainSnapshot(id, appId, System.currentTimeMillis(), payload.length(), digest(payload))
            File(staging, "receipt.json").writeText(Json.encodeToString(DomainSnapshot.serializer(), entry))
            Files.move(staging.toPath(), File(root, id).toPath(), ATOMIC_MOVE)
            entry
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    suspend fun list(actor: Uuid): List<DomainSnapshot> = withContext(Dispatchers.IO) {
        root(actor).listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }
            .map { readReceipt(it) }.sortedByDescending { it.createdAt }
    }

    suspend fun inspect(actor: Uuid, id: String): DomainSnapshot = withContext(Dispatchers.IO) {
        val folder = File(root(actor), UUID.fromString(id).toString())
        val receipt = readReceipt(folder)
        val payload = File(folder, "backup")
        check(payload.length() == receipt.bytes && digest(payload) == receipt.sha256) { "快照完整性校验失败" }
        receipt
    }

    suspend fun exportFile(actor: Uuid, id: String): File {
        val receipt = inspect(actor, id)
        return File(File(root(actor), receipt.id), "backup")
    }

    suspend fun receive(actor: Uuid, source: File, expectedHash: String?): DomainSnapshot = withContext(Dispatchers.IO) {
        val root = root(actor)
        require(root.isDirectory || root.mkdirs() || root.isDirectory)
        val staging = Files.createTempDirectory(root.toPath(), ".receiving-").toFile()
        try {
            val file = source.copyTo(File(staging, "backup"))
            val manifest = manager.inspectSingleApp(file)
            val entry = DomainSnapshot(UUID.randomUUID().toString(), manifest.selection.appIds.single(), manifest.createdAt,
                file.length(), digest(file))
            if (expectedHash != null) {
                require(expectedHash == entry.sha256) { "请重新检查附件" }
                receiveLock.withLock {
                    val existing = list(actor).firstOrNull { it.sha256 == entry.sha256 && it.appId == entry.appId }
                    if (existing != null) return@withContext inspect(actor, existing.id)
                    File(staging, "receipt.json").writeText(Json.encodeToString(DomainSnapshot.serializer(), entry))
                    Files.move(staging.toPath(), File(root, entry.id).toPath(), ATOMIC_MOVE)
                }
            }
            entry
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    suspend fun stageRestore(actor: Uuid, id: String): DomainSnapshot = restoreLock.withLock {
        val source = inspect(actor, id)
        val previous = create(actor, source.appId)
        manager.stageRestore(File(File(root(actor), source.id), "backup"), selection(source.appId))
        previous
    }

    private fun readReceipt(folder: File): DomainSnapshot {
        val entry = Json.decodeFromString(DomainSnapshot.serializer(), File(folder, "receipt.json").readText())
        require(entry.id == folder.name)
        selection(entry.appId)
        return entry
    }

    private fun digest(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
