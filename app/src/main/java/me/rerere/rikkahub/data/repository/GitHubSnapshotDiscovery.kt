package me.rerere.rikkahub.data.repository

/** A deterministic, revision-pinned scan page. Cursor is the last inspected path, not last hit. */
internal data class GitHubScanPage(val paths: List<String>, val next: String?)

internal fun githubScanPage(paths: Collection<String>, after: String, filter: String, limit: Int): GitHubScanPage {
    // Source previews request 300 rows. Reading and life sync consume up to 500 per page.
    require(limit in 1..500)
    val candidates = paths.asSequence().filter { it > after && it.contains(filter, ignoreCase = true) }
        .sorted().take(limit + 1).toList()
    val page = candidates.take(limit)
    return GitHubScanPage(page, page.lastOrNull()?.takeIf { candidates.size > limit })
}

internal data class GitHubTreeDelta(
    val kind: String,
    val path: String,
    val previousPath: String? = null,
    val beforeBlob: String? = null,
    val afterBlob: String? = null,
)

/** Exact-blob moves are evidence, not identity. Ambiguous copies stay separate additions/removals. */
internal fun githubTreeDelta(before: Map<String, String>, after: Map<String, String>): List<GitHubTreeDelta> {
    val removed = before.filterKeys { it !in after }.toMutableMap()
    val added = after.filterKeys { it !in before }.toMutableMap()
    val result = mutableListOf<GitHubTreeDelta>()
    val removedByBlob = removed.entries.groupBy { it.value }
    val addedByBlob = added.entries.groupBy { it.value }
    val beforeCounts = before.values.groupingBy { it }.eachCount()
    val afterCounts = after.values.groupingBy { it }.eachCount()
    for ((blob, old) in removedByBlob) {
        val fresh = addedByBlob[blob].orEmpty()
        if (old.size == 1 && fresh.size == 1 &&
            beforeCounts[blob] == 1 && afterCounts[blob] == 1) {
            val oldPath = old.single().key
            val newPath = fresh.single().key
            result += GitHubTreeDelta("rename_candidate", newPath, oldPath, blob, blob)
            removed.remove(oldPath)
            added.remove(newPath)
        }
    }
    removed.forEach { (path, blob) -> result += GitHubTreeDelta("removed", path, beforeBlob = blob) }
    added.forEach { (path, blob) -> result += GitHubTreeDelta("added", path, afterBlob = blob) }
    before.forEach { (path, blob) ->
        val next = after[path]
        if (next != null && next != blob) result += GitHubTreeDelta("modified", path, beforeBlob = blob, afterBlob = next)
    }
    return result.sortedBy { it.path }
}
