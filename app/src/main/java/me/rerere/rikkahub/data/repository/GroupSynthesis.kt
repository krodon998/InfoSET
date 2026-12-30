package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

private val groupNumbers = Regex("""\d+(?:[.:/-]\d+)*""")
private val groupCues = Regex("""从未|以前|现在|曾经|取消|停止|不|没|无|未|否|别|禁|\bnever\b|\bnot\b|\bno\b""",
    RegexOption.IGNORE_CASE)

private fun normalized(value: String) = value.lowercase().filter(Char::isLetterOrDigit)
private fun groupGrams(value: String) = normalized(value).windowed(2).toSet()
private fun numberAnchors(value: String) = groupNumbers.findAll(value).map { it.value }.toSet()
private fun polarityAnchors(value: String) = groupCues.findAll(value).map { it.value.lowercase() }.toSet()

// A number or negation must not simply be moved to some other fact. A small
// local context is deliberately more conservative for auto-apply than for
// an individually inspected review.
private fun anchoredCues(value: String, pattern: Regex): Set<String> = pattern.findAll(value).map { m ->
    val next = value.substring(m.range.last + 1).takeWhile { it.isLetterOrDigit() || it.isWhitespace() }
        .trim().filter(Char::isLetterOrDigit).take(2)
    normalized(m.value) + next.lowercase()
}.toSet()

private val stableTags = setOf("偏好", "长期偏好", "约定", "长期约定")
private val attributionTags = setOf("助手", "用户", "共同经历", "其他人事物")
private val genericPreferenceWords = Regex(
    """(?:最喜欢|很喜欢|不喜欢|喜欢|偏好|长期|约定|希望|想要|一直|再次|我们|一起|自己|(?:\b(?:prefer|preferred|like|love|always|usually|want|really|often|with|would|the|that|this|and|have)\b))""",
    RegexOption.IGNORE_CASE
)
private fun subjectAnchors(text: String): Set<String> =
    genericPreferenceWords.replace(text.lowercase(), " ").split(Regex("""[\s\p{Punct}，。；、：！？]+"""))
        .flatMap { part ->
            val clean = normalized(part)
            if (clean.any { it.code in 0x3400..0x9fff }) clean.windowed(3)
            else if (clean.length >= 4) listOf(clean) else emptyList()
        }.toSet()

private fun stableClaim(atom: MemoryAtom): Boolean =
    atom.sourceKind == "CHAT" && !atom.sourceRef.isNullOrBlank() && !atom.sourceExcerpt.isNullOrBlank() &&
        atom.event == null && atom.place == null && !atom.pinned && atom.state == MemoryAtomState.ACTIVE &&
        atom.tags.any { it in stableTags } &&
        !storyMaterial.containsMatchIn(atom.tags.joinToString() + atom.statement + atom.sourceExcerpt.orEmpty()) &&
        extractableMemory(atom.statement + atom.tags.joinToString() + atom.sourceExcerpt.orEmpty())

/** Narrow cross-topic bridge: independent, grounded, eventless stable claims about
 * the same subject. Topic and revision metadata are not identity; however differing
 * metadata can only generate an individual review, never an automatic merge.
 * A matching tag or a generic preference verb is not substantive support.
 */
internal fun groupThemeCompatible(a: MemoryAtom, b: MemoryAtom): Boolean {
    if (themeEligible(a, b)) return true
    if (a.id == b.id || a.memoryId != b.memoryId || !stableClaim(a) || !stableClaim(b) ||
        a.people.toSet() != b.people.toSet() ||
        a.tags.filter { it in attributionTags }.toSet() != b.tags.filter { it in attributionTags }.toSet()) return false
    val aSubject = subjectAnchors(a.statement) intersect subjectAnchors(a.sourceExcerpt.orEmpty())
    val bSubject = subjectAnchors(b.statement) intersect subjectAnchors(b.sourceExcerpt.orEmpty())
    return (aSubject intersect bSubject).isNotEmpty()
}

/**
 * The parent and every donor must independently match the same concrete theme and metadata.
 * IDs are unique, and the original binary path remains compatible with legacy saved proposals.
 * A model summary is only a proposed revision; the worker still checks the live sources,
 * revisions and memberships before applying the group or asking for confirmation.
 */
internal fun groupSynthesisText(
    anchor: MemoryAtom, donors: List<MemoryAtom>, summary: String, kind: String?,
): String? {
    val all = listOf(anchor) + donors
    if (all.any { it.state == MemoryAtomState.TOMBSTONED }) return null
    // Only proposal shape screening can ignore temperature. The real rows are
    // used for verified-source checks and writes; autoGroupSynthesis still requires ACTIVE.
    if (all.any { it.state != MemoryAtomState.ACTIVE }) return groupSynthesisText(
        anchor.copy(state = MemoryAtomState.ACTIVE), donors.map { it.copy(state = MemoryAtomState.ACTIVE) }, summary, kind)
    // Preserve old binary synthesis for established same-theme callers; the new
    // bridge also permits an explicitly reviewed cross-topic binary proposal.
    if (donors.size == 1 && themeEligible(anchor, donors.single()))
        return synthesisText(anchor, donors.single(), summary, kind)
    if (donors.isEmpty() || kind !in setOf("theme", "evolution")) return null
    val members = listOf(anchor) + donors
    if (members.map { it.id }.distinct().size != members.size) return null
    if (members.any { it.statement.length > 800 || !extractableMemory(it.statement) ||
            !extractableMemory(it.sourceExcerpt.orEmpty()) }) return null
    for (i in members.indices) {
        for (j in i + 1 until members.size) {
            if (!groupThemeCompatible(members[i], members[j])) return null
        }
    }
    val text = summary.trim()
    if (text.length !in 1..1200 || !extractableMemory(text)) return null
    if (stableSchemaSynthesis(members, text, kind)) return text
    val normalizedText = normalized(text)
    val originals = members.map { normalized(it.statement) }.distinct()
    if (normalizedText in originals) return null

    // Reject any mere permutation of the original statements, without inventing a quota
    // or comparing total length: a genuine synthesis can need more words for clarity.
    val checked = hashSetOf<Set<String>>()
    fun concatenation(remaining: String, parts: Set<String>): Boolean {
        if (parts.isEmpty()) return remaining.isEmpty()
        if (!checked.add(parts)) return false
        return parts.any { part ->
            remaining.startsWith(part) && concatenation(remaining.removePrefix(part), parts - part)
        }
    }
    if (normalizedText.length == originals.sumOf { it.length } &&
        concatenation(normalizedText, originals.toSet())) return null
    val evidence = members.map { groupGrams(it.statement) }
    val summaryEvidence = groupGrams(text)
    for (i in members.indices) {
        val keys = evidence[i]
        if (keys.size < 4) {
            if (!normalizedText.contains(normalized(members[i].statement))) return null
        } else if ((keys intersect summaryEvidence).size * 5 < keys.size) return null
        // A shared phrase such as "prefers" cannot on its own establish retention of
        // an otherwise omitted donor: require evidence unique to that member as well.
        val unique = keys - evidence.filterIndexed { index, _ -> index != i }.flatten().toSet()
        if (unique.isNotEmpty() && (unique intersect summaryEvidence).size * 3 < unique.size) return null
    }
    if (numberAnchors(text) != members.flatMap { numberAnchors(it.statement) }.toSet()) return null
    if (polarityAnchors(text) != members.flatMap { polarityAnchors(it.statement) }.toSet()) return null
    return text
}

/** Lexical overlap can screen malformed proposals, but never proves entailment.
 * Auto-apply is limited to a lossless, extractive coordination of independently
 * evidenced affirmative facts sharing the exact same grammatical frame. This is
 * deliberately narrower than a semantic paraphrase: uncertain summaries require
 * individual review, not a model confidence score. */
private val coordinationFrame = Regex(
    """^[\p{L}\p{N} ]{0,120}?(?:偏好|喜欢|爱吃|习惯使用|习惯阅读|使用|\b(?:prefers?|likes?|uses?)\b)(?:[：:]| +)?""",
    RegexOption.IGNORE_CASE
)
private val unsafeCoordination = Regex(
    """不|没|无|未|否|别|禁|仅|只|最喜欢|最偏好|更喜欢|更偏好|唯一|相比|优先|首选|除非|如果|否则|或者|或是|可能|也许|必须|不过|但是|以前|现在|曾经|取消|停止|从未|\b(?:not|no|never|only|unless|if|or|maybe|but|before|after|used to)\b|[?？]""",
    RegexOption.IGNORE_CASE
)
private val evidenceWrapper = Regex("""^([^：:\r\n]{1,40})[：:][「“](.*)[」”]$""")
private val coordinationSeparators = listOf("、", "，", ", ", ",", "与", "和", "及", " and ")
private fun exactClaim(value: String): String = value.trim().trimEnd('。', '！', '!', '.')

internal fun extractiveSynthesisVerified(members: List<MemoryAtom>, summary: String): Boolean {
    if (members.size < 2 || members.any { unsafeCoordination.containsMatchIn(it.statement) ||
            unsafeCoordination.containsMatchIn(it.sourceExcerpt.orEmpty()) } ||
        unsafeCoordination.containsMatchIn(summary)) return false
    if (members.map { it.tags.filter { tag -> tag in attributionTags }.toSet() }.distinct().size != 1) return false
    val statements = members.map { exactClaim(it.statement) }
    val frame = coordinationFrame.find(statements.first())?.value ?: return false
    if (frame.isBlank() || statements.any { coordinationFrame.find(it)?.value != frame }) return false
    val tails = statements.map { it.removePrefix(frame) }
    if (tails.any { it.isBlank() } || tails.distinct().size != tails.size) return false
    // Verify each claim against its own actual quote, not just against another
    // member's text. An already synthesized list may be reconstructed from its
    // separate exact quotes, with no inference about a missing source.
    var verifiedSpeaker: String? = null
    for ((index, atom) in members.withIndex()) {
        // Legacy bare excerpts do not establish who made the claim. The full
        // review still allows them as an individual proposal, not auto-write.
        val quotes = atom.sourceExcerpt.orEmpty().lineSequence().mapNotNull { raw ->
            evidenceWrapper.matchEntire(raw.trim())?.let { match ->
                exactClaim(match.groupValues[2]) to match.groupValues[1]
            }
        }.groupBy({ it.first }, { it.second })
        val claim = statements[index]
        val claims = if (claim in quotes) listOf(claim) else {
            val items = tails[index].split('、')
            if (items.size < 2 || items.any { it.isBlank() }) return false
            items.map { frame + it }
        }
        for (original in claims) {
            val speaker = quotes[original].orEmpty().toSet().singleOrNull() ?: return false
            if (verifiedSpeaker != null && speaker != verifiedSpeaker) return false
            verifiedSpeaker = speaker
        }
    }
    val text = exactClaim(summary)
    if (!text.startsWith(frame)) return false
    var rest = text.removePrefix(frame)
    val pending = tails.toMutableSet()
    // Match the exact original object/predicate spans; the only inserted material
    // may be a coordination separator. Reject ambiguity rather than guess which
    // partial match the model meant. This retains every distinct donor once.
    while (pending.isNotEmpty()) {
        val matches = pending.filter { candidate -> rest.startsWith(candidate) &&
            (rest.length == candidate.length || coordinationSeparators.any { rest.removePrefix(candidate).startsWith(it) }) }
        if (matches.size != 1) return false
        val found = matches.single()
        pending.remove(found)
        rest = rest.removePrefix(found)
        if (pending.isEmpty()) return rest.isEmpty()
        val separator = coordinationSeparators.firstOrNull { rest.startsWith(it) } ?: return false
        rest = rest.removePrefix(separator)
    }
    return false
}

/** Do not automatically commit distinct dates, evolution, mismatched cues, or unrelated facts.
 * The separately retained source edges still make each original independently inspectable. */
internal fun autoGroupSynthesis(
    anchor: MemoryAtom, donors: List<MemoryAtom>, summary: String, kind: String?,
    actual: Map<String, ReviewClaimAttribution>? = null,
): Boolean {
    if (donors.size == 1) return autoSynthesizable(anchor, donors.single(), summary, kind, actual)
    if (groupSynthesisText(anchor, donors, summary, kind) == null) return false
    val members = listOf(anchor) + donors
    if (donors.all { canCoalesce(anchor, it) && themeEligible(anchor, it) } &&
        stableSchemaSynthesis(members, summary, kind) &&
        (actual == null || sameVerifiedAuthor(members, actual) && members.all { actual[it.id]?.schemaGrounded == true })) return true
    if (kind != "theme") return false
    if (!extractiveSynthesisVerified(members, summary)) return false
    val merged = normalized(summary)
    if (members.any { member -> (anchoredCues(member.statement, groupCues) +
            anchoredCues(member.statement, groupNumbers)).any { it !in merged } }) return false
    return donors.all { themeEligible(anchor, it) && canCoalesce(anchor, it) &&
        polarityAnchors(it.statement) == polarityAnchors(anchor.statement) }
}
