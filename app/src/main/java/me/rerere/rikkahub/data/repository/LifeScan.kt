package me.rerere.rikkahub.data.repository

import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
internal data class LifeScanItem(
    val path: String,
    val blob: String,
    val digest: String,
    val size: Long,
    val target: String,
)

@Serializable
internal data class LifeScan(
    val actor: String,
    val scope: String,
    val revision: String,
    val paths: List<String>,
    val operationId: String,
    val createdAt: Long,
    val items: List<LifeScanItem> = emptyList(),
    val cancelled: Boolean = false,
) {
    init {
        require(paths.size in 1..64 && paths == paths.distinct().sorted() && paths.none { it.isBlank() })
        require(items.map { it.path } == paths.take(items.size))
        require(items.all { it.size in 0..MAX_BYTES } && items.sumOf { it.size } <= MAX_BYTES)
    }

    val ready get() = !cancelled && items.size == paths.size
    val next get() = if (cancelled) emptyList() else paths.drop(items.size).take(8)
    val fingerprint get() = handDigest(actor, scope, revision, operationId, *paths.toTypedArray())
    val scanHash get() = handDigest(fingerprint, *items.flatMap { listOf(it.blob, it.digest, it.target) }.toTypedArray())

    fun advance(item: LifeScanItem): LifeScan {
        check(item.path == next.firstOrNull())
        return copy(items = items + item)
    }

    fun expired(now: Long) = now < createdAt || now - createdAt >= 24L * 60 * 60 * 1000

    companion object {
        const val MAX_BYTES = 16L * 1024 * 1024

        fun id(actor: String, request: String): String {
            require(request.isNotBlank() && request.length <= 128)
            val digest = handDigest("life-scan", actor, request)
            return UUID.nameUUIDFromBytes(digest.toByteArray()).toString()
        }
    }
}
