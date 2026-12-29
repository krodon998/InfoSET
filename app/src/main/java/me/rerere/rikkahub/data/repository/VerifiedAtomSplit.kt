package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtomState

/** A proposal only. It neither modifies the original nor writes any child.
 * The confirmation path must re-read the same parent revision/source and choose
 * to retain the parent or replace it with the two independently grounded children. */
@kotlinx.serialization.Serializable
internal data class AtomSplitPart(val quote: String, val interpretation: String)

internal data class AtomSplitChildProof(val start: Int, val end: Int, val candidate: AtomCandidate)

internal data class VerifiedAtomSplit(val parentId: String, val parentVersion: Long, val source: String,
    val sourceStamp: String, val children: List<AtomSplitChildProof>)

private val splitBoundary = setOf('。', '！', '；', '.', '!', ';', '\n')
private val ambiguousSplit = Regex("[?？]|吗|怎么样|如果|假如|除非|可能|也许|据说|转述|[「」“”\"]")

/** Only two complete, unique, non-overlapping clauses from a single exact
 * authorized CHAT source. A multi-source, private, changed or ambiguous parent
 * has no automatic split proposal. Caller supplies the *live* EvidenceLine. */
internal fun verifiedSplitCandidates(parent: AtomRevision, live: EvidenceLine,
    parts: List<AtomSplitPart>): VerifiedAtomSplit? {
    val atom = parent.atom
    if (parts.size != 2 || parent.scope != "library" || atom.state != MemoryAtomState.ACTIVE || atom.pinned ||
        atom.event != null || atom.place != null || atom.people.isNotEmpty() || atom.relations.isNotEmpty() ||
        atom.change != null || atom.reflection != null ||
        atom.sourceKind != AtomicMemoryRepository.CHAT_SOURCE || atom.sourceRef != live.source ||
        parent.sources != setOf(AtomicMemoryRepository.CHAT_SOURCE to live.source) || live.stamp.isBlank() ||
        reviewChatReference(live.source) == null) return null
    // Do not mine unrelated details merely because they happened in the same turn.
    // This narrow path recognizes literal composite parents only.
    val source = live.text.trim()
    if (atom.statement.trim() != source || source.isBlank() || ambiguousSplit.containsMatchIn(source)) return null
    val expected = source.split('。', '！', '；', '.', '!', ';', '\n').map(String::trim).filter(String::isNotBlank)
    if (expected.size != 2 || expected.distinct().size != 2) return null
    val author = live.speaker ?: "隐"
    val children = parts.map { part ->
        val quote = part.quote.trim()
        if (quote !in expected || !primaryQuoteLength(quote) || needsAntecedent(quote) || shortPreference(quote) ||
            !quoteContextIntact(live.text, quote) || adjacentWithdrawal(live.text, quote)) return null
        val start = live.text.indexOf(quote)
        if (start < 0 || live.text.indexOf(quote, start + 1) >= 0) return null
        val meaning = supportedInterpretation(part.interpretation, quote, emptyList(), author) ?: return null
        val candidate = AtomCandidate("create", quote, live.source, confidence = .99, speaker = live.speaker,
            tags = atom.tags, interpretation = meaning, stamp = live.stamp, evidenceAt = atom.occurredAt)
        AtomSplitChildProof(start, start + quote.length, candidate)
    }.sortedBy { it.start }
    if (children.map { it.candidate.statement }.toSet() != expected.toSet() ||
        children.map { it.candidate.fact }.distinct().size != 2 || children[0].end > children[1].start ||
        children.any { it.candidate.fact == atom.statement }) return null
    return VerifiedAtomSplit(atom.id, atom.updatedAt, live.source, live.stamp, children)
}
