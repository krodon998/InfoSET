package me.rerere.rikkahub.data.sync

import java.io.File
import java.io.OutputStream
import java.util.zip.ZipFile
import net.lingala.zip4j.io.outputstream.ZipOutputStream as EncryptedZipOutput
import net.lingala.zip4j.ZipFile as EncryptedZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod

internal object ProtectedBackupArchive {
    private const val ENTRY = "infoset-protected-v1.zip"

    fun output(archive: File, recoveryCode: String): OutputStream {
        require(BackupRecoveryCode.valid(recoveryCode))
        val output = archive.outputStream().buffered()
        try {
            return EncryptedZipOutput(output, recoveryCode.toCharArray()).apply {
                putNextEntry(ZipParameters().apply {
                    fileNameInZip = ENTRY
                    isEncryptFiles = true
                    encryptionMethod = EncryptionMethod.AES
                    aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
                    // The size is unknown until the inner ZIP closes.
                    compressionMethod = CompressionMethod.DEFLATE
                    compressionLevel = net.lingala.zip4j.model.enums.CompressionLevel.NO_COMPRESSION
                })
            }
        } catch (e: Throwable) {
            output.close()
            throw e
        }
    }

    inline fun <T> read(archive: File, directory: File, recoveryCode: () -> String, block: (ZipFile) -> T): T =
        read(archive, directory, recoveryCode, false, block)

    inline fun <T> read(archive: File, directory: File, recoveryCode: () -> String, requireProtected: Boolean, block: (ZipFile) -> T): T {
        EncryptedZipFile(archive).use { outer ->
            val headers = outer.fileHeaders
            if (headers.none { it.fileName == ENTRY }) {
                require(!requireProtected) { "请选择加密的单应用备份" }
                return ZipFile(archive).use(block)
            }
            val header = headers.singleOrNull()
            require(header != null && header.fileName == ENTRY && header.isEncrypted &&
                header.encryptionMethod == EncryptionMethod.AES &&
                header.aesExtraDataRecord?.aesKeyStrength == AesKeyStrength.KEY_STRENGTH_256) {
                "加密备份格式无效。"
            }
            outer.setPassword(recoveryCode().toCharArray())
            val inner = File.createTempFile("restore-", ".zip", directory)
            try {
                try {
                    outer.getInputStream(header).use { source ->
                        inner.outputStream().buffered().use { target -> source.copyTo(target) }
                    }
                } catch (_: net.lingala.zip4j.exception.ZipException) {
                    throw IllegalArgumentException("恢复码不匹配或备份已损坏。")
                }
                return ZipFile(inner).use(block)
            } finally {
                check(inner.delete() || !inner.exists()) { "无法清理临时恢复文件。" }
            }
        }
    }
}
