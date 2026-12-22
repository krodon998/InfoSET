package me.rerere.rikkahub.data.ai

import java.util.UUID
import kotlin.uuid.Uuid

/** Routing key only. Attempts, business IDs, usage and progress remain independent. */
internal fun memoryCacheSession(actor: Uuid, library: String, stage: String, window: String, model: String): Uuid {
    val key = listOf("memory-v2", actor.toString(), library, stage, window, model)
        .joinToString("") { it.length.toString() + ":" + it }
    return Uuid.parse(UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)).toString())
}

internal fun cachePercentage(total: Long, cached: Long): String =
    if (total <= 0 || cached !in 0..total) "—" else ((cached.toDouble() / total) * 100).toInt().toString() + "%"
