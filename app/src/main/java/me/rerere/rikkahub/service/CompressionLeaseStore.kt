package me.rerere.rikkahub.service

import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

/** At most one pending/staged paid request per conversation. Stored on this device only. */
@Serializable
internal data class CompressionLease(
    val id: String,
    val sourceDigest: String,
    val boundaryId: String,
    val runtimeTaskId: String,
    val fromBackground: Boolean = false,
    val summary: String? = null,
    val attemptId: String? = null,
    val manualRetryAcknowledged: Boolean = false,
)

internal enum class CompressionLeaseAction { START, REUSE, WAIT_UNKNOWN, WAIT_STAGED_MANUAL, ACKNOWLEDGE_RETRY }

internal fun compressionLeaseAction(
    previous: CompressionLease?,
    digest: String,
    automatic: Boolean,
): CompressionLeaseAction = when {
    previous == null -> CompressionLeaseAction.START
    previous.summary != null && previous.sourceDigest == digest -> CompressionLeaseAction.REUSE
    // A received result for a different version cannot be used. It is not an unknown dispatch.
    previous.summary != null && automatic && !previous.fromBackground -> CompressionLeaseAction.WAIT_STAGED_MANUAL
    previous.summary != null -> CompressionLeaseAction.START
    automatic -> CompressionLeaseAction.WAIT_UNKNOWN
    previous.manualRetryAcknowledged -> CompressionLeaseAction.START
    else -> CompressionLeaseAction.ACKNOWLEDGE_RETRY
}

internal class CompressionSourceDigest {
    private val digest = MessageDigest.getInstance("SHA-256")
    fun add(value: String?) {
        val bytes = value.orEmpty().toByteArray(Charsets.UTF_8)
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(if (value == null) -1 else bytes.size).array())
        digest.update(bytes)
    }
    fun finish(): String = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}

/**
 * A validated summary is encrypted with the existing device cipher, is excluded from backups,
 * and is removed on commit/window removal. No source messages, secrets or request body are saved.
 * An unreadable record fails closed; only FileNotFound is a known absence.
 */
internal class CompressionLeaseStore(root: File) {
    private val disk = EncryptedSnapshotStore(File(root, "compression-leases-v1"), CompressionLease.serializer())
    private val lock = Any()
    private fun key(window: Uuid) = UUID.fromString(window.toString())
    private fun readLocked(window: Uuid): CompressionLease? =
        try { disk.read(key(window)) } catch (_: FileNotFoundException) { null }

    suspend fun read(window: Uuid): CompressionLease? = withContext(Dispatchers.IO) {
        synchronized(lock) { readLocked(window) }
    }

    suspend fun replace(window: Uuid, expected: CompressionLease?, next: CompressionLease): Unit =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                check(readLocked(window) == expected) { "压缩任务已变更；未重复发送" }
                check(next.summary == null || next.summary.length <= 96_000) { "摘要超过恢复记录上限" }
                disk.write(key(window), next)
                check(readLocked(window) == next) { "压缩恢复记录未能保存；未重复发送" }
            }
        }

    suspend fun stage(window: Uuid, leaseId: String, summary: String, attemptId: String?): CompressionLease =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val previous = readLocked(window)
                check(previous != null && previous.id == leaseId) { "压缩任务已变更；未应用旧结果" }
                check(summary.isNotBlank() && summary.length <= 96_000)
                val next = previous.copy(summary = summary, attemptId = attemptId)
                disk.write(key(window), next)
                check(readLocked(window) == next) { "压缩摘要未能安全暂存" }
                next
            }
        }

    suspend fun clear(window: Uuid, leaseId: String): Unit = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (readLocked(window)?.id == leaseId) {
                disk.discard(key(window))
                check(readLocked(window) == null) { "压缩恢复记录仍存在" }
            }
        }
    }

    suspend fun removeWindow(window: Uuid): Unit = withContext(Dispatchers.IO) {
        synchronized(lock) { disk.discard(key(window)) }
    }
}

internal class StaleCompressionSource : kotlinx.coroutines.CancellationException("Stale compression source")
