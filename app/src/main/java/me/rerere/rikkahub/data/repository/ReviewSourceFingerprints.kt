package me.rerere.rikkahub.data.repository

import kotlinx.coroutines.CancellationException
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.archive.ChatMessageTime
import me.rerere.rikkahub.data.archive.sourceClock
import kotlinx.serialization.json.JsonArray

/** Material stays local. Only the opaque hash is persisted in the review snapshot. */
internal data class ReviewSourceProof(val line: EvidenceLine, val permissionStamp: String, val clock: String,
    val authorKey: String? = null, val sourceClock: ChatMessageTime? = null)

/** Ephemeral actual-source attribution, never model input or persisted as proof of a future write. */
internal data class ReviewClaimAttribution(val authorKey: String, val primarySource: String, val exactPrimary: Boolean,
    val claimStamp: String, val schemaGrounded: Boolean = false, val stableFacts: String? = null,
    val timelessFacts: Boolean = false)

internal fun reviewClaimAttribution(atom: MemoryAtom, edges: Set<Pair<String, String>>,
    proofs: Map<String, ReviewSourceProof>): ReviewClaimAttribution? {
    val primary = atom.sourceRef ?: return null
    if (atom.sourceKind != AtomicMemoryRepository.CHAT_SOURCE) return null
    val actual = proofs[primary]?.takeIf { it.line.source == primary && it.permissionStamp.isNotBlank() } ?: return null
    val author = actual.authorKey ?: return null
    // Context may involve different speakers. Such cases can be inspected by a
    // human, but cannot prove that two independent first-person claims belong to one person.
    if (edges.isEmpty() || (AtomicMemoryRepository.CHAT_SOURCE to primary) !in edges ||
        edges.any { (kind, ref) -> kind != AtomicMemoryRepository.CHAT_SOURCE ||
            proofs[ref]?.let { it.authorKey == author && it.line.source == ref && it.permissionStamp.isNotBlank() } != true }) return null
    val originals = edges.sortedBy { it.second }.map { proofs.getValue(it.second).line }
    val facts = stableFactProof(atom, originals)
    return ReviewClaimAttribution(author, primary, atom.statement.trim() == actual.line.text.trim(), atomDigest(atom.statement),
        facts != null, facts, facts != null && timelessStableFact(atom, originals))
}

private val stableDuplicateCue = Regex("喜欢|偏好|习惯|长期约定|长期计划|prefer|likes?|habit|always", RegexOption.IGNORE_CASE)
private val episodicDuplicateCue = Regex("昨天|今天|明天|刚才|上次|那次|这次|那天|当天|当时|去年|上周|本周|这周|曾经|以前|现在|取消|改变|不再|后来|周[一二三四五六日天]|\\d|yesterday|today|tomorrow|last time|used to|previous", RegexOption.IGNORE_CASE)

private fun stableDuplicate(atom: MemoryAtom): Boolean = atom.event == null && atom.place == null && atom.change == null &&
    atom.tags.any { it in setOf("偏好", "长期偏好", "约定", "长期约定") } &&
    stableDuplicateCue.containsMatchIn(atom.statement) && !episodicDuplicateCue.containsMatchIn(atom.statement)

internal fun sameVerifiedAuthor(rows: List<MemoryAtom>, claims: Map<String, ReviewClaimAttribution>): Boolean =
    rows.isNotEmpty() && rows.map { atom -> claims[atom.id]?.takeIf {
        it.primarySource == atom.sourceRef && it.claimStamp == atomDigest(atom.statement)
    }?.authorKey ?: return false }.distinct().size == 1

/** Candidate only, never automatic merge proof. Events and changed circumstances stay distinct. */
internal fun reviewStableDuplicateCandidate(a: MemoryAtom, b: MemoryAtom): Boolean =
    a.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED &&
    b.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED &&
    stableDuplicate(a) && stableDuplicate(b) &&
    a.reviewText() == b.reviewText() &&
    canCoalesce(a.copy(state = me.rerere.rikkahub.data.model.MemoryAtomState.ACTIVE),
        b.copy(state = me.rerere.rikkahub.data.model.MemoryAtomState.ACTIVE, occurredAt = a.occurredAt))

internal fun verifiedTimelessDuplicate(a: MemoryAtom, b: MemoryAtom, claims: Map<String, ReviewClaimAttribution>): Boolean {
    if (!sameVerifiedAuthor(listOf(a,b), claims) || !stableDuplicate(a) || !stableDuplicate(b) ||
        !canCoalesce(a, b.copy(occurredAt = a.occurredAt))) return false
    val x = claims.getValue(a.id); val y = claims.getValue(b.id)
    return x.timelessFacts && y.timelessFacts && x.stableFacts != null && x.stableFacts == y.stableFacts
}

/** Identical spelling is just a candidate. Across distinct sources only stable,
 * eventless claims with actual matching speakers may be deduplicated automatically. */
internal fun verifiedCrossGalaxyFact(a: MemoryAtom, b: MemoryAtom, claims: Map<String,ReviewClaimAttribution>): Boolean {
    if (verifiedSameFact(a, b, claims)) return true
    if (!canCoalesce(a, b) || !sameVerifiedAuthor(listOf(a, b), claims) ||
        !stableDuplicate(a) || !stableDuplicate(b)) return false
    val left = claims.getValue(a.id); val right = claims.getValue(b.id)
    return left.primarySource == a.sourceRef && right.primarySource == b.sourceRef &&
        left.stableFacts != null && left.stableFacts == right.stableFacts
}

internal fun verifiedSameFact(a: MemoryAtom, b: MemoryAtom, claims: Map<String, ReviewClaimAttribution>): Boolean {
    if (verifiedTimelessDuplicate(a, b, claims)) return true
    if (!sameFact(a, b) || !sameVerifiedAuthor(listOf(a, b), claims)) return false
    val x = claims.getValue(a.id); val y = claims.getValue(b.id)
    return x.exactPrimary && y.exactPrimary && x.primarySource == a.sourceRef && y.primarySource == b.sourceRef &&
        (x.primarySource == y.primarySource || stableDuplicate(a) && stableDuplicate(b))
}

private fun reviewUuid(value: String): Uuid? =
    try { Uuid.parse(value).takeIf { it.toString() == value } } catch (_: IllegalArgumentException) { null }

internal fun reviewChatReference(ref: String): Pair<String, String>? {
    val parts = ref.split('#')
    if (parts.size != 2 || parts.any { reviewUuid(it) == null }) return null
    return parts[0] to parts[1]
}

private fun reviewAssistantAllowed(assistant: Assistant, library: String, requireModelEnabled: Boolean): Boolean =
    assistant.memoryId == library && !assistant.isSecretary && assistant.enableMemory &&
        (!requireModelEnabled || assistant.atomizationModelEnabled)

private fun permissionStamp(assistant: Assistant) = atomDigest(
    listOf(assistant.id, assistant.memoryId, assistant.useGlobalMemory, assistant.isSecretary,
        assistant.enableMemory, assistant.atomizationModelEnabled,
        assistant.recallPolicy.revision, assistant.recallPolicy.current).joinToString("\u0000")
)

/** A legacy substring can identify an already-authorized source, not establish
 * the stored proposition. Keep the locator separate from mutation/ledger proof.
 * Even a locator fails when an omitted denial, speaker, question, condition or
 * temporal qualification could make the old pointer misleading. */
private val locatorBoundary = setOf('。', '！', '？', ';', '；', '.', '!', '?', '\n')
private val locatorQualification = Regex("""不|没|未|否认|拒绝|讨厌|以前|曾经|过去|现在|后来|当时|原先|如果|假如|除非|只有|也许|可能|还是|或者|或是|据说|说|表示|认为|提问|问|告诉|[「」『』“”‘’\"]|吗|怎么样|\b(?:not|no|never|said|says|if|unless|formerly|but|maybe|might|or)\b""", RegexOption.IGNORE_CASE)

private fun legacyLocatorQuote(text: String, quote: String): Boolean {
    if (quote.isBlank() || adjacentWithdrawal(text, quote)) return false
    if (quoteContextIntact(text, quote)) return true
    var at = text.indexOf(quote)
    if (at < 0) return false
    while (at >= 0) {
        var left = at; var right = at + quote.length
        while (left > 0 && text[left - 1] !in locatorBoundary) left--
        if (quote.last() !in locatorBoundary) while (right < text.length && text[right] !in locatorBoundary) right++
        if (right < text.length && text[right] in setOf('?', '？') && quote.last() !in setOf('?', '？') ||
            locatorQualification.containsMatchIn(text.substring(left, at)) ||
            locatorQualification.containsMatchIn(text.substring(at + quote.length, right)) ||
            // A clipped pointer inside reported speech spanning a sentence is
            // not reauthorizable. Full original quotes are handled above.
            text.substring(0, at).any { it in "「『“‘\"" } || text.substring(at + quote.length).any { it in "」』”’\"" }) return false
        at = text.indexOf(quote, at + quote.length)
    }
    return true
}

private fun strictReviewQuote(atom: MemoryAtom, line: EvidenceLine, quote: String): Boolean {
    if (adjacentWithdrawal(line.text, quote)) return false
    return quoteContextIntact(line.text, quote, supportingContext = line.source != atom.sourceRef)
}

/**
 * Validate each available excerpt against the actual selected sources. Raw
 * legacy display lines and the rendered author/quote format are both supported.
 * Display concatenation/capping is not canonical provenance: only the caller's
 * independently verified lineage may extend coverage beyond the capped display.
 */
private fun excerptsMatch(atom: MemoryAtom, excerpt: String, lines: List<EvidenceLine>, verifiedLineage: Boolean,
    locatorOnly: Boolean): Boolean {
    if (excerpt.isBlank() || lines.isEmpty()) return false
    fun matches(line: EvidenceLine, quote: String) = if (locatorOnly) legacyLocatorQuote(line.text, quote)
        else strictReviewQuote(atom, line, quote)
    val exact = lines.filter { matches(it, excerpt) }.mapTo(linkedSetOf()) { it.source }
    if (exact.size == lines.size) return true
    val capped = verifiedLineage && excerpt.length >= 4799
    val used = linkedSetOf<String>()
    val startsRendered = Regex("""^([^：]+)：「(.*)$""")
    val display = excerpt.split('\n')
    var index = 0
    while (index < display.size) {
        val part = display[index++]
        if (part.isBlank()) continue
        val start = startsRendered.matchEntire(part)
        val author: String?
        val quote: String
        if (start != null) {
            author = start.groupValues[1]
            val accumulated = StringBuilder(start.groupValues[2])
            while (!accumulated.endsWith("」") && index < display.size) {
                accumulated.append('\n').append(display[index++])
            }
            if (!accumulated.endsWith("」") && !capped) return false
            quote = accumulated.toString().removeSuffix("」")
        } else {
            author = null
            quote = part
        }
        val supporting = lines.filter { line ->
            quote.isNotBlank() && (author == null || (line.speaker ?: "隐") == author) &&
                matches(line, quote)
        }
        if (supporting.isEmpty()) {
            // 4800-character display truncation may split the final author
            // label or closing quote. This is permitted only for trusted prior
            // lineage and only after some complete display material was grounded.
            if (capped && index == display.size && used.isNotEmpty()) break
            return false
        }
        used += supporting.map { it.source }
    }
    return used.isNotEmpty() && (capped || lines.all { it.source in used })
}

internal fun reviewSourceFingerprint(
    atom: MemoryAtom, edges: Set<Pair<String, String>>, proofs: Map<String, ReviewSourceProof>,
    verifiedLineage: Boolean = false,
    onRecovered: ((String) -> Unit)? = null,
): String? = sourceFingerprint(atom, edges, proofs, verifiedLineage, locatorOnly = false, onRecovered = onRecovered)

/** Read-only source locator. Domain-separated from spend/write proof so a
 * stored locator can never match a ReviewProgress originalStamps entry. */
internal fun reviewSourceLocatorFingerprint(atom: MemoryAtom, edges: Set<Pair<String, String>>,
    proofs: Map<String, ReviewSourceProof>): String? = sourceFingerprint(atom, edges, proofs,
    verifiedLineage = false, locatorOnly = true)

private fun sourceFingerprint(atom: MemoryAtom, edges: Set<Pair<String, String>>, proofs: Map<String, ReviewSourceProof>,
    verifiedLineage: Boolean, locatorOnly: Boolean, onRecovered: ((String) -> Unit)? = null): String? {
    val primary = atom.sourceRef ?: return null
    if (atom.sourceKind != AtomicMemoryRepository.CHAT_SOURCE || edges.isEmpty() ||
        (AtomicMemoryRepository.CHAT_SOURCE to primary) !in edges) return null
    if (edges.any { (kind, ref) -> kind != AtomicMemoryRepository.CHAT_SOURCE || reviewChatReference(ref) == null }) return null
    val references = edges.map { it.second }.sorted()
    val matched = references.map { ref ->
        proofs[ref]?.takeIf { it.line.source == ref && it.permissionStamp.isNotBlank() } ?: return null
    }
    val lines = matched.map { it.line }
    val excerpt = atom.sourceExcerpt.orEmpty()
    val direct = excerptsMatch(atom, excerpt, lines, verifiedLineage, locatorOnly)
    // Compatibility for a real old record: a weak locator never upgrades itself.
    // Independently prove the entire stored fact from the current complete sources,
    // with one actual author identity for all of them. No partial target, inferred
    // cross-person meaning, or merely overlapping words can satisfy this gate.
    val recovered = !locatorOnly && !direct && excerptsMatch(atom, excerpt, lines, false, locatorOnly = true) &&
        matched.map { it.authorKey }.distinct().singleOrNull() != null &&
        (stableFactProof(atom, lines) != null || lines.size == 1 && atom.statement.trim() == lines.single().text.trim())
    if (!direct && !recovered) return null
    // An old excerpt is never the wire evidence for a recovered assertion.
    // Current complete source lines are already authorised and read here;
    // only hand them to the in-memory caller after the strict proof succeeds.
    if (recovered) onRecovered?.invoke(lines.joinToString("\n") { "${it.speaker ?: "隐"}：「${it.text}」" })
    // Length-prefix the variable fields so raw text cannot construct a collision.
    val material = buildString {
        fun field(v: String) { append(v.length).append(':').append(v) }
        field(when { locatorOnly -> "review-source-locator-v1"; recovered -> "review-live-source-v3-full-recovered"; else -> "review-live-source-v1" }); field(atom.memoryId); field(primary)
        for (source in matched) {
            field(source.line.source); field(source.line.stamp); field(source.line.speaker.orEmpty())
            field(source.permissionStamp); field(source.clock)
        }
    }
    return atomDigest(material)
}

/** An authored local note is its own source. It is not a fabricated CHAT
 * message. Only the real local create receipt for the selected Agent may
 * authorize it, and never a merged/foreign manual provenance edge. */
internal suspend fun verifiedManualReviewOriginal(
    editor: MemoryAtomEditService, settings: Settings, owner: Assistant,
    atom: MemoryAtom, edges: Set<Pair<String, String>>, scopes: Map<String, String>,
    requireModelEnabled: Boolean = true,
): String? {
    val live = settings.getAssistantById(owner.id)
        ?.takeIf { reviewAssistantAllowed(it, owner.memoryId, requireModelEnabled) } ?: return null
    val guard = RecallIntent("")
    if (atom.memoryId != live.memoryId || atom.id in scopes ||
        atom.sourceKind != "MANUAL" || atom.sourceRef != atom.id ||
        edges != setOf("MANUAL" to atom.id) || guard.personal(atom) ||
        guard.maintenanceRestricted(atom)) return null
    val proof = try {
        editor.manualSourceProof(live.memoryId, live.id.toString(), AtomRevision(atom, edges, "library"))
    } catch (e: CancellationException) { throw e }
    catch (_: IllegalArgumentException) { return null }
    catch (_: IllegalStateException) { return null }
    return atomDigest("manual-review-v1/" + permissionStamp(live) + "/" + proof +
        "/" + segmentEvidenceVersion(atom, edges, "library"))
}

/**
 * Resolve only requested CHAT references from currently selected Room message
 * versions. No fallback to copied snippets, archive nodes, hidden versions or
 * arbitrary tags. Perform once before disclosure, then again inside the caller's
 * Room write transaction with current settings/edges/scopes/archive exclusions.
 * The caller must check every member's hash against its persisted baseline before
 * any mutation and separately verify its live operation grant.
 */
internal suspend fun liveReviewSourceFingerprints(
    archive: ConversationRepository, settings: Settings, owner: Assistant,
    atoms: List<MemoryAtom>, edges: Map<String, Set<Pair<String,String>>>,
    scopes: Map<String,String> = emptyMap(), excludedWindows: Set<String> = emptySet(),
    verifiedLineage: Set<String> = emptySet(),
    claimAuthors: MutableMap<String, ReviewClaimAttribution>? = null,
    requireModelEnabled: Boolean = true,
    // Optional local diagnostic only; never enters the returned authorization map.
    legacyLocators: MutableMap<String, String>? = null,
    recoveredEvidence: MutableMap<String, String>? = null,
    evidenceClocks: MutableMap<String, JsonArray>? = null,
    failureReasons: MutableMap<String, String>? = null,
): Map<String,String> {
    val library = owner.memoryId
    val liveOwner = settings.getAssistantById(owner.id)
        ?.takeIf { reviewAssistantAllowed(it, library, requireModelEnabled) } ?: return emptyMap()
    val guard = RecallIntent("", excludedWindows)
    val candidates = atoms.filter { atom ->
        val primary = atom.sourceRef ?: return@filter false
        atom.memoryId == library && atom.id !in scopes && !guard.personal(atom) &&
            atom.sourceKind == AtomicMemoryRepository.CHAT_SOURCE && !atom.sourceExcerpt.isNullOrBlank() &&
            edges[atom.id].orEmpty().let { sources ->
                sources.isNotEmpty() && (AtomicMemoryRepository.CHAT_SOURCE to primary) in sources &&
                    sources.all { (kind, ref) ->
                        kind == AtomicMemoryRepository.CHAT_SOURCE &&
                            reviewChatReference(ref)?.first?.let { it !in excludedWindows } == true
                    }
            }
    }
    val candidateIds = candidates.mapTo(hashSetOf()) { it.id }
    atoms.filter { it.sourceKind == AtomicMemoryRepository.CHAT_SOURCE && it.id !in candidateIds }.forEach { atom ->
        failureReasons?.set(atom.id, when {
            atom.sourceRef.isNullOrBlank() -> "缺少来源指针"
            atom.sourceExcerpt.isNullOrBlank() -> "缺少原话摘录"
            else -> "来源指针或关联无效/不可访问"
        })
    }
    val refFailures = mutableMapOf<String, String>()
    val requested = candidates.flatMap { atom -> edges[atom.id].orEmpty().map { it.second } }
        .distinct().groupBy { it.substringBefore('#') }
    val proof = mutableMapOf<String, ReviewSourceProof>()
    for ((window, refs) in requested) {
        val id = reviewUuid(window) ?: continue
        val header = archive.atomHeader(id)
        if (header == null) {
            refs.forEach { refFailures[it] = "原会话不存在" }; continue
        }
        val sourceOwner = settings.getAssistantById(header.assistantId)
            ?.takeIf { reviewAssistantAllowed(it, library, requireModelEnabled) }
        if (sourceOwner == null) {
            refs.forEach { refFailures[it] = "来源无权访问" }; continue
        }
        val permission = atomDigest(permissionStamp(liveOwner) + permissionStamp(sourceOwner))
        val requestedIds = refs.map { it.substringAfter('#') }.toSet()
        val sources = try {
            archive.withAtomMessages(id) { actual, keys, read ->
                if (actual.assistantId != sourceOwner.id || actual.id != id) return@withAtomMessages emptyMap()
                val positions = keys.withIndex().filter { it.value in requestedIds }.groupBy { it.value }
                buildMap<String, ReviewSourceProof> {
                    for ((key, indices) in positions) {
                        if (indices.size != 1) continue
                        val message = read(indices.single().index)
                        // Partial hides also revoke the stored proof; the whole old
                        // turn is not valid evidence when a part has been hidden.
                        if (message.hiddenSegments.isNotEmpty()) {
                            refFailures["$window#$key"] = "原话有隐藏内容"; continue
                        }
                        val line = message.evidenceLine(window, sourceOwner) ?: continue
                        if (guard.sensitive(line.text)) {
                            refFailures["$window#$key"] = "来源文本不可披露"; continue
                        }
                        val ref = "$window#$key"
                        if (line.source != ref) continue
                        put(ref, ReviewSourceProof(line, permission, message.createdAt.toString(),
                            if (line.speaker == null) "USER" else "ASSISTANT:${sourceOwner.id}", message.sourceClock()))
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: IllegalArgumentException) { null }
        catch (_: IllegalStateException) { null }
        proof.putAll(sources.orEmpty())
        refs.filterNot { it in proof }.forEach { refFailures.putIfAbsent(it, "原消息不存在或无法读取") }
    }
    return candidates.mapNotNull { atom ->
        val sourceEdges = edges[atom.id].orEmpty()
        val strict = reviewSourceFingerprint(atom, sourceEdges, proof, atom.id in verifiedLineage,
            onRecovered = recoveredEvidence?.let { target -> { text -> target[atom.id] = text } })
        if (strict == null && legacyLocators != null)
            reviewSourceLocatorFingerprint(atom, sourceEdges, proof)?.let { legacyLocators[atom.id] = it }
        if (strict == null) failureReasons?.set(atom.id,
            sourceEdges.mapNotNull { refFailures[it.second] }.firstOrNull() ?: "摘录或正文不能由现存原话核实")
        strict?.let { stamp ->
            if (claimAuthors != null) reviewClaimAttribution(atom, sourceEdges, proof)?.let { claimAuthors[atom.id] = it }
            if (evidenceClocks != null) evidenceClocks[atom.id] = JsonArray(sourceEdges.sortedBy { it.second }
                .mapNotNull { proof[it.second]?.sourceClock?.evidence() })
            atom.id to stamp
        }
    }.toMap()
}
