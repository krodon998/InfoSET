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
) {
    private fun file(id: UUID) = AtomicFile(File(directory, "$id.snapshot"))

    fun write(id: UUID, snapshot: T) {
        check(directory.isDirectory || directory.mkdirs())
        val contents = SecretCipher.encrypt(JsonInstant.encodeToString(serializer, snapshot)).toByteArray(Charsets.UTF_8)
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

    fun read(id: UUID): T =
        JsonInstant.decodeFromString(serializer, SecretCipher.decrypt(file(id).readFully().toString(Charsets.UTF_8)))
}
