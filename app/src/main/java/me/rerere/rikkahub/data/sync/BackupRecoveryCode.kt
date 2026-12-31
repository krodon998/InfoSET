package me.rerere.rikkahub.data.sync

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import me.rerere.rikkahub.utils.SecretCipher

internal object BackupRecoveryCode {
    private const val PREFIX = "ISET1."

    fun generate(): String {
        val secret = ByteArray(32).also(SecureRandom()::nextBytes)
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(secret + checksum(secret))
    }

    fun valid(code: String): Boolean {
        if (!code.startsWith(PREFIX) || code.length != PREFIX.length + 48) return false
        val bytes = try {
            Base64.getUrlDecoder().decode(code.removePrefix(PREFIX))
        } catch (_: IllegalArgumentException) {
            return false
        }
        return bytes.size == 36 &&
            MessageDigest.isEqual(bytes.copyOfRange(32, 36), checksum(bytes.copyOf(32)))
    }

    private fun checksum(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).copyOf(4)
}

internal class BackupRecoveryKeyStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "infoset-backup-key.enc"))

    fun exists(): Boolean = synchronized(lock) { file.baseFile.isFile || File(file.baseFile.path + ".bak").isFile }

    fun read(): String = synchronized(lock) {
        check(exists()) { "请先在备份与恢复中设置恢复码。" }
        val code = SecretCipher.decrypt(file.readFully().decodeToString())
        check(BackupRecoveryCode.valid(code)) { "本机恢复码不可用，请重新输入保存的恢复码。" }
        code
    }

    fun save(code: String) = synchronized(lock) {
        require(BackupRecoveryCode.valid(code)) { "恢复码格式或校验不正确。" }
        val encrypted = SecretCipher.encrypt(code).toByteArray(Charsets.UTF_8)
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (e: Throwable) {
            file.failWrite(output)
            throw e
        }
    }

    private companion object {
        val lock = Any()
    }
}
