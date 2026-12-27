package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.TextGenerationParams
import java.util.Locale
import java.util.UUID
import kotlin.uuid.Uuid

/** Routing key only. Attempts, business IDs, usage and progress remain independent. */
internal fun memoryCacheSession(actor: Uuid, library: String, stage: String, window: String, model: String): Uuid {
    val key = listOf("memory-v2", actor.toString(), library, stage, window, model)
        .joinToString("") { it.length.toString() + ":" + it }
    return Uuid.parse(UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)).toString())
}

/** Keep a task session independent of the reusable Responses prefix, including before routing. */
internal fun memoryTextGenerationParams(
    model: Model,
    cacheKey: Uuid,
    level: ReasoningLevel,
): TextGenerationParams = backgroundTextGenerationParams(model, Uuid.random(), level)
    .copy(promptCacheKey = cacheKey)

/** A zero with no reported cache activity is also the default for a missing field.
 * Validate before subtraction, including large accumulated totals from the usage ledger. */
internal fun reportedCacheRate(total: Long, cached: Long, writes: Long, readReported: Boolean? = null): String? {
    if (total <= 0 || cached !in 0..total || writes !in 0..(total - cached) ||
        (readReported == false || (readReported != true && cached == 0L && writes == 0L))) return null
    return String.format(Locale.US, "%.1f", cached.toDouble() / total * 100).removeSuffix(".0") + "%"
}

internal fun cachePercentage(total: Long, cached: Long, writes: Long = 0): String =
    reportedCacheRate(total, cached, writes) ?: "—"
