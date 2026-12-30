package me.rerere.rikkahub.data.ai

import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.segmentEvidenceVersion

internal const val NARRATION_PERSPECTIVE = "保留要求的七个英文标题。正文沿用原对话助手的第一人称，对方称隐；忆脉是上下文模式名称，绝非助手身份。不要重复身份宣言。用“我、隐、我们”准确区分谁说了什么、谁做了什么，不用“用户”代称隐。用“隐要我……”“我已……”写目标和进展，不用旁观者口吻转述。工具做过的事和隐亲自做过的事要分开。保留重要直接引语；只在未完任务确需定位时留最少代码、文件路径和技术标识。不抄流水回执，延续旧摘要时也按此视角叙述。"

internal const val MEMORY_DECISION_PATH = "/memory-decision.md"
internal const val MEMORY_TOTAL_PATH = "/memory-total.md"
internal const val GALAXY_LEDGER_DIR = "/galaxy-ledgers/"
internal fun galaxyLedgerPath(id: String) = GALAXY_LEDGER_DIR + memoryStamp(id).take(32) + ".md"
internal fun isMemoryProjection(path: String) = path == MEMORY_DECISION_PATH || path == MEMORY_TOTAL_PATH || path.startsWith(GALAXY_LEDGER_DIR)

internal fun memoryStamp(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { byte ->
        (byte.toInt() and 255).toString(16).padStart(2, '0')
    }

private val lineBreaks = Regex("""\s+""")
internal data class LedgerFact(val ref: String, val text: String, val context: String, val sourceProof: String? = null) {
    val cost get() = text.length + 3
}

internal fun MemoryAtom.ledgerFact(sourceEdges: Set<Pair<String, String>> = emptySet()): LedgerFact? {
    if (state == MemoryAtomState.TOMBSTONED || negativeFeedbackCount > 0 || statement.isBlank()) return null
    val summary = statement.trim().replace(lineBreaks, " ")
    // Never cut the end of a negation or turn a truncated statement into a new claim.
    if (summary.length > 1200) return null
    val meta = listOfNotNull(topic, tags.joinToString("、"), (occurredAt ?: createdAt).toString(),
        if (pinned) "置顶" else null, importance?.toString(), stability?.toString()).joinToString(" ").take(180)
    val legacyKey = memoryStamp(listOf(memoryId, id, summary, meta, sourceRef, sourceExcerpt).joinToString("\u0000")).take(32)
    val primary = sourceKind?.trim()?.takeIf(String::isNotEmpty)?.let { kind ->
        sourceRef?.trim()?.takeIf(String::isNotEmpty)?.let { ref -> kind to ref }
    }
    val sources = sourceEdges + listOfNotNull(primary)
    // Preserve existing single-source pages. For a multi-source atom the primary
    // quote is not the full evidence: an added, replaced or revoked secondary
    // edge changes its key, even if the visible summary remains identical.
    val key = if (sources.any { it != primary }) {
        memoryStamp("multi-evidence-v1/$legacyKey/" +
            segmentEvidenceVersion(this, sources, "library")).take(32)
    } else legacyKey
    return LedgerFact(key, summary, meta)
}

internal data class LedgerPage(val basis: String, val refs: List<String>, val coverage: String? = null, val configuration: String? = null) {
    fun resolve(live: Map<String, LedgerFact>) = refs.mapNotNull(live::get).distinctBy { it.text }

    // A sibling's Markdown is not evidence. Only currently eligible members of that
    // very galaxy, with the exact fingerprint originally submitted, may participate.
    fun submitted(entries: List<LedgerFact>, currentBasis: String, sibling: Boolean): List<LedgerFact>? {
        if (basis != currentBasis && (!sibling || refs.isEmpty())) return null
        val members = entries.associateBy { it.ref }
        if (!refs.all { it in members }) return null
        return resolve(members)
    }
}

internal fun parseLedger(content: String?): LedgerPage? {
    val head = content?.takeIf { it.startsWith("---\nkind: memory_selection_v1\n") }
        ?.substringBefore("\n---\n") ?: return null
    val lines = head.lines()
    val basis = lines.singleOrNull { it.startsWith("basis: ") }?.removePrefix("basis: ") ?: return null
    val raw = lines.singleOrNull { it.startsWith("refs: ") }?.removePrefix("refs: ") ?: return null
    val refs = raw.split(",").filter(String::isNotBlank).distinct()
    if (refs.any { it.length != 32 || it.any { c -> c !in "0123456789abcdef" } }) return null
    val coverage = lines.filter { it.startsWith("coverage: ") }
    if (coverage.size > 1) return null
    val stamp = coverage.singleOrNull()?.removePrefix("coverage: ")
    if (stamp != null && (stamp.length != 64 || stamp.any { it !in "0123456789abcdef" })) return null
    val configLines = lines.filter { it.startsWith("configuration: ") }
    if (configLines.size > 1) return null
    val config = configLines.singleOrNull()?.removePrefix("configuration: ")
    if (config != null && (config.length != 64 || config.any { it !in "0123456789abcdef" })) return null
    return LedgerPage(basis, refs, stamp, config)
}

/** A content-only completeness proof, including unselected inputs. No personal text
 * is persisted in the header; evidence refs/context are hashed before storage. */
internal data class LedgerCoverageGalaxy(
    val id: String, val name: String, val eligible: List<LedgerFact>, val selected: List<String>,
)

internal fun ledgerCoverage(galaxies: List<LedgerCoverageGalaxy>, canonical: List<LedgerFact>): String =
    memoryStamp(buildString {
        appendLine("canonical-coverage-v1")
        fun stamp(fact: LedgerFact) = memoryStamp(fact.ref + "\u0000" + fact.context)
        for (row in galaxies.sortedBy { it.id }) {
            appendLine(memoryStamp(row.id + "\u0000" + row.name))
            appendLine(row.eligible.map(::stamp).sorted().joinToString(","))
            appendLine(row.selected.joinToString(","))
        }
        appendLine("canonical")
        appendLine(canonical.map(::stamp).sorted().joinToString(","))
    })

internal fun hasCanonicalCoverage(total: LedgerPage, decision: LedgerPage, current: String): Boolean =
    total.coverage == current && decision.coverage == current


internal fun ledgerDocument(name: String, basis: String, facts: List<LedgerFact>, coverage: String? = null,
    configuration: String? = null): String = buildString {
    appendLine("---")
    appendLine("kind: memory_selection_v1")
    appendLine("title: " + JsonPrimitive(name.replace(lineBreaks, " ").take(96)))
    appendLine("basis: $basis")
    if (coverage != null) appendLine("coverage: $coverage")
    if (configuration != null) appendLine("configuration: $configuration")
    appendLine("refs: " + facts.joinToString(",") { it.ref })
    appendLine("---")
    if (facts.isEmpty()) appendLine("本轮没有需要常驻的记录。")
    facts.forEach { appendLine("- " + it.text) }
}

/** Text capacity is editable, but serialization must still fit the existing file limit.
 * Drop lower-priority complete facts instead of slicing evidence or UTF-8. */
internal fun fitLedgerFile(name: String, basis: String, facts: List<LedgerFact>, budget: Int,
    coverage: String? = null, configuration: String? = null,
): List<LedgerFact> {
    var left = budget
    var bytes = ledgerDocument(name, basis, emptyList(), coverage, configuration).toByteArray().size
    return facts.filter {
        val extra = it.ref.length + 1 + "- ${it.text}\n".toByteArray().size
        if (left < it.cost || bytes + extra > me.rerere.rikkahub.data.model.MemoryFile.MAX_BYTES) false
        else {
            bytes += extra
            left -= it.cost
            true
        }
    }
}

internal fun selectedOrdinals(raw: String, count: Int): List<Int> {
    val payload = raw.trim().removePrefix("\u0060\u0060\u0060json").removeSuffix("\u0060\u0060\u0060").trim()
    val response = Json.parseToJsonElement(payload).jsonObject.getValue("keep").jsonArray
    return response.map { element ->
        val value = element.jsonPrimitive
        require(!value.isString)
        requireNotNull(value.intOrNull).also { require(it in 0 until count) }
    }.distinct()
}

@kotlinx.serialization.Serializable
internal data class LedgerCursor(val basis: String, val through: Int, val refs: List<String>, val configuration: String? = null)

/** Opaque receipt for one exact ledger request. Null selection means the
 * caller cannot know whether a provider accepted the request. No raw text saved. */
@kotlinx.serialization.Serializable
internal data class LedgerDispatchReceipt(val requestStamp: String, val selected: List<Int>? = null, val attemptId: String = "",
    val configuration: String? = null)

@kotlinx.serialization.Serializable
internal data class ScopedLedgerHold(val key: String, val receipt: LedgerDispatchReceipt, val confirmed: Boolean = false)

internal fun ledgerPageDispatchKey(key: String, basis: String, page: List<LedgerFact>): String =
    "dispatch/" + memoryStamp(key + "\u0000" + basis + "\u0000" +
        page.joinToString("\n") { it.ref + "\u0000" + it.context + "\u0000" + it.sourceProof.orEmpty() })

internal interface LedgerResume {
    fun load(key: String): LedgerCursor?
    fun save(key: String, cursor: LedgerCursor)
    fun clear(key: String)
    fun loadDispatch(key: String): LedgerDispatchReceipt? = null
    fun saveDispatch(key: String, receipt: LedgerDispatchReceipt) = Unit
    fun clearDispatch(key: String) = Unit
}

// A review turn owns one model page across *all* ledgers and the final decision.
// Empty inputs and already-complete cursors require no model call.
internal class LedgerReviewTurn {
    private var available = true
    fun takePage(): Boolean = available.also { available = false }
}

// Remaining space is measured in text, never in the number of stars in a galaxy.
// The running selection participates in every comparison, including the final partial page.
internal suspend fun rollLedger(
    input: List<LedgerFact>, budget: Int, pageBudget: Int = 4800,
    resume: LedgerCursor? = null, basis: String = "",
    save: (LedgerCursor) -> Unit = {},
    turn: LedgerReviewTurn? = null,
    winnerMetadataBudget: Int = 3000,
    choose: suspend (List<LedgerFact>) -> List<Int>,
): List<LedgerFact>? {
    require(budget > 0 && pageBudget > 0)
    val unique = input.distinctBy { it.text }
    val checkpoint = resume?.takeIf { it.basis == basis && it.through in 1..unique.size }
    val read = unique.take(checkpoint?.through ?: 0).associateBy { it.ref }
    var winners = checkpoint?.refs.orEmpty().mapNotNull(read::get)
    var through = if (checkpoint != null && winners.size == checkpoint.refs.size) checkpoint.through else 0
    if (through == 0) winners = emptyList()
    var pending = mutableListOf<LedgerFact>()
    var size = 0
    suspend fun flush(): Boolean {
        if (pending.isEmpty()) return true
        if (turn?.takePage() == false) return false
        currentCoroutineContext().ensureActive()
        val candidates = winners + pending
        var left = budget
        var refs = 0
        var contextRoom = winnerMetadataBudget
        winners = choose(candidates).distinct().map { candidates[it] }.filter {
            val metadata = it.context.length + 36
            if (it.cost > left || refs + 33 > 28000 || metadata > contextRoom) false
            else {
                contextRoom -= metadata
                left -= it.cost
                refs += 33
                true
            }
        }
        currentCoroutineContext().ensureActive()
        through += pending.size
        save(LedgerCursor(basis, through, winners.map { it.ref }))
        pending = mutableListOf()
        size = 0
        return true
    }
    for (fact in unique.subList(through, unique.size)) {
        val cost = fact.cost + fact.context.length + 36
        if (size + cost > pageBudget && !flush()) return null
        pending += fact
        size += cost
    }
    return if (flush()) winners else null
}


// Keep the same full, verified bundle that evidenceExcerpt stores. The last speaker's
// reply can follow four long quotes. Split between stars, never at a fixed 400-character
// prefix of a conversation. Older, oversized imports are explicitly marked as excerpts.
internal const val MAX_ATOM_EVIDENCE = 4800

internal fun MemoryAtom.reviewEvidence(): String? = sourceExcerpt?.let {
    if (it.length <= MAX_ATOM_EVIDENCE) it
    else it.take(MAX_ATOM_EVIDENCE - 8).dropLastWhile(Char::isHighSurrogate) + "…[节选]"
}

/** Bound the evidence before building prompts. Never drop the tail of a selection. */
internal fun List<MemoryAtom>.memoryPages(): List<List<MemoryAtom>> = buildList {
    var page = mutableListOf<MemoryAtom>()
    var size = 0
    for (atom in this@memoryPages) {
        val estimate = minOf(900, atom.statement.length) + minOf(MAX_ATOM_EVIDENCE, atom.sourceExcerpt.orEmpty().length) + 640
        if (page.isNotEmpty() && (size + estimate > 12500 || page.size == 16)) {
            add(page)
            page = mutableListOf()
            size = 0
        }
        size += estimate
        page.add(atom)
    }
    if (page.isNotEmpty()) add(page)
}

/** Only the drift assignment stage may use this planner. Extraction, review, ledger
 * and dream pages retain their established material boundaries and semantics. */
internal fun List<MemoryAtom>.driftBatchPlan(
    models: List<me.rerere.ai.provider.Model>, fixedInputTokens: Int = 12_000,
): DriftBatchPlan<MemoryAtom> = planDriftBatches(
    this, DriftBatchLimits.fromModels(models.map { it.contextLength to it.maxOutputTokens }, fixedInputTokens),
) { atom ->
    // Match the bounded projection in MemoryConsolidator; add conservative space
    // for membership, time provenance, delimiters, and IDs in assignment arguments.
    val statement = atom.statement.take(900)
    val quote = atom.reviewEvidence().orEmpty()
    val metadata = listOf(atom.id, atom.sourceRef.orEmpty().take(128), atom.topic.orEmpty().take(64),
        atom.tags.joinToString().take(160)).sumOf(ContextComposer::estimateTextTokens)
    val ids = ContextComposer.estimateTextTokens(atom.id)
    DriftAtomDemand(
        inputTokens = 160 + metadata + ContextComposer.estimateTextTokens(statement) +
            ContextComposer.estimateTextTokens(quote),
        // Use compact ordinal output; allow multi-target assignments and reasoning
        // headroom per row. The planner separately reserves fixed reasoning overhead.
        outputTokens = 96,
        receiptTokens = 96 + ids,
        legacyMaterial = minOf(900, atom.statement.length) +
            minOf(MAX_ATOM_EVIDENCE, atom.sourceExcerpt.orEmpty().length) + 640,
    )
}
