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
    const val FALLBACK_PREFIX = "migration-tool-output-session-"
    data class Startup(val live: File, val retained: File?, val withdrawalFailed: Boolean)
    @Volatile private var startup: Startup? = null

    /** Both the writer and the local shell mount must use this same path. If
     * withdrawal fails, use an isolated new session path, never the old mount. */
    fun initialize(files: File, noBackup: File): Startup = select(files, noBackup).also { startup = it }
    fun liveDirectory(): File = checkNotNull(startup) { "TOOL_OUTPUT_STARTUP_NOT_INITIALIZED" }.live
    internal fun select(files: File, noBackup: File,
        withdraw: (File, File) -> File? = ::withdrawLiveMount): Startup {
        val ordinary = File(files, "tool_outputs")
        return try {
            val retained = withdraw(files, noBackup)
            check(Files.notExists(ordinary.toPath(), NOFOLLOW_LINKS))
            Startup(ordinary, retained, false)
        } catch (_: Exception) {
            // Fresh namespace even if mkdirs subsequently fails: then only the
            // tool path is unavailable; regular app startup is unaffected.
            val fresh = File(noBackup, FALLBACK_PREFIX + UUID.randomUUID())
            Startup(fresh, null, true)
        }
    }
    fun withdrawLiveMount(files: File, noBackup: File): File? {
        val source = File(files, "tool_outputs")
        if (Files.notExists(source.toPath(), NOFOLLOW_LINKS)) return null
        check(Files.exists(source.toPath(), NOFOLLOW_LINKS)) { "TOOL_OUTPUT_SOURCE_UNREADABLE" }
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
        // symlinks. On failure select() withdraws access by switching the live mount instead.
        Files.move(source.toPath(), destination.toPath(), ATOMIC_MOVE)
        check(Files.notExists(source.toPath(), NOFOLLOW_LINKS)) { "TOOL_OUTPUT_LIVE_MOUNT_NOT_WITHDRAWN" }
        return destination
    }
}
