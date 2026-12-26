package me.rerere.rikkahub.data.ai.tools

/** One shared allowance across all text excerpts in an explicit archive recall response.
 * Offsets are UTF-16 indices (same convention as String indices). Never split a surrogate pair.
 * Full text stays in the canonical archive and can be paged by stable conversation + message ID.
 */
internal class ArchivePreviewBudget(cap: Int) {
    var remaining = cap.coerceAtLeast(0)
        private set

    data class Page(val text: String, val offset: Int, val nextOffset: Int?)

    fun take(raw: String, offset: Int, requested: Int): Page {
        var start = offset.coerceIn(0, raw.length)
        if (start > 0 && start < raw.length && raw[start].isLowSurrogate() && raw[start - 1].isHighSurrogate()) {
            start--
        }
        var end = start + minOf(raw.length - start, requested.coerceAtLeast(0), remaining)
        if (end > start && end < raw.length && raw[end - 1].isHighSurrogate() && raw[end].isLowSurrogate()) {
            end--
        }
        val text = raw.substring(start, end)
        remaining -= text.length
        return Page(text, start, end.takeIf { it < raw.length })
    }
}

/** Version of the visible, permission-filtered text, not an archive object's stable identity. */
internal fun archivePreviewVersion(text: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
