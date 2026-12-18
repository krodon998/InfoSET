package me.rerere.rikkahub.data.repository

import java.security.MessageDigest

/** Candidate evidence only. Matching passages never authorize a move or replacement. */
internal class ZipOverlap(
    incoming: Map<String, ByteArray>,
    private var previousBytesLeft: Long = 64L * 1024 * 1024,
) {
    private val digest = MessageDigest.getInstance("SHA-256")
    private val owners = mutableMapOf<String, MutableSet<String>>()
    private val related = mutableMapOf<String, MutableSet<String>>()
    private var remaining = 80000
    var limited = false
        private set

    init {
        for ((path, bytes) in incoming) {
            if (path.endsWith(".json", true)) continue
            passages(bytes) { key ->
                if (remaining > 0) {
                    owners.getOrPut(key) { mutableSetOf() }.add(path)
                    remaining--
                } else limited = true
            }
        }
    }

    /** Stop before the first document that cannot be compared in full. */
    fun compare(oldPath: String, bytes: ByteArray): Boolean {
        if (bytes.size > previousBytesLeft) {
            limited = true
            return false
        }
        previousBytesLeft -= bytes.size
        passages(bytes) { key ->
            val hits = owners[key].orEmpty()
            if (hits.size <= 12) for (path in hits) {
                val paths = related.getOrPut(path) { sortedSetOf() }
                if (paths.size < 12) paths.add(oldPath)
            }
        }
        return true
    }

    fun matches(path: String): Set<String> = related[path].orEmpty()

    private fun passages(bytes: ByteArray, use: (String) -> Unit) {
        var header = false
        val text = bytes.decodeToString().removePrefix("\uFEFF")
        for ((i, line) in text.lineSequence().withIndex()) {
            val row = line.trim()
            if (i == 0 && row == "---") { header = true; continue }
            if (header) { if (row == "---") header = false; continue }
            if (row.isBlank() || row.startsWith('#') || row.startsWith('>')) continue
            for (sentence in row.splitToSequence('。', '！', '？', '!', '?')) {
                val clean = sentence.filterNot { it.isWhitespace() || it in "*_\u200b" }
                if (clean.length < 12) continue
                use(String(digest.digest(clean.toByteArray()), Charsets.ISO_8859_1))
            }
        }
    }
}
