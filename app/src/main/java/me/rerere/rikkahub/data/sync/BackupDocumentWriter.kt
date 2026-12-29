package me.rerere.rikkahub.data.sync

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** SAF providers are not necessarily local or atomic. Never report success merely
 * because a temp file was created or a target URI was returned. */
internal object BackupDocumentWriter {
    suspend fun writeVerified(source: File, resolver: ContentResolver, destination: Uri,
        progress: (String, Long, Long) -> Unit = { _, _, _ -> }) =
        writeVerified(source, { resolver.openOutputStream(destination, "wt") },
            { resolver.openInputStream(destination) }, progress)

    internal suspend fun writeVerified(source: File, openOutput: () -> OutputStream?,
        openInput: () -> InputStream?, progress: (String, Long, Long) -> Unit = { _, _, _ -> }) = withContext(Dispatchers.IO) {
        require(source.isFile && source.length() > 0) { "备份文件为空" }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        var written = 0L
        val planned = source.length()
        var reported = 0L
        progress("保存", 0L, planned)
        requireNotNull(openOutput()) { "备份保存位置不可写" }.use { output ->
            source.inputStream().buffered().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val size = input.read(buffer)
                    if (size < 0) break
                    output.write(buffer, 0, size)
                    digest.update(buffer, 0, size)
                    written += size
                    if (written - reported >= 4L * 1024 * 1024) {
                        progress("保存", written, planned)
                        reported = written
                    }
                }
                output.flush()
            }
        }
        check(written == planned && written == source.length()) { "备份源文件已变化" }
        progress("保存", written, planned)
        currentCoroutineContext().ensureActive()
        val expected = digest.digest()
        var read = 0L
        reported = 0L
        progress("读回校验", 0L, written)
        requireNotNull(openInput()) { "保存后无法重新读取备份" }.use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
                read += size
                check(read <= written) { "备份长度不符" }
                if (read - reported >= 4L * 1024 * 1024) {
                    progress("读回校验", read, written)
                    reported = read
                }
            }
        }
        currentCoroutineContext().ensureActive()
        check(read == written && MessageDigest.isEqual(expected, digest.digest())) { "保存后的备份校验未通过" }
        progress("读回校验", read, written)
    }
}
