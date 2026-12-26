package me.rerere.rikkahub.data.repository

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/** Read-only origin of an already materialized reading item (not a remote repository permission). */
internal data class ReadingSourceLocation(
    val bindingId: String,
    val repository: String,
    val path: String,
)

internal data class ReadingSourceFolder(
    val bindingId: String,
    val repository: String,
    val path: String,
) {
    val id: String
        get() = "reading-origin:" + MessageDigest.getInstance("SHA-256")
            .digest(listOf(bindingId, repository, path).joinToString("\u0000").toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    val name: String get() = path.substringAfterLast('/').ifBlank { repository }
}

internal fun ReadingSourceLocation.parentFolder() =
    ReadingSourceFolder(bindingId, repository, path.substringBeforeLast('/', ""))

internal fun ReadingSourceFolder.parent() =
    if (path.isEmpty()) null else copy(path = path.substringBeforeLast('/', ""))

/** Only visible items participate. Identically named paths in different bindings remain distinct. */
internal fun readingSourceFolders(locations: Collection<ReadingSourceLocation>): Map<ReadingSourceFolder, Int> {
    val counts = linkedMapOf<ReadingSourceFolder, Int>()
    locations.forEach { source ->
        var parent: ReadingSourceFolder? = source.parentFolder()
        while (parent != null) {
            counts[parent] = (counts[parent] ?: 0) + 1
            parent = parent.parent()
        }
    }
    return counts
}
