package me.rerere.rikkahub.data.repository

/** Offset keys for the chronological timeline, which has no leading placeholders. */
internal object TimelinePaging {
    // The last access in a just-appended page may be the only row on that page. The
    // refresh query must be allowed to expand *backwards* around it, not start there.
    fun refreshKey(
        firstLoaded: Int,
        anchor: Int,
        pageStart: Int,
        pageSize: Int,
        terminal: Boolean,
    ): Int {
        val start = pageStart.coerceAtLeast(0)
        if (!terminal || pageSize <= 0) return start
        return (firstLoaded.coerceAtLeast(0) + anchor).coerceIn(start, start + pageSize - 1)
    }

    fun refreshStart(count: Int, requested: Int?, size: Int): Int {
        val latest = (count - size).coerceAtLeast(0)
        return (requested ?: latest).coerceIn(0, latest)
    }

    // A prepend key is the exclusive boundary of the preceding range. A fresh
    // message may have changed count % pageSize since the current page was read.
    fun olderRange(end: Int, size: Int): IntRange = (end - size).coerceAtLeast(0) until end
}
