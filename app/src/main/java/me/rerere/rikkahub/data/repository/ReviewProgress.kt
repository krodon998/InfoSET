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
) {
    fun requiresDeleteApproval(note: ReviewNote) = note.retireReason != null && !allowDelete

    fun dismiss(ids: Set<String>): ReviewProgress {
        check(done || paused)
        val remaining = notes.filterNot { it.id in ids }
        return copy(notes = remaining, skipped = skipped + notes.size - remaining.size,
            ledgerIds = ledgerIds.take(ledgerCursor) + ledgerIds.drop(ledgerCursor).filterNot { it in ids })
    }

    val total: Int get() = (ids.size + 15) / 16
    val readyForDecision: Boolean get() = completed >= total && ledgerCursor >= ledgerIds.size && pendingDecision
    val done: Boolean get() = completed >= total && ledgerCursor >= ledgerIds.size && !pendingDecision
    val bindingLedger: Boolean get() = completed >= total && ledgerCursor < ledgerIds.size
    val ledgerBatch: List<String> get() = ledgerIds.drop(ledgerCursor).take(16)
    val batch: List<String> get() = ids.drop(completed * 16).take(16)
    val summary: String get() = "合并 $merged · 归类 $placed · 补标签 $tagged" +
        (if (rewritten + retired == 0) "" else " · 改写 $rewritten · 移除 $retired") +
        " · 待确认 ${notes.size}" +
        (if (ledgerIds.isNotEmpty()) " · 账本更新 $ledgerWrites" else "") +
        if (skipped == 0) "" else " · 跳过 $skipped"
    val label: String get() = when {
        done -> "复核完成 · $total 批"
        readyForDecision -> (if (paused) "已暂停 · " else "") + "上交账本与更新记忆决策"
        bindingLedger -> (if (paused) "已暂停 · " else "") + "整理账本 $ledgerCursor / " + ledgerIds.size
        paused -> "已暂停 · 完成 $completed / $total 批"
        else -> "已完成 $completed / $total 批 · 第 ${completed + 1} 批"
    }
    fun advanceLedger(cursor: Int, writes: Int): ReviewProgress {
        check(bindingLedger && ledgerCursor == cursor && writes >= 0)
        return copy(ledgerCursor = ledgerCursor + ledgerBatch.size, ledgerWrites = ledgerWrites + writes)
    }

    fun withUndo(item: ReviewChange, receipt: String): ReviewProgress {
        check((done || paused) && item in changes && item.canUndo && receipt.isNotBlank())
        return copy(
            merged = if (item.action == "已合并") (merged - 1).coerceAtLeast(0) else merged,
            rewritten = if (item.action == "已改写") (rewritten - 1).coerceAtLeast(0) else rewritten,
            retired = if (item.action == "已移除") (retired - 1).coerceAtLeast(0) else retired,
            receipts = receipts + receipt,
            changes = changes.map { if (it == item) it.copy(undo = receipt) else it },
        )
    }

    fun advance(expected: Int, additions: List<ReviewNote>, missed: Int): ReviewProgress {
        check(!paused && !done && !bindingLedger && completed == expected)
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
