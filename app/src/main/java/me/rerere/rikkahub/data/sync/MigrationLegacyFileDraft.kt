package me.rerere.rikkahub.data.sync

import android.content.Context
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/** Old-source draft for known content attachments only. No provider secrets,
 * runtime grants, app-private keys, unknown directories or incomplete downloads.
 * Original paths stay in authenticated ciphertext, never archive paths. */
internal object MigrationLegacyFileDraft {
    const val FORMAT = "OLD-FILE-DRAFT-1"
    private const val CHUNK_BYTES = 32L * 1024 * 1024
    internal val oldAttachmentRoots = (BackupManager.ATTACHMENT_FOLDERS + listOf("images", "generated-speech")).distinct()

    data class CapturedFile(
        val sourceRoot: String,
        val relativePath: String,
        val staged: File,
        val bytes: Long,
        val sha256: String,
    )

    /** Explicit fixtureable capture. The temporary raw file is app-private;
     * the only outgoing representation is recipient-sealed. */
    suspend fun stageKnownAttachments(context: Context, scope: MigrationWriteFence.Scope,
        privateStaging: File): List<CapturedFile> {
        require(privateStaging.canonicalFile.toPath().startsWith(context.cacheDir.canonicalFile.toPath()) &&
            privateStaging.isDirectory && !Files.isSymbolicLink(privateStaging.toPath()))
        val result = mutableListOf<CapturedFile>()
        for (rootName in oldAttachmentRoots.sorted()) {
            val root = File(context.filesDir, rootName)
            if (!root.exists()) continue
            require(root.isDirectory && !Files.isSymbolicLink(root.toPath()))
            val files = Files.walk(root.toPath()).use { stream ->
                val paths = stream.iterator().asSequence().toList()
                paths.forEach { path ->
                    require(!Files.isSymbolicLink(path) &&
                        (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) || Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)))
                }
                paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.sortedBy { it.toString() }
            }
            for (path in files) {
                scope.checkpoint()
                val source = path.toFile()
                val relative = path.toFile().relativeTo(root).invariantSeparatorsPath
                require(relative.isNotEmpty() && '\\' !in relative && relative.split('/').none { it.isBlank() || it == "." || it == ".." })
                // Neither a partial media transfer nor grant/secret file can
                // become a permanent local object without an explicit domain recipe.
                require(!source.name.endsWith(".part") && !source.name.endsWith(".tmp") &&
                    !source.name.endsWith(".partial")) { "Incomplete local attachment needs reconciliation" }
                scope.declareRawInput(source)
                val hash = scope.expectFile(source)
                val target = File(privateStaging, "file-${result.size}.bin")
                scope.stageFile(source, target)
                result += CapturedFile(rootName, relative, target, target.length(), hash)
            }
        }
        return result
    }

    /** Split large files at fixed bounded chunks. Hash of every complete staged
     * source is checked before and after group encoding; staging is private.
     * One empty-file group preserves existence and empty vs missing distinction. */
    fun groups(files: List<CapturedFile>, generation: String, checkpoint: () -> Unit = {}):
        List<(DataOutputStream) -> Unit> {
        require(java.util.UUID.fromString(generation).toString() == generation)
        return buildList {
            for (file in files) {
                val segmentCount = if (file.bytes == 0L) 1L else (file.bytes - 1) / CHUNK_BYTES + 1
                require(segmentCount <= MigrationMailSealCodec.MAX_GROUPS - size)
                val digest = MessageDigest.getInstance("SHA-256")
                var nextOffset = 0L
                for (part in 0 until segmentCount.toInt()) {
                    val start = part * CHUNK_BYTES
                    val sizeBytes = minOf(CHUNK_BYTES, file.bytes - start)
                    add { output ->
                        checkpoint()
                        check(start == nextOffset) { "Draft file chunks must be emitted once in order" }
                        require(file.staged.isFile && file.staged.length() == file.bytes)
                        output.writeUTF(FORMAT)
                        output.writeUTF(generation)
                        output.writeUTF(file.sourceRoot)
                        // Write length-framed UTF8, allowing long Unicode names.
                        val path = file.relativePath.toByteArray(Charsets.UTF_8)
                        require(path.size in 1..128 * 1024)
                        output.writeInt(path.size); output.write(path)
                        output.writeUTF(file.sha256)
                        output.writeLong(file.bytes)
                        output.writeLong(start)
                        output.writeLong(sizeBytes)
                        RandomAccessFile(file.staged, "r").use { input ->
                            input.seek(start)
                            val buffer = ByteArray(128 * 1024)
                            try {
                                var remaining = sizeBytes
                                while (remaining > 0) {
                                    checkpoint()
                                    val n = minOf(remaining, buffer.size.toLong()).toInt()
                                    input.readFully(buffer, 0, n)
                                    output.write(buffer, 0, n)
                                    digest.update(buffer, 0, n)
                                    remaining -= n
                                }
                            } finally { buffer.fill(0) }
                        }
                        nextOffset = Math.addExact(nextOffset, sizeBytes)
                        if (part == segmentCount.toInt() - 1) {
                            check(nextOffset == file.bytes && digest.digest().joinToString("") { "%02x".format(it) } == file.sha256) {
                                "Draft file changed during emission"
                            }
                        }
                    }
                }
            }
        }
    }

    fun verifyStaging(files: List<CapturedFile>) {
        for (file in files) {
            check(file.staged.isFile && file.staged.length() == file.bytes &&
                MigrationMailSealCodec.fileDigest(file.staged) == file.sha256) { "Staged source attachment changed" }
        }
    }
}
