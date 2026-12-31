package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.MemoryRecallCandidate
import me.rerere.rikkahub.data.model.MemoryRecallFilterReason
import me.rerere.rikkahub.data.model.RecallWeights
import kotlin.math.max

/** Cosine is an actual optional score, not a fabricated result for lexical-only data.
 * Short/quiet turns never receive a semantic expansion. A semantic-only hit needs
 * a high confidence threshold; lexical matches retain their own independent score. */
internal fun hybridRelevance(lexical: Double, semantic: Double?, threshold: Double, intent: RecallIntent?): Double =
    if (intent == null || intent.quiet || intent.short || semantic == null || !semantic.isFinite() ||
        semantic < threshold) lexical
    else maxOf(lexical, 0.70 * semantic.coerceIn(0.0, 1.0) + 0.30 * lexical)

object AtomicMemoryRecallEngine {
    private const val DORMANT_WAKE_THRESHOLD = 0.75
    private const val MAX_PER_TOPIC = 2

    fun recall(
        atoms: List<MemoryAtom>,
        query: String,
        tokenBudget: Int,
        allowNonLexicalMatch: Boolean = false,
        topK: Int = Int.MAX_VALUE,
        threshold: Double = 0.0,
        weights: RecallWeights = RecallWeights(),
        now: Long = System.currentTimeMillis(),
        intent: RecallIntent? = null,
        semanticScores: Map<String, Double> = emptyMap(),
        semanticThreshold: Double = 0.78,
        mentionClocks: Map<String, me.rerere.rikkahub.data.archive.ChatMessageTime> = emptyMap(),
    ): RecallSelection {
        require(topK >= 0 && threshold.isFinite() && threshold >= 0.0)
        val queryTerms = termsOf(query)
        // No vector expansion, provider call or change to quiet/explicit/private lookup.
        val stateQuery = intent?.takeUnless { it.quiet || it.localEntityOnly || it.sensitive(query) }
            ?.let { RecallStateQuestion.parse(query) }
        val base = atoms.mapNotNull { atom ->
            if (intent != null && (!intent.accepts(atom) || atom.state == MemoryAtomState.TOMBSTONED)) return@mapNotNull null
            val atomTerms = if (intent == null) termsOf(atom.searchableText()) else emptySet()
            val overlap = queryTerms.intersect(atomTerms).size
            val state = stateQuery?.match(atom.statement)
            val ordinaryLexical = intent?.relevance(atom) ?: if (queryTerms.isEmpty() || atomTerms.isEmpty()) {
                0.0
            } else {
                (overlap.toDouble() / queryTerms.size * 0.65 + overlap.toDouble() / atomTerms.size * 0.35)
                    .coerceIn(0.0, 1.0)
            }
            // Require positive concrete subject evidence *and* a requested state/exception.
            // Do not broaden the ordinary path on a date or generic completion word alone.
            val lexical = if (state != null && state.answer > 0)
                maxOf(ordinaryLexical, .73) else ordinaryLexical
            val semantic = semanticScores[atom.id]?.takeIf { intent != null && !intent.short && !intent.quiet &&
                it >= semanticThreshold && it.isFinite() }
            val relevance = hybridRelevance(lexical, semantic, semanticThreshold, intent)
            if (intent != null && relevance <= 0) return@mapNotNull null
            val activation = atom.activation.coerceIn(0.0, 1.0)
            val importance = atom.importance?.coerceIn(0.0, 1.0) ?: 0.5
            val stability = atom.stability?.coerceIn(0.0, 1.0) ?: 0.5
            val confidence = atom.confidence?.coerceIn(0.0, 1.0) ?: 0.5
            val feedbackTotal = atom.positiveFeedbackCount + atom.negativeFeedbackCount
            val feedback = if (feedbackTotal == 0) 0.5 else atom.positiveFeedbackCount.toDouble() / feedbackTotal
            val original = lexical * weights.lexical + activation * weights.activation + importance * weights.importance +
                stability * weights.stability + confidence * weights.confidence + feedback * weights.feedback +
                weights.dateScore(atom.occurredAt, now) + (if (atom.pinned) weights.pinned else 0.0)
            val total = if (intent == null) original else
                .54 * relevance + .14 * atom.authorityScore() + .12 * intent.recency(atom.occurredAt, now) +
                    .14 * original.coerceIn(0.0, 1.0) + .06 * feedback
            Scored(atom, total, lexical, activation, importance, relation = 0.0, semantic = semantic,
                stateMatch = state)
        }
        val anchorIds = base.asSequence()
            .filter { it.lexical > 0.0 && it.atom.state != MemoryAtomState.TOMBSTONED }
            .sortedByDescending { it.lexical }
            .take(4)
            .map { it.atom.id }
            .toSet()
        val anchorRelations = base.asSequence()
            .filter { it.atom.id in anchorIds }
            .flatMap { it.atom.relations.asSequence() }
            .toSet()
        // Rank known evidence dates *within this concrete subject*, not by import time.
        // An unobserved date is unknown. An urgent-sounding but unrelated row cannot enter.
        val clocks = base.filter { it.stateMatch?.grounded == true }.mapNotNull { item ->
            val time = mentionClocks[item.atom.sourceRef] ?: return@mapNotNull null
            val day = time.day()?.toEpochDay() ?: return@mapNotNull null
            Triple(item.atom.id, day, time.epochMillis?.takeIf { time.precision == "exact" })
        }
        val withinDay = clocks.groupBy { it.second }.filterValues { group -> group.all { it.third != null } }.keys
        // A date-only source cannot be ordered relative to an exact time on the same day.
        val mentionKeys = clocks.associate { (id, day, instant) ->
            id to (day to if (day in withinDay) instant else null)
        }
        val ordinal = mentionKeys.values.distinct()
            .sortedWith(compareBy<Pair<Long,Long?>> { it.first }.thenBy { it.second })
            .mapIndexed { i, key -> key to i }.toMap()
        val ranked = base.map { scored ->
            val related = scored.atom.id in anchorRelations || scored.atom.relations.any { it in anchorIds }
            val relation = if (related) minOf(weights.relation, if (intent == null) 1.0 else .03) else 0.0
            val state = scored.stateMatch
            val position = mentionKeys[scored.atom.id]?.let(ordinal::get)
            val chronological = if (position != null && ordinal.size > 1) .20 * position / (ordinal.size - 1) else 0.0
            val stateBonus = (state?.answer ?: 0.0) * .60 + chronological
            val ordinary = scored.total + relation
            scored.copy(total = ordinary + (1.0 - ordinary).coerceAtLeast(0.0) * stateBonus, relation = relation)
        }.sortedWith(compareByDescending<Scored> { it.total }.thenBy { it.atom.id })

        val wrapperTokens = ContextComposer.estimateTextTokens("<atomic_memory>\n</atomic_memory>")
        val maxItems = minOf(topK, intent?.limit ?: Int.MAX_VALUE)
        val sources = mutableMapOf<String, Int>()
        val kept = mutableListOf<MemoryAtom>()
        var sensitive = false
        var remaining = (minOf(tokenBudget, intent?.budget ?: Int.MAX_VALUE) - wrapperTokens).coerceAtLeast(0)
        var selectedCount = 0
        val topics = mutableMapOf<String, Int>()
        val facts = mutableSetOf<List<Any?>>()
        val endings = Regex("""[。！!，,\s]+$""")
        val candidates = ranked.mapIndexed { index, scored ->
            val topic = scored.atom.topic?.trim()?.lowercase().orEmpty()
            val fact = with(scored.atom) {
                listOf(memoryId, statement.trim().replace(endings, ""), people, place, event, change, reflection, occurredAt,
                    if (intent != null && occurredAt == null) sourceRef ?: id else null)
            }
            val line = scored.atom.injectionLine()
            val tokens = ContextComposer.estimateTextTokens(line) + if (intent == null) 0 else 12
            val source = scored.atom.recallSource()
            val personal = intent?.personal(scored.atom) == true

            val reason = when {
                scored.atom.state == MemoryAtomState.TOMBSTONED ->
                    MemoryRecallFilterReason.SOURCE_DELETED
                scored.lexical <= 0.0 && scored.semantic == null && scored.relation <= 0.0 && !scored.atom.pinned && !allowNonLexicalMatch ->
                    MemoryRecallFilterReason.NO_LEXICAL_MATCH
                scored.atom.state == MemoryAtomState.DORMANT && !scored.atom.pinned &&
                    !allowNonLexicalMatch && scored.lexical < DORMANT_WAKE_THRESHOLD && (scored.semantic ?: 0.0) < semanticThreshold ->
                    MemoryRecallFilterReason.DORMANT_WEAK_CUE
                selectedCount >= maxItems -> MemoryRecallFilterReason.TOP_K_LIMIT
                intent != null && (sources.getOrDefault(source, 0) >= intent.sourceLimit ||
                    (personal && sensitive) || kept.any {
                        it.occurredAt == scored.atom.occurredAt && it.people == scored.atom.people &&
                            (it.occurredAt != null || (it.sourceRef != null && it.sourceRef == scored.atom.sourceRef)) &&
                            sameRecallEvidence(it.statement, scored.atom.statement)
                    }) -> MemoryRecallFilterReason.DIVERSITY_LIMIT
                fact in facts -> MemoryRecallFilterReason.DIVERSITY_LIMIT
                topic.isNotEmpty() && topics.getOrDefault(topic, 0) >= MAX_PER_TOPIC ->
                    MemoryRecallFilterReason.DIVERSITY_LIMIT
                scored.total < threshold -> MemoryRecallFilterReason.BELOW_THRESHOLD
                tokens > remaining -> MemoryRecallFilterReason.BUDGET_EXCEEDED
                else -> null
            }
            val injected = reason == null
            if (injected) {
                kept.add(scored.atom)
                sensitive = sensitive || personal
                sources[source] = sources.getOrDefault(source, 0) + 1
                facts.add(fact)
                selectedCount++
                remaining -= tokens
                if (topic.isNotEmpty()) topics[topic] = topics.getOrDefault(topic, 0) + 1
            }
            MemoryRecallCandidate(
                atom = scored.atom,
                rank = index + 1,
                totalScore = scored.total,
                lexicalScore = scored.lexical,
                semanticScore = scored.semantic,
                activationScore = scored.activation,
                importanceScore = scored.importance,
                relationScore = scored.relation,
                stateAtSelection = scored.atom.state,
                filteredReason = reason,
                injected = injected,
                tokenCost = if (injected) tokens else 0,
            )
        }
        val selected = candidates.filter { it.injected }
        val content = if (selected.isEmpty()) {
            ""
        } else {
            buildString {
                appendLine("<atomic_memory>")
                selected.forEach { appendLine(it.atom.injectionLine()) }
                append("</atomic_memory>")
            }
        }
        return RecallSelection(
            content = content,
            tokens = if (content.isEmpty()) 0 else ContextComposer.estimateTextTokens(content),
            candidates = candidates,
        )
    }

    private data class Scored(
        val atom: MemoryAtom,
        val total: Double,
        val lexical: Double,
        val activation: Double,
        val importance: Double,
        val relation: Double,
        val semantic: Double? = null,
        val stateMatch: RecallStateQuestion.Match? = null,
    )

    data class RecallSelection(
        val content: String,
        val tokens: Int,
        val candidates: List<MemoryRecallCandidate>,
    )

    private fun MemoryAtom.searchableText(): String = listOfNotNull(
        statement,
        event,
        change,
        reflection,
        place,
        topic,
        sourceExcerpt,
        people.joinToString(" ").takeIf { it.isNotBlank() },
        tags.joinToString(" ").takeIf { it.isNotBlank() },
    ).joinToString(" ")

    private fun MemoryAtom.injectionLine(): String = buildString {
        append("- [")
        append(id)
        append("] ")
        append(statement.replace(Regex("\\s+"), " ").trim())
        sourceSummary?.let { append(" (source: $it)") }
    }

    internal fun termsOf(text: String): Set<String> {
        val normalized = text.lowercase()
        val terms = Regex("[a-z0-9_]+", RegexOption.IGNORE_CASE)
            .findAll(normalized)
            .map { it.value }
            .filter { it.isNotBlank() }
            .toMutableSet()
        val cjk = normalized.filter { it.code in 0x3400..0x9FFF }
        cjk.forEach { terms += it.toString() }
        cjk.windowed(2).forEach { terms += it }
        return terms
    }
}
