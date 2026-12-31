package me.rerere.rikkahub.data.sync

import android.util.AtomicFile
import java.io.File
import java.util.UUID
import kotlinx.serialization.KSerializer
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.SecretCipher

internal open class EncryptedSnapshotStore<T>(
    private val directory: File,
    private val serializer: KSerializer<T>,
    private val compress: Boolean = false,
) {
    private fun file(id: UUID) = AtomicFile(File(directory, "$id.snapshot"))

    fun write(id: UUID, snapshot: T) {
        check(directory.isDirectory || directory.mkdirs())
        val encoded = JsonInstant.encodeToString(serializer, snapshot)
        val clear = if (compress && encoded.length >= 8192) {
            val buffer = java.io.ByteArrayOutputStream()
            java.util.zip.GZIPOutputStream(buffer).use { it.write(encoded.toByteArray()) }
            "gzip1:" + java.util.Base64.getEncoder().encodeToString(buffer.toByteArray())
        } else encoded
        val contents = SecretCipher.encrypt(clear).toByteArray(Charsets.UTF_8)
        val target = file(id)
        val stream = target.startWrite()
        try {
            stream.write(contents)
            target.finishWrite(stream)
        } catch (failure: Throwable) {
            target.failWrite(stream)
            throw failure
        }
    }

    fun discard(id: UUID) = file(id).delete()

    protected fun fingerprint(id: UUID): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file(id).openRead().use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                val size = input.read(bytes)
                if (size < 0) break
                digest.update(bytes, 0, size)
            }
        }
        return java.util.Base64.getEncoder().encodeToString(digest.digest())
    }

    fun read(id: UUID): T {
        val data = SecretCipher.decrypt(file(id).readFully().toString(Charsets.UTF_8))
        val value = if (compress && data.startsWith("gzip1:")) {
            val packed = java.util.Base64.getDecoder().decode(data.substring(6))
            java.util.zip.GZIPInputStream(packed.inputStream()).bufferedReader().use { it.readText() }
        } else data
        return JsonInstant.decodeFromString(serializer, value)
    }
}
