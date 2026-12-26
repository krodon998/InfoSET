package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

@Serializable
internal data class ReviewNote(
    val id: String,
    val version: Long,
    val destination: String? = null,
    val destinationVersion: Int? = null,
    val tags: List<String>? = null,
    val merge: String? = null,
    val mergeVersion: Long? = null,
    val rewrite: String? = null,
    val retireReason: String? = null,
)

@Serializable
internal data class ReviewChange(
    val atomId: String, val action: String, val receipt: String, val undo: String? = null,
    val operation: String? = null,
) {
    val undoAction: String? get() = operation ?: if (action == "已合并") "memory_atom_merge" else null
    val canUndo: Boolean get() = undo == null && undoAction != null
}

/** Stable ordered IDs plus a bounded carry in the encrypted resumable snapshot. */
@Serializable
internal data class ReviewProgress(
    val run: String,
    val source: String,
    val revision: Int,
    val ids: List<String>,
    val offset: Int,
    val portion: Int,
    val completed: Int = 0,
    val notes: List<ReviewNote> = emptyList(),
    val paused: Boolean = false,
    val failure: String = "",
    val skipped: Int = 0,
    val merged: Int = 0,
    val placed: Int = 0,
    val tagged: Int = 0,
    val receipts: List<String> = emptyList(),
    val prepared: List<ReviewNote>? = null,
    val versions: Map<String, Long> = emptyMap(),
    val nextIds: List<String> = emptyList(),
    val changes: List<ReviewChange> = emptyList(),
    val rewritten: Int = 0,
    val retired: Int = 0,
    val ledgerIds: List<String> = emptyList(),
    val ledgerCursor: Int = 0,
    val ledgerWrites: Int = 0,
    val pendingDecision: Boolean = false,
    val carryIds: List<String> = emptyList(),
    val allowDelete: Boolean = false,
    val decisionSteps: Int = 0,
    val generation: Int = 0,
    val mergeSkipped: Int = 0,
    val reviewPolicy: String = "",
    val stamps: Map<String, String> = emptyMap(),
    val verified: Set<String> = emptySet(),
    val reused: Int = 0,
) {
    fun accepts(runId: String?, batch: Int, cursor: Int, step: Int, epoch: Int) =
        !done && !paused && runId == run && batch == completed && cursor == ledgerCursor &&
            step == decisionSteps && epoch == generation

    fun pauseWith(reason: String = "") = copy(paused = true, failure = reason, generation = generation + 1)

    fun requiresDeleteApproval(note: ReviewNote) = note.retireReason != null && !allowDelete

    fun dismiss(ids: Set<String>): ReviewProgress {
        check(done || paused)
        val remaining = notes.filterNot { it.id in ids }
        return copy(notes = remaining, skipped = skipped + notes.size - remaining.size,
            mergeSkipped = mergeSkipped + notes.count { it.id in ids && it.merge != null },
            ledgerIds = ledgerIds.take(ledgerCursor) + ledgerIds.drop(ledgerCursor).filterNot { it in ids })
    }

    val total: Int get() = (ids.size + 15) / 16
    val readyForDecision: Boolean get() = completed >= total && ledgerCursor >= ledgerIds.size && pendingDecision
    val done: Boolean get() = completed >= total && ledgerCursor >= ledgerIds.size && !pendingDecision
    val bindingLedger: Boolean get() = completed >= total && ledgerCursor < ledgerIds.size
    val ledgerBatch: List<String> get() = ledgerIds.drop(ledgerCursor).take(16)
    val batch: List<String> get() = ids.drop(completed * 16).take(16)
    val summary: String get() = "合并 $merged · 归类 $placed · 补标签 $tagged" +
        (if (reused > 0) " · 复用 $reused" else "") +
        (if (rewritten + retired == 0) "" else " · 改写 $rewritten · 移除 $retired") +
        " · 待确认 ${notes.size}" +
        (if (ledgerIds.isNotEmpty()) " · 账本更新 $ledgerWrites" else "") +
        if (skipped == 0) "" else " · 跳过 $skipped"
    val stageIndex: Int get() = when {
        done -> 3
        readyForDecision -> 2
        bindingLedger -> 1
        else -> 0
    }
    val label: String get() = when {
        done -> "复核完成 · $total 批"
        readyForDecision -> (if (paused) "已暂停 · " else "") + "汇总星系账本 · 已处理 $decisionSteps 批"
        bindingLedger -> (if (paused) "已暂停 · " else "") + "核对原子 $ledgerCursor / ${ledgerIds.size} 颗"
        paused -> "已暂停 · 完成 $completed / $total 批"
        else -> "已完成 $completed / $total 批 · 第 ${completed + 1} 批"
    }
    fun advanceLedger(cursor: Int, writes: Int): ReviewProgress {
        check(!paused && bindingLedger && ledgerCursor == cursor && writes >= 0)
        return copy(ledgerCursor = ledgerCursor + ledgerBatch.size, ledgerWrites = ledgerWrites + writes)
    }

    fun advanceDecision(expected: Int, finished: Boolean): ReviewProgress {
        check(!paused && readyForDecision && expected == decisionSteps)
        return copy(decisionSteps = decisionSteps + 1, pendingDecision = !finished)
    }

    fun withUndo(item: ReviewChange, receipt: String): ReviewProgress {
        check((done || paused) && item in changes && item.canUndo && receipt.isNotBlank())
        return copy(
            merged = if (item.action == "已合并") (merged - 1).coerceAtLeast(0) else merged,
            rewritten = if (item.action == "已改写") (rewritten - 1).coerceAtLeast(0) else rewritten,
            retired = if (item.action == "已移除") (retired - 1).coerceAtLeast(0) else retired,
            placed = if (item.action.startsWith("移到「")) (placed - 1).coerceAtLeast(0) else placed,
            receipts = receipts + receipt,
            changes = changes.map { if (it == item) it.copy(undo = receipt) else it },
        )
    }

    fun advance(expected: Int, additions: List<ReviewNote>, missed: Int): ReviewProgress {
        check(!paused && completed < total && completed == expected)
        val current = batch
        val touched = additions.flatMap { listOfNotNull(it.id, it.merge) }
        require(missed in 0..current.size && touched.all { it in current } && touched.distinct().size == touched.size)
        return copy(completed = completed + 1, prepared = null, notes = notes + additions, skipped = skipped + missed)
    }
}

/** Rank locally, then disclose at most eight short references. Caller supplies only the active library. */
internal fun memoryReferences(
    atoms: List<MemoryAtom>, scopes: Map<String, String>, permitted: Set<String>,
    query: String, exclude: Set<String> = emptySet(),
): String {
    // A 5,000-star library should not allocate 800,000 substrings just to rank one request.
    fun grams(input: String, emit: (Long) -> Unit) {
        val text = input.lowercase()
        for (i in 2 until text.length) {
            val a = text[i - 2]; val b = text[i - 1]; val c = text[i]
            if (a.isLetterOrDigit() && b.isLetterOrDigit() && c.isLetterOrDigit()) {
                emit((a.code.toLong() shl 32) or (b.code.toLong() shl 16) or c.code.toLong())
            }
        }
    }
    val words = hashSetOf<Long>()
    grams(query.take(6000)) { words.add(it) }
    val guard = me.rerere.rikkahub.data.ai.RecallIntent("")
    val matched = hashSetOf<Long>()
    val eligible = atoms.asSequence().filter {
        it.id !in exclude && it.state == MemoryAtomState.ACTIVE &&
            scopes[it.id]?.let { scope -> scope in permitted } != false
    }.mapNotNull { atom ->
        val text = atom.statement.take(160).trim()
        if (text.isEmpty()) return@mapNotNull null
        matched.clear()
        grams(text) { if (it in words) matched.add(it) }
        val score = matched.size
        if ((!atom.pinned && score < 2) || !extractableMemory(atom.statement) || guard.personal(atom)) return@mapNotNull null
        Triple(atom, text, score)
    }.sortedWith(compareByDescending<Triple<MemoryAtom, String, Int>> { it.third }
        .thenByDescending { it.first.pinned }.thenBy { it.first.id }).toList()
    val pins = eligible.filter { it.first.pinned }
    val related = eligible.filter { !it.first.pinned }.take(4)
    return (pins.take(4) + related + pins.drop(4)).distinctBy { it.second }.take(8).joinToString("\n") { it.second }
}

private val spaces = Regex("\\s+")
internal fun MemoryAtom.reviewText() = statement.trim().replace(spaces, " ")

// A legacy ledger comparison stamped the quotation's message time into occurredAt.
// Only invite an individual review for this narrow case. Never bypass sameFact's date guard.
internal fun repeatedLedgerPreference(a: MemoryAtom, b: MemoryAtom): Boolean {
    if (a.occurredAt == b.occurredAt || a.sourceKind != "CHAT" || b.sourceKind != "CHAT") return false
    fun eligible(x: MemoryAtom) = x.change == "与长期账本对照后保留的聊天原话" &&
        "偏好" in x.tags && "助手" !in x.tags && !storyMaterial.containsMatchIn(x.tags.joinToString()) &&
        x.event == null && x.place == null && x.occurredAt != null
    return eligible(a) && eligible(b) && canCoalesce(a, b.copy(occurredAt = a.occurredAt)) &&
        a.reviewText() == b.reviewText()
}

/** Pack candidates before freezing a NEW run's IDs. A key is only a hint, never proof of identity.
 * All matched pairs occupy adjacent even/odd slots and therefore stay in the same 16-star batch.
 * Unmatched rows retain their original order. No search escapes the selected portion. */
internal fun reviewOrder(selected: List<MemoryAtom>): List<MemoryAtom> {
    val paired = hashSetOf<String>()
    val result = ArrayList<MemoryAtom>(selected.size)
    fun collect(key: (MemoryAtom) -> String, compatible: (MemoryAtom, MemoryAtom) -> Boolean) {
        val waiting = mutableMapOf<String, MemoryAtom>()
        for (atom in selected) {
            if (atom.id in paired || atom.pinned || atom.state != MemoryAtomState.ACTIVE ||
                atom.sourceKind == "MARKDOWN") continue
            val k = key(atom)
            if (k.isBlank()) continue
            val other = waiting.put(k, atom) ?: continue
            if (!compatible(other, atom)) continue
            waiting.remove(k)
            paired += other.id
            paired += atom.id
            result += other
            result += atom
        }
    }
    collect({ it.reviewText() }, ::sameFact)
    collect({ reviewMatchKey(it.statement) }) { a, b -> canCoalesce(a, b) || repeatedLedgerPreference(a, b) }
    selected.filterTo(result) { it.id !in paired }
    return result
}

/** Even a confident model cannot override mismatching event metadata or a protected source. */
internal fun canCoalesce(a: MemoryAtom, b: MemoryAtom): Boolean =
    a.id != b.id && a.memoryId == b.memoryId && !a.pinned && !b.pinned &&
        a.state == MemoryAtomState.ACTIVE && b.state == MemoryAtomState.ACTIVE &&
        a.sourceKind == b.sourceKind && a.sourceKind != "MARKDOWN" &&
        storyMaterial.containsMatchIn(a.tags.joinToString()) == storyMaterial.containsMatchIn(b.tags.joinToString()) &&
        a.occurredAt == b.occurredAt && a.people.toSet() == b.people.toSet() &&
        a.place == b.place && a.event == b.event && a.topic == b.topic &&
        a.change == b.change && a.reflection == b.reflection &&
        a.reviewText().isNotEmpty() && b.reviewText().isNotEmpty()

internal fun sameFact(a: MemoryAtom, b: MemoryAtom): Boolean =
    canCoalesce(a, b) && a.reviewText() == b.reviewText()

/** Semantic merges keep both phrasings. Distinct time/amount/negation cues always need a human. */
internal fun mergeText(a: MemoryAtom, b: MemoryAtom): String? {
    if (!canCoalesce(a, b)) return null
    if (sameFact(a, b)) return a.statement
    if (a.statement.length > 800 || b.statement.length > 800) return null
    val cues = Regex("""\d+(?:[.:/-]\d+)*|不|没|无|未|否|别|禁|以前|现在|曾经|取消|停止|从未|never|not|no\b""")
    fun markers(s: String) = cues.findAll(s.lowercase()).map { it.value }.toList()
    if (markers(a.statement) != markers(b.statement)) return null
    fun grams(s: String) = s.filter { it.isLetterOrDigit() }.lowercase().windowed(2).toSet()
    val x = grams(a.statement)
    val y = grams(b.statement)
    if (x.size < 4 || y.size < 4 || (x intersect y).size * 10 < (x union y).size * 6) return null
    return a.statement.trim() + "\n" + b.statement.trim()
}

internal fun exactPairs(batch: List<MemoryAtom>): List<ReviewNote> {
    val used = hashSetOf<String>()
    return batch.mapNotNull { a ->
        if (a.id in used) return@mapNotNull null
        val b = batch.firstOrNull { it.id !in used && sameFact(a, it) } ?: return@mapNotNull null
        used.add(a.id)
        used.add(b.id)
        ReviewNote(a.id, a.updatedAt, merge = b.id, mergeVersion = b.updatedAt)
    }
}
