package me.rerere.rikkahub.data.repository

import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.builtins.serializer
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

internal class LifeScanStore(directory: File) {
    private val folder = File(directory, "life-scans")
    private val plans = EncryptedSnapshotStore(folder, LifeScan.serializer())
    private val content = EncryptedSnapshotStore(File(directory, "life-staging"), String.serializer())

    // Serialise requests for one operation, including after the UI has rebuilt the tool.
    fun lock(id: UUID) = locks[id.hashCode().and(31)]

    fun load(id: UUID): LifeScan? = try {
        plans.read(id).also { check(it.operationId == id.toString()) }
    } catch (_: FileNotFoundException) {
        null
    }

    fun save(plan: LifeScan) = plans.write(UUID.fromString(plan.operationId), plan)

    private fun key(plan: LifeScan, index: Int) =
        UUID.nameUUIDFromBytes("${plan.operationId}/$index".toByteArray())

    fun append(plan: LifeScan, item: LifeScanItem, bytes: ByteArray): LifeScan {
        val next = plan.advance(item)
        check(bytes.size.toLong() == item.size && sourceSha256(bytes) == item.digest)
        content.write(key(plan, plan.items.size), bytes.decodeToString(throwOnInvalidSequence = true))
        save(next)
        return next
    }

    fun read(plan: LifeScan, index: Int): ByteArray {
        val item = plan.items[index]
        return content.read(key(plan, index)).toByteArray().also {
            check(it.size.toLong() == item.size && sourceSha256(it) == item.digest)
        }
    }

    /** Reclaim abandoned encrypted bodies on subsequent scans, not just on explicit cancellation. */
    fun expireAbandoned(now: Long) {
        val cutoff = now - 24L * 60 * 60 * 1000
        val candidates = folder.listFiles().orEmpty().asSequence()
            .filter { it.name.endsWith(".snapshot") && it.lastModified() <= cutoff }
            .sortedBy { it.lastModified() }.take(8)
        for (file in candidates) {
            val id = runCatching { UUID.fromString(file.name.removeSuffix(".snapshot")) }.getOrNull() ?: continue
            val guard = lock(id)
            if (!guard.tryLock()) continue
            try {
                val plan = runCatching { load(id) }.getOrNull() ?: continue
                if (plan.expired(now)) {
                    clear(plan)
                    // Keep request identity and hashes for committed replay. Drop staged bodies only.
                    save(plan.copy(cancelled = true))
                }
            } finally {
                guard.unlock()
            }
        }
    }

    fun clear(plan: LifeScan) {
        // Also remove the last payload if a process stopped before saving its cursor.
        for (index in plan.paths.indices) content.discard(key(plan, index))
    }

    private companion object {
        val locks = Array(32) { Mutex() }
    }
}
