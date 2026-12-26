package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class RecallWeights(
    val lexical: Double = 0.65,
    val activation: Double = 0.12,
    val importance: Double = 0.08,
    val stability: Double = 0.05,
    val confidence: Double = 0.05,
    val feedback: Double = 0.05,
    val relation: Double = 0.08,
    val pinned: Double = 0.75,
    val chronology: Double = 0.0,
    val preferRecent: Double = 1.0,
) {
    init {
        require(listOf(lexical, activation, importance, stability, confidence, feedback, relation,
            pinned, chronology, preferRecent).all { it in 0.0..1.0 }) { "Weights must be between 0 and 1" }
    }

    fun dateScore(occurredAt: Long?, now: Long): Double {
        if (chronology == 0.0 || occurredAt == null) return 0.0
        val ageDays = ((now.toDouble() - occurredAt.toDouble()) / 86_400_000.0).coerceAtLeast(0.0)
        val recent = 30.0 / (30.0 + ageDays)
        return chronology * (recent * preferRecent + (1.0 - recent) * (1.0 - preferRecent))
    }
}

@Serializable
enum class EvidencePreference { RAW, BALANCED, SUMMARY }

@Serializable
data class RecallPreferences(
    val topK: Int? = null,
    val threshold: Double = 0.0,
    val tokenBudget: Int? = null,
    val includeArchive: Boolean = true,
    val includeAtoms: Boolean = true,
    val weights: RecallWeights = RecallWeights(),
    val includeSegments: Boolean = true,
    val evidencePreference: EvidencePreference = EvidencePreference.BALANCED,
    val includeGalaxyLedgers: Boolean = true,
    val semanticRecall: Boolean = false,
    val semanticThreshold: Double = 0.78,
) {
    init {
        require(topK == null || topK in 1..12)
        require(threshold in 0.0..1.0)
        require(semanticThreshold in 0.65..1.0)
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
