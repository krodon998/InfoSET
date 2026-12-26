package me.rerere.rikkahub.data.files

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

internal object MomentVideoStorage {
    const val MAX_BYTES = 64L * 1024 * 1024
    private val path = Regex("""moment_videos/[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}\.mp4""")

    fun owns(root: File, relativePath: String): Boolean {
        if (!path.matches(relativePath)) return false
        val file = File(root.canonicalFile, relativePath)
        return file.canonicalFile == file
    }

    fun readable(root: File, row: me.rerere.rikkahub.data.db.entity.ManagedFileEntity): File? {
        if (row.folder != FileFolders.MOMENT_VIDEOS || row.mimeType != "video/mp4") return null
        if (!owns(root, row.relativePath) || row.sizeBytes !in 1L..MAX_BYTES) return null
        return File(root, row.relativePath).takeIf { it.isFile && it.canRead() && it.length() == row.sizeBytes }
    }

    // Stage only in the caller's private cache; a failed stage never leaves media behind.
    fun stage(input: InputStream, staging: File, limit: Long = MAX_BYTES) {
        try {
            staging.outputStream().use { out ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= limit) { "Video exceeds import limit" }
                    out.write(buffer, 0, count)
                }
            }
            RandomAccessFile(staging, "r").use { file ->
                val boxSize = file.readInt().toLong() and 0xffffffffL
                require(file.readInt() == 0x66747970 && boxSize in 16L..file.length()) {
                    "Missing MP4 file-type box"
                }
            }
        } catch (failure: Exception) {
            staging.delete()
            throw failure
        }
    }
}
