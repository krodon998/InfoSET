package me.rerere.rikkahub.data.sync

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.UUID

/** The previous launch cleanup withdrew globally mounted /tool_outputs access
 * by deleting the directory. Withdraw that access WITHOUT discarding possibly
 * unique evidence. This quarantine is never bound into any workspace, never
 * indexed by a normal read tool, and never included in normal attachment backup.
 * Only the explicit authenticated old-install migration draft may read it.
 * No inferred TTL or authorization: already-deleted outputs cannot be recovered. */
internal object ToolOutputStartupRetention {
    const val RETAINED = "migration-retained-tool-outputs"
    fun withdrawLiveMount(files: File, noBackup: File): File? {
        val source = File(files, "tool_outputs")
        if (!Files.exists(source.toPath(), NOFOLLOW_LINKS)) return null
        if (Files.isDirectory(source.toPath(), NOFOLLOW_LINKS) && source.list()?.isEmpty() == true) {
            // Atomic empty-directory removal only; never recursively delete.
            Files.delete(source.toPath())
            return null
        }
        val retained = File(noBackup, RETAINED)
        require(!Files.isSymbolicLink(retained.toPath())) { "TOOL_OUTPUT_RETENTION_ALIAS" }
        check(retained.mkdirs() || Files.isDirectory(retained.toPath(), NOFOLLOW_LINKS)) { "TOOL_OUTPUT_RETENTION_UNAVAILABLE" }
        val destination = File(retained, UUID.randomUUID().toString())
        check(!Files.exists(destination.toPath(), NOFOLLOW_LINKS))
        // Same app data filesystem, atomic rename, no reading payloads or following
        // symlinks. A failure lets the caller fail closed before creating tool readers.
        Files.move(source.toPath(), destination.toPath(), ATOMIC_MOVE)
        check(!Files.exists(source.toPath(), NOFOLLOW_LINKS)) { "TOOL_OUTPUT_LIVE_MOUNT_NOT_WITHDRAWN" }
        return destination
    }
}
