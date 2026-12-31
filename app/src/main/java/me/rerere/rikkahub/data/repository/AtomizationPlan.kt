package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.ai.tools.findForbiddenMemoryContent
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import java.security.MessageDigest

@Serializable
internal data class AtomCandidate(
    val action: String,
    val statement: String,
    val source: String,
    val target: String? = null,
    val version: Long? = null,
    val confidence: Double = .0,
    val conflict: Boolean = false,
    val speaker: String? = null,
    val tags: List<String> = emptyList(),
    val ledgerId: String? = null,
    val evidenceAt: Long? = null,
    val context: List<AtomQuote> = emptyList(),
    val interpretation: String? = null,
    val stamp: String? = null,
    val needsInterpretation: Boolean = false,
    // Unverified model wording is shown only in the encrypted review queue.
    // Never use it as fact, evidence, ledger material, or an automatic edit.
    val suggestedInterpretation: String? = null,
    val modelInterpretationReview: Boolean = false,
    val semanticAuthority: String? = null,
    val semanticProof: String? = null,
    // Existing encrypted queues deserialize without the new optional field.
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val topic: String? = null,
) {
    val evidence: List<AtomQuote> get() = context.filterNot { it.after } +
        AtomQuote(source, statement, speaker, stamp = stamp) + context.filter { it.after }
    val sources: Set<String> get() = evidence.mapTo(linkedSetOf()) { it.source }
    // Persist the verified primary quote in the evidence layer even if no contextual
    // spans or valid interpretation were returned. Older/custom models can safely
    // fall back to the original wording without losing a reviewable source link.
    val sourceExcerpt: String? get() = evidence.joinToString("\n") { it.rendered() }
    val fact: String get() {
        val quote = interpretation ?: (if (context.isNotEmpty()) sourceExcerpt else null)
            ?: if (speaker == null) statement.trim() else "$speaker 说「$statement」"
        return when {
            "聊天上下文" in tags -> "聊天上下文（游戏或扮演）「$quote」"
            "创作设定" in tags -> "创作设定「$quote」"
            else -> quote
        }
    }
}

internal enum class AtomLane(val label: String) { KEEP("建议"), CHECK("待判断"), QUIET("低优先") }

// Discard actual diagnostics or machine instructions, not a person's
// long-term development habits merely because they mention builds or errors.
private val diagnosticMaterial = Regex(
    """(?im)^\s*(?:\x60{3}|at\s+[\w.$]+\(|Caused by:|Exception in thread|[\w.$]+Exception:|HTTP/\d|> Task :|BUILD FAILED|Request (?:Details|Headers)|Response Headers|timestampEpochMs:|diagnosticId:|(?:fun|class|import|package)\s+[\w.]+|你是一个|以下指令|系统消息)""",
)
// A bare pointer to a prompt or instructions is not a lasting personal fact.
// Keep genuine collaboration preferences, including technical terms, outside
// this exact non-memory command filter.
private val instructionOnly = Regex(
    """^(?:请)?记住(?:这段|这个|这些|上述|下列|以下)?(?:提示词|系统提示|系统指令|指令)[。！!：:\s]*$"""
)
private val lasting = Regex("约定|答应|说好|纪念|偏好|喜欢|习惯|决定|计划|打算|记住|我叫|住在|我来自|生日|讨厌|以后请|偏爱|我爱你|我也爱你")
internal fun AtomCandidate.reviewLane(): AtomLane = when {
    diagnosticMaterial.containsMatchIn(statement) || instructionOnly.matches(statement.trim()) -> AtomLane.QUIET
    needsInterpretation || conflict || action == "update" -> AtomLane.CHECK
    speaker != null || confidence < .7 -> AtomLane.CHECK
    action == "merge" || lasting.containsMatchIn(statement) || confidence >= .95 -> AtomLane.KEEP
    else -> AtomLane.CHECK
}

internal fun atomDigest(value: String) = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

internal fun resumePosition(keys: List<String>, cursor: Int, anchor: String?): Int {
    if (cursor <= 0 || anchor == null) return 0
    if (keys.getOrNull(cursor - 1) == anchor) return cursor
    return keys.indexOf(anchor) + 1
}

private val spaces = Regex("""[\s，。！,.!、]+""")
private val evidence =
    Regex(
        """^(?:请记住|记住|以后请|我(?:的|叫|是|在|爱吃|不爱吃|居住在|目前住在|现在住在|偏爱|住在|来自|喜欢|不喜欢|不再喜欢|讨厌|偏好|想要|决定|计划|希望|打算|习惯|最爱|更喜欢)|我们(?:决定|约定|以后|计划)|I (?:prefer|live in|like|love|hate|am|decided)|my \w+ is )""",
        RegexOption.IGNORE_CASE
    )
private val shared = Regex("^我(?:也)?爱你$|咱们|我们|约定|答应|说好|一起|纪念日|最喜欢|以后都|习惯|决定|偏好|记得|打算|希望|喜欢|不爱|讨厌|坚持|偏爱|Aire", RegexOption.IGNORE_CASE)
internal fun extractableMemory(text: String) = !secret.containsMatchIn(text) &&
    findForbiddenMemoryContent(text) == null

private val secret =
    Regex("""密码|令牌|密钥|验证码|不要记|别记|不准记|password|api[ _-]?key|token[=:]|sk-|https?://""", RegexOption.IGNORE_CASE)
private fun meaning(s: String) = s.lowercase().replace(spaces, "").removePrefix("请记住").removePrefix("记住")
    .replace("我更喜欢", "我喜欢").replace("偏爱", "喜欢").replace("最爱", "喜欢").replace("偏好", "喜欢")
    .replace("讨厌", "不喜欢").replace("家乡是", "来自")
    .replace("我的名字是", "我叫").replace("我的来自", "我来自").replace("我居住在", "我住在")
    .replace("我目前住在", "我住在").replace("我现在住在", "我住在")
    .replace("iprefer", "ilike").replace("ilove", "ilike")
    .replace("我爱吃", "我喜欢吃").replace("我不爱吃", "我不喜欢吃")
private val exclusive = listOf("我叫", "我来自", "我住在", "我的生日是", "我的专业是", "我的生日在", "ilivein", "mynameis")
internal fun reviewMatchKey(statement: String): String = meaning(statement)
/** One proposition per source; identical full quotes can support distinct facts. */
internal fun AtomCandidate.proposalKey(): String =
    atomDigest(source + "\u0000" + meaning(interpretation ?: suggestedInterpretation ?: fact))
private fun polarity(s: String) = s.replace("不喜欢", "喜欢").replace("ihate", "ilike")

internal fun identifyConflicts(rows: List<AtomCandidate>): List<AtomCandidate> {
    fun family(key: String) = exclusive.firstOrNull { key.startsWith(it) } ?: polarity(key)
    val conflicts = rows.filter { it.action != "skip" }.groupBy { family(meaning(it.fact)) }
        .filterValues { group -> group.map { meaning(it.fact) }.distinct().size > 1 }.keys
    return rows.map {
        if (family(meaning(it.fact)) in conflicts) it.copy(conflict = true, confidence = .35) else it
    }
}

internal fun candidatesForReview(
    fresh: List<AtomCandidate>, auto: List<AtomCandidate>, room: Int,
): List<AtomCandidate> {
    val available = fresh.filter { it !in auto }.distinctBy { it.proposalKey() }
    // Real conflicts/corrections, ledger differences and supported model proposals
    // are never silently dropped by the presentation quota. Bounded UI pages
    // are independent of this durable evidence queue.
    val important = available.filter { it.conflict || it.action == "update" || it.ledgerId != null ||
        it.explicitInterpretationCandidate() || it.confidence >= .95 && it.stamp != null && it.interpretation != null ||
        it.needsInterpretation && it.modelInterpretationReview &&
            it.suggestedInterpretation != null && it.confidence >= .4 }
    return important + available.filter { it !in important && it.confidence >= .4 }
        .sortedByDescending { it.confidence }.take(room.coerceAtLeast(0))
}

// UI presentation is bounded, never persistence of a verified paid response.
internal const val ATOM_REVIEW_PAGE_SIZE = 24
internal fun atomReviewPage(rows: List<AtomCandidate>, page: Int): List<AtomCandidate> {
    val from = (page.coerceAtLeast(0).toLong() * ATOM_REVIEW_PAGE_SIZE).coerceAtMost(rows.size.toLong()).toInt()
    return rows.subList(from, (from + ATOM_REVIEW_PAGE_SIZE).coerceAtMost(rows.size))
}

internal fun AtomCandidate.explicitInterpretationCandidate(): Boolean = needsInterpretation && modelInterpretationReview && action == "create" &&
    !conflict && ledgerId == null && confidence >= .95 && stamp != null

// A pair of UTF-16 code units fits losslessly in one Int. Keep the original windowed(2)
// set semantics (including emoji and repeated pairs) without a String and hash entry per pair.
internal fun atomPairs(text: String): IntArray {
    if (text.length < 2) return IntArray(0)
    val pairs = IntArray(text.length - 1) { (text[it].code shl 16) or text[it + 1].code }
    pairs.sort()
    var n = 1
    for (i in 1 until pairs.size) if (pairs[i] != pairs[n - 1]) pairs[n++] = pairs[i]
    return if (n == pairs.size) pairs else pairs.copyOf(n)
}

internal fun sharedAtomPairs(first: IntArray, second: IntArray): Int {
    var left = 0
    var right = 0
    var count = 0
    while (left < first.size && right < second.size) {
        when {
            first[left] < second[right] -> left++
            first[left] > second[right] -> right++
            else -> {
                count++
                left++
                right++
            }
        }
    }
    return count
}

/** Local, conservative extraction. No provider calls, quoted tool output or cross-library matches. */
internal class AtomizationPlan(atoms: List<MemoryAtom>) {
    private val ledger = LedgerIndex(atoms)
    private val indexed = atoms.filter {
        it.state != MemoryAtomState.TOMBSTONED &&
            !(it.sourceKind == "MARKDOWN" && it.sourceRef == AIRE_LEDGER_LOCAL)
    }.map { meaning(it.statement) to it }
    private val seen = mutableSetOf<String>()
    private val excerpts = indexed.asSequence().map { it.second }
        .filter { it.sourceKind == "CHAT" && !it.sourceExcerpt.isNullOrBlank() }
        .groupBy { it.sourceRef }
    private val features by lazy(LazyThreadSafetyMode.NONE) { indexed.map { (key, _) -> atomPairs(key) } }

    // Keep fuzzy matches in review. Similar word pairs alone never authorize an edit.
    private fun closestPhrase(key: String): Pair<String, MemoryAtom>? {
        if (key.length < 8) return null
        val query = atomPairs(key)
        var score = .75
        var best: Int? = null
        for ((i, row) in features.withIndex()) {
            if (row.size !in (query.size * .6).toInt()..(query.size * 1.6).toInt()) continue
            val match = 2.0 * sharedAtomPairs(query, row) / (row.size + query.size)
            if (match > score) {
                best = i
                score = match
            }
        }
        return best?.let(indexed::get)
    }

    fun candidates(
        source: String, text: String, speaker: String? = null, selected: Boolean = false, label: EvidenceLabel? = null,
        context: List<AtomQuote> = emptyList(), interpretation: String? = null, stamp: String? = null,
        semanticVerified: Boolean = false, suggestion: String? = null,
    ): List<AtomCandidate> {
        val tags = buildList {
            if (speaker != null) add("助手")
            if (label != null) {
                if (label.topic !in this) add(label.topic)
                return@buildList
            }
            if (Regex("约定|答应|说好|以后").containsMatchIn(text)) add("约定")
            if (Regex("偏好|习惯|爱吃|讨厌|喜欢|偏爱").containsMatchIn(text)) add("偏好")
            if (Regex("咱们|我们|一起|纪念").containsMatchIn(text)) add("共同经历")
            if (Regex("打算|计划|决定").containsMatchIn(text)) add("计划")
            if (isEmpty()) add("日常")
        }
        if (secret.containsMatchIn(text)) return emptyList()
        val parts = if (selected || context.isNotEmpty()) listOf(text) else text.split('。', '\n', '！', '；')
        return parts.mapNotNull { raw ->
            val value = raw.trim()
            if (!primaryQuoteLength(value) || (!selected && !evidence.containsMatchIn(value) && !shared.containsMatchIn(value)) || '?' in value || '？' in value ||
                findForbiddenMemoryContent(value) != null) {
                return@mapNotNull null
            }
            if (context.isEmpty() && (needsAntecedent(value) || shortPreference(value))) return@mapNotNull null
            val literal = supportedInterpretation(interpretation, value, context.map { it.quote }, speaker ?: "隐")
            val base = AtomCandidate("create", value, source, speaker = speaker, tags = tags, context = context,
                interpretation = literal, stamp = stamp, suggestedInterpretation = suggestion.takeIf { literal == null && !semanticVerified },
                topic = label?.topic?.takeIf { it in evidenceTopics })
            val proposed = if (semanticVerified && interpretation != null)
                base.withLocalInterpretation(interpretation, "verified_model") else base
            if (shortPreference(value) && (!selected || proposed.interpretation == null)) return@mapNotNull null
            if (proposed.fact.length > 2000 || proposed.sourceExcerpt?.let { !extractableMemory(it) } == true) return@mapNotNull null
            // A complete source may express multiple independent facts. Match
            // the semantic proposition, never discard every item sharing its quote.
            val proposal = proposed.interpretation ?: proposed.suggestedInterpretation ?: proposed.fact
            val key = meaning(proposal)
            if (excerpts[source].orEmpty().any { existing ->
                    meaning(existing.statement) == key &&
                    existing.sourceExcerpt?.contains(AtomQuote(source, value, speaker).rendered()) == true
                }) return@mapNotNull null
            if (key.isBlank()) return@mapNotNull null
            if (key.length < 3 || !seen.add("$source\u0000$key")) return@mapNotNull AtomCandidate("skip", value, source)
            if (proposed.interpretation == null && proposed.suggestedInterpretation != null)
                return@mapNotNull proposed.copy(confidence = label?.confidence ?: .0, needsInterpretation = true,
                    modelInterpretationReview = label != null)
            if (label?.topic in setOf("聊天上下文", "创作设定")) {
                if (indexed.any { it.first == key && it.second.sourceRef == source }) return@mapNotNull null
                return@mapNotNull proposed.copy(confidence = label?.confidence ?: 0.0)
            }
            if (speaker == null) {
                val comparison = ledger.match(proposed.interpretation ?: value)
                if (comparison != null) {
                    if (comparison.duplicate || indexed.any { it.first == key && it.second.sourceRef == source }) {
                        return@mapNotNull proposed.copy(action = "skip")
                    }
                    // A changed preference or detail needs the original quote alongside the ledger.
                    // Never update the read-only Markdown atom, even for a high-confidence model answer.
                    return@mapNotNull proposed.copy(confidence = .45, conflict = true, ledgerId = comparison.id)
                }
            }
            val slot = exclusive.firstOrNull { key.startsWith(it) }
            val match = (if (speaker == null) indexed else indexed.filter { it.second.statement.startsWith("$speaker 说「") }).firstOrNull { it.first == key } ?: indexed.firstOrNull {
                polarity(it.first) == polarity(key) || (slot != null && it.first.startsWith(slot))
            } ?: indexed.firstOrNull {
                it.first.length >= 6 && (it.first.startsWith(key) || key.startsWith(it.first)) && key.length >= 6
            }
                ?: closestPhrase(key)?.takeIf { (speaker != null) == it.second.statement.contains(" 说「") }
            if (match == null) {
                val direct = value.startsWith("记住") || value.startsWith("请记住") || slot != null
                return@mapNotNull proposed.copy(confidence = label?.confidence ?: if (direct && speaker == null && !selected) .96 else .78)
            }
            val (existing, atom) = match
            val action = when {
                existing == key && (atom.sourceRef == source || atom.sourceKind == "MARKDOWN") -> "skip"
                atom.sourceKind == "MARKDOWN" -> "create"
                existing == key && (atom.event != null || atom.place != null || atom.change != null || atom.people.isNotEmpty() || atom.occurredAt != null) -> "create"
                existing == key -> "merge"
                else -> "update"
            }
            val conflict = existing != key || atom.pinned
            proposed.copy(
                action = action,
                target = atom.id.takeUnless { action == "create" },
                version = atom.updatedAt.takeUnless { action == "create" },
                confidence = if (conflict) .45 else .93,
                conflict = conflict,
            )
        }
    }
}
