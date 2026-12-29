package me.rerere.rikkahub.data.repository

/** Conservative clause grounding: lexical overlap is not evidence of who did what. */
private val predicate = Regex("不喜欢|不偏爱|不偏好|不爱吃|不爱|讨厌|偏爱|偏好|喜欢|爱吃|不想要|不想|不要|想要|希望|不愿|愿意|不会买|会买|不购买|购买|不买|买|不能|可以|决定|打算|计划|选择|约定|拒绝")
private val padding = Regex("^(?:嗯|呃|啊|其实|平时|真的|就是|[\\s、])+")
private val degree = Regex("(?:平时|其实|真的|一直|很|挺|特别|也|更|最|超)+$")
private val sentenceEnding = Regex("[。！!?？\\s]+$")
// A particle separated from an object by whitespace is syntactically distinct.
// Bare 吧/呢/了 can instead be the final character of a noun/name; deleting
// them is not a harmless normalization (书吧, 网吧, 毛呢, etc.).
private val separatedParticle = Regex("\\s+(?:啦|呀|啊|哦|嘛)$")
private val referenceObject = Regex("^(?:这[个位件款种只项些样]|那[个位件款种只项些样]|这个|那个|它|这|那)$")
private val reported = Regex("说|表示|认为|觉得|听说|据说|告诉|转述|[「」“”\"]")

private fun surface(value: String): String = value.trim().replace(sentenceEnding, "").trim()
private fun clean(value: String): String = surface(value).replace(padding, "").trim()
private fun compact(value: String): String = surface(value).filter { it.isLetterOrDigit() }.lowercase()

private fun objectText(value: String): String {
    val literal = surface(value)
    // No unsegmented Chinese letter is discarded, even in a conversational
    // sentence. A clearly separated affirmative interjection can be ignored;
    // 吧/呢/了 are also modal, interrogative or aspect markers, so even when
    // separated they are not erased automatically.
    return literal.replace(separatedParticle, "").trim()
}

private data class Claim(val subject: String, val action: String, val target: String)

private fun canonicalAction(word: String): String = when (word) {
    "偏爱", "偏好" -> "喜欢"
    "不偏爱", "不偏好" -> "不喜欢"
    else -> word
}

private fun claims(text: String, author: String?): List<Claim>? {
    val result = mutableListOf<Claim>()
    // A missing subject may inherit only within a comma-linked clause. A new
    // sentence cannot borrow a person or target from an unrelated assertion.
    var previous: String?
    var seenSentence = false
    for (sentence in text.split(Regex("[。！？!?；;\\n]"))) {
        previous = null
        for (raw in sentence.split('，', ',')) {
            val clause = surface(raw)
            if (clause.isBlank()) continue
            val verbs = predicate.findAll(clause).toList()
            if (verbs.size != 1) return null
            val verb = verbs.single()
            val originalPrefix = clause.substring(0, verb.range.first)
            val rawPrefix = clean(originalPrefix)
            val comparison = Regex("[更最]$").find(rawPrefix)?.value.orEmpty()
            val prefix = rawPrefix.replace(degree, "").trim()
            if (reported.containsMatchIn(prefix)) return null
            val subject = when (prefix) {
                "我" -> author ?: "@first-person"
                "" -> previous ?: if (seenSentence) return null else author ?: "@first-person"
                else -> compact(prefix).takeIf(String::isNotBlank) ?: return null
            }
            val target = objectText(clause.substring(verb.range.last + 1))
            result += Claim(subject, comparison + canonicalAction(verb.value), if (referenceObject.matches(target)) "@reference" else compact(target))
            previous = subject
        }
        if (previous != null) seenSentence = true
    }
    return result.takeIf { it.isNotEmpty() }
}

private fun sameSubject(source: String, proposed: String): Boolean = source == proposed

/** The independent semantic verifier may establish natural synonyms, but it
 * cannot endorse a proposal that simply chops off part of a known lexical
 * object. Only a conventional affirmative particle with an explicit speaking
 * cue outside the object may proceed to the independent model for checking. */
internal fun predicateObjectBoundarySafe(summary: String, primary: String, author: String): Boolean {
    val who = compact(author)
    // An unrelated second sentence does not erase the guard on a parseable
    // first assertion. This partial parsing can only reject, never prove a fact.
    fun recognized(value: String) = claims(value, who) ?: value.split(Regex("[。！？!?；;\\n]"))
        .flatMap { claims(it, who).orEmpty() }
    val source = recognized(primary)
    val proposed = recognized(summary)
    val prefix = predicate.find(primary)?.let { primary.substring(0, it.range.first).trim() }.orEmpty()
    val conversational = padding.containsMatchIn(prefix) || degree.containsMatchIn(prefix)
    val particles = setOf("啦", "呀", "啊", "哦", "嘛")
    for (claim in proposed) {
        if (claim.target.isBlank() || claim.target == "@reference") continue
        fun family(action: String) = action.removePrefix("更").removePrefix("最")
        val related = source.filter { sameSubject(it.subject, claim.subject) && family(it.action) == family(claim.action) &&
            it.target.isNotBlank() && it.target != "@reference" }
        if (related.any { it.target == claim.target }) continue
        for (original in related) {
            // Removing a purely grammatical 的 must not evade detection of a
            // simultaneous lexical truncation. This comparison never grants
            // synonym equivalence: it is only a rejection guard.
            val reducedClaim = claim.target.replace("的", "")
            val reducedOriginal = original.target.replace("的", "")
            if (claim.target !in original.target && (reducedClaim.isBlank() || reducedClaim == reducedOriginal || reducedClaim !in reducedOriginal)) continue
            if (original.target.startsWith(claim.target) && conversational &&
                original.target.removePrefix(claim.target) in particles) continue
            return false
        }
    }
    return true
}

private fun supportedObject(target: String, context: List<String>): Boolean = context.any { turn ->
    val question = surface(turn).removeSuffix("怎么样").removeSuffix("吗")
    val item = question.replace(Regex("^(?:换成|选|你(?:更)?喜欢|(?:更)?喜欢|你觉得|你看)"), "")
    compact(item) == target
}

/** Literal wording is a valid evidence span, but not always a finished atomic
 * interpretation. Compact single-subject factual clauses can already be atomic;
 * longer unanalysed narration remains a review suggestion. Wording explicitly
 * designated by the speaker as an agreement/name/phrase may be preserved. */
internal fun unrefinedLiteralEcho(summary: String, primary: String, author: String): Boolean {
    val raw = primary.filter { it.isLetterOrDigit() }.lowercase()
    val proposed = summary.filter { it.isLetterOrDigit() }.lowercase()
    val firstPersonRename = raw.startsWith("我") && proposed == compact(author) + raw.removePrefix("我")
    if (raw != proposed && !firstPersonRename) return false
    val explicitWording = Regex("^(?:请记住|记住)(?:这句话|这个称呼|这几个字|原话|我的名字|我的称呼)|^(?:我们|咱们)(?:明确)?约定|^我叫")
    if (explicitWording.containsMatchIn(primary.trim())) return false
    val parsed = claims(primary, compact(author))
    val claim = parsed?.singleOrNull()
    val noPadding = surface(primary) == clean(primary)
    // A compact contrast between two objects of the same preference is already
    // a single useful comparison. Preserve both poles, rather than forcing the
    // model to remove one or to invent a paraphrase merely to pass a rule.
    val contrast = parsed?.takeIf { it.size == 2 }?.let { pair ->
        val a = pair[0]; val b = pair[1]
        a.subject == b.subject && a.subject.isNotBlank() &&
            setOf(a.action, b.action) == setOf("喜欢", "不喜欢") &&
            a.target !in setOf("", "@reference") && b.target !in setOf("", "@reference") &&
            a.target != b.target && raw.length <= 24 &&
            predicateGrounded(summary, primary, emptyList(), author, complete = true)
    } == true
    // Long narration or unrelated multi-fact echo is not proven distilled.
    val alreadyAtomic = claim != null && claim.subject.isNotBlank() &&
        claim.target !in setOf("", "@reference") && raw.length <= 16
    // The parsed subject already rejects reported speech. A report verb in
    // the object (e.g. 小说) does not make an ordinary preference narration.
    return !((alreadyAtomic || contrast) && noPadding)
}

internal fun predicateGrounded(summary: String, primary: String, context: List<String>, author: String? = null,
    complete: Boolean = false): Boolean {
    // A complete quoted/reported utterance is not the current writer's own claim.
    if (Regex("[「」“”\"]").containsMatchIn(primary)) return summary.trim() == primary.trim()
    val normalizedAuthor = author?.let(::compact)
    val source = claims(primary, normalizedAuthor)
    val proposed = claims(summary, normalizedAuthor)
    if (source != null && proposed != null) {
        fun matches(evidence: Claim, claim: Claim) =
            sameSubject(evidence.subject, claim.subject) && evidence.action == claim.action &&
                (evidence.target.isNotBlank() && evidence.target != "@reference" && evidence.target == claim.target ||
                    source.size == 1 && evidence.target in setOf("", "@reference") &&
                    claim.target.isNotBlank() && supportedObject(claim.target, context))
        return proposed.all { claim -> source.any { evidence -> matches(evidence, claim) } } &&
            (!complete || source.all { evidence -> proposed.any { claim -> matches(evidence, claim) } })
    }
    // Unknown or multi-predicate grammar is not automatically asserted from
    // bag-of-words similarity. Keep exact, independently readable wording and
    // simple first-person substitution; everything else stays a review candidate.
    val original = compact(primary)
    val meaning = compact(summary)
    return meaning == original || original.startsWith("我") &&
        normalizedAuthor?.let { meaning == it + original.removePrefix("我") } == true
}

