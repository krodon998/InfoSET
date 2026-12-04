package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class RecallPreferences(
    val topK: Int? = null,
    val threshold: Double = 0.0,
    val tokenBudget: Int? = null,
    val includeArchive: Boolean = true,
) {
    init {
        require(topK == null || topK in 1..12)
        require(threshold in 0.0..1.0)
        require(tokenBudget == null || tokenBudget in 0..50_000)
    }

    fun budget(userLimit: Int) = minOf(tokenBudget ?: userLimit, userLimit).coerceAtLeast(0)
}

@Serializable
data class RecallPolicy(
    val current: RecallPreferences = RecallPreferences(),
    val previous: RecallPreferences? = null,
    val revision: String = "initial",
) {
    fun change(expected: String, next: RecallPreferences): RecallPolicy {
        check(revision == expected) { "Recall settings changed. Read the latest revision." }
        return if (next == current) this else RecallPolicy(next, current, UUID.randomUUID().toString())
    }

    fun undo(expected: String): RecallPolicy =
        change(expected, requireNotNull(previous) { "No previous recall settings" }).copy(previous = null)
}
