package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import java.util.Arrays

/**
 * Run-local index of the exact snapshot already authorized for background consolidation.
 * Never persist or share it between runs or libraries. Rebuild whenever that snapshot changes.
 * The one-shot reference selector remains the fallback for exceptionally large snapshots.
 */
internal class MemoryReferenceIndex(
    private val atoms: List<MemoryAtom>,
    private val scopes: Map<String, String>,
    private val permitted: Set<String>,
) {
    private data class Row(val atom: MemoryAtom, val text: String)
    private data class Index(
        val rows: List<Row>,
        val postings: LongArray,
        val postingCount: Int,
        // Pure content/metadata guard against the immutable snapshot, not mutable consent.
        val allowedContent: ByteArray,
    )

    private val guard = RecallIntent("")
    private val index by lazy { buildIndex() }

    private fun buildIndex(): Index? {
        if (atoms.size > MAX_ROWS) return null
        val rows = atoms.mapNotNull { atom ->
            if (atom.state != MemoryAtomState.ACTIVE ||
                scopes[atom.id]?.let { it in permitted } == false) return@mapNotNull null
            val text = atom.statement.take(160).trim()
            if (text.isEmpty()) null else Row(atom, text)
        }
        val gramCapacity = rows.sumOf { (it.text.lowercase().length - 2).coerceAtLeast(0) }
        // At most ~6 MiB primitive postings; no boxed postings, unbounded map, or persisted cache.
        if (gramCapacity > MAX_POSTINGS) return null
        val postings = LongArray(gramCapacity)
        val scratch = LongArray(rows.maxOfOrNull { it.text.lowercase().length } ?: 0)
        var count = 0
        for ((rowId, row) in rows.withIndex()) {
            var n = 0
            memoryReferenceGrams(row.text) { scratch[n++] = it }
            Arrays.sort(scratch, 0, n)
            for (i in 0 until n) {
                if (i == 0 || scratch[i] != scratch[i - 1]) {
                    // Three UTF-16 code units (48 bits), plus row index (13 bits).
                    postings[count++] = (scratch[i] shl ROW_BITS) or rowId.toLong()
                }
            }
        }
        Arrays.sort(postings, 0, count)
        return Index(rows, postings, count, ByteArray(rows.size))
    }

    fun references(query: String, exclude: Set<String> = emptySet()): String {
        return referenceAtoms(query, exclude).joinToString("\n") { it.statement.take(160).trim() }
    }

    fun referenceAtoms(query: String, exclude: Set<String> = emptySet()): List<MemoryAtom> {
        val data = index ?: return memoryReferenceAtoms(atoms, scopes, permitted, query, exclude)
        val words = hashSetOf<Long>()
        memoryReferenceGrams(query.take(6000)) { words.add(it) }
        val scores = IntArray(data.rows.size)
        for (word in words) {
            val key = word shl ROW_BITS
            var lo = 0
            var hi = data.postingCount
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (data.postings[mid] < key) lo = mid + 1 else hi = mid
            }
            while (lo < data.postingCount && (data.postings[lo] ushr ROW_BITS) == word) {
                scores[(data.postings[lo] and ROW_MASK).toInt()]++
                lo++
            }
        }
        // Iterate only lightweight row/score slots. No per-page statement tokenization,
        // and no repeat content-guard regex work for previously checked candidates.
        val eligible = ArrayList<Triple<MemoryAtom, String, Int>>()
        for (i in data.rows.indices) {
            val row = data.rows[i]
            val atom = row.atom
            val score = scores[i]
            if (atom.id in exclude || (!atom.pinned && score < 2)) continue
            if (data.allowedContent[i] == 0.toByte()) {
                data.allowedContent[i] = if (extractableMemory(atom.statement) && !guard.personal(atom)) 1 else -1
            }
            if (data.allowedContent[i] == 1.toByte()) eligible.add(Triple(atom, row.text, score))
        }
        eligible.sortWith(compareByDescending<Triple<MemoryAtom, String, Int>> { it.third }
            .thenByDescending { it.first.pinned }.thenBy { it.first.id })
        return selectMemoryReferences(eligible)
    }

    private companion object {
        const val MAX_ROWS = 5000
        const val MAX_POSTINGS = 800_000
        const val ROW_BITS = 13
        const val ROW_MASK = (1L shl ROW_BITS) - 1
    }
}
