package me.rerere.rikkahub.data.sync

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.KeyPair
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.CipherOutputStream
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * Converter-opaque migration envelope, never part of the password-openable ordinary backup.
 *
 * A destination app must remember the exact pairing nonce and trusted origin signing
 * public-key digest from authenticated package-to-package IPC. It must verify the ECDSA
 * signature over the entire framing before decrypting ANY group or publishing a row.
 * Public-key encryption by itself would allow a converter to forge a new ciphertext.
 * Individual AES-GCM groups bind the archive header, order, wrapped key and IV. Each
 * group can contain one native authority domain (the authority itself is encrypted).
 * No plaintext group is staged to disk by this writer.
 */
internal object MigrationMailSealCodec {
    const val FORMAT = "INFOSET-MAIL-SEAL-V1"
    const val MAX_GROUPS = 100_000
    const val MAX_GROUP_BYTES = 512L * 1024 * 1024
    private val random = SecureRandom()
    // AndroidKeyStore on API 26-34 defaults its OAEP MGF to SHA-1. Pin both
    // hashes explicitly, so receiver implementations never fall back to PKCS#1 v1.5.
    internal val oaep = OAEPParameterSpec(
        "SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT,
    )

    data class Binding(
        val originPackage: String,
        val destinationPackage: String,
        val challenge: ByteArray,
        val recipientKeyDigest: ByteArray,
        val originSigningKeyDigest: ByteArray,
    ) {
        init {
            require(challenge.size == 32 && recipientKeyDigest.size == 32 && originSigningKeyDigest.size == 32)
            require(originPackage.length in 1..255 && destinationPackage.length in 1..255)
            require(originPackage != destinationPackage)
        }
    }

    data class Receipt(val groups: Int, val byteCount: Long, val sha256: String)

    fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun validateRecipient(key: PublicKey) {
        require(key is RSAPublicKey && key.modulus.bitLength() in 3072..4096 &&
            key.publicExponent >= java.math.BigInteger.valueOf(65537L)) {
            "Unsupported migration destination key"
        }
    }

    /** Pure writer; only the authenticated [VerifiedMigrationMailRecipient] path may use this
     * for actual user data. The pure interface is retained for synthetic crypto tests. */
    fun write(
        out: File,
        binding: Binding,
        recipient: PublicKey,
        originSigning: KeyPair,
        groups: List<(DataOutputStream) -> Unit>,
    ): Receipt {
        validateRecipient(recipient)
        require(groups.size in 1..MAX_GROUPS)
        require(MessageDigest.isEqual(binding.recipientKeyDigest, digest(recipient.encoded)))
        require(MessageDigest.isEqual(binding.originSigningKeyDigest, digest(originSigning.public.encoded)))
        require(originSigning.public.algorithm == "EC")
        check(!out.exists() && out.parentFile?.isDirectory == true)
        val directory = requireNotNull(out.parentFile)
        val archive = File.createTempFile("mail-sealed-", ".part", directory)
        val header = header(binding, groups.size)
        try {
            FileOutputStream(archive).use { file ->
                val target = DataOutputStream(file.buffered())
                target.writeInt(header.size)
                target.write(header)
                for ((index, writeGroup) in groups.withIndex()) {
                    val aes = ByteArray(32).also(random::nextBytes)
                    val iv = ByteArray(12).also(random::nextBytes)
                    val ciphertext = File.createTempFile("mail-group-", ".part", directory)
                    try {
                        val wrap = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
                        wrap.init(Cipher.ENCRYPT_MODE, recipient, oaep)
                        val wrapped = wrap.doFinal(aes)
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, iv))
                        cipher.updateAAD(groupAad(header, index, wrapped, iv))
                        CipherOutputStream(ciphertext.outputStream().buffered(), cipher).use { encrypted ->
                            val group = DataOutputStream(LimitedOutput(encrypted, MAX_GROUP_BYTES))
                            writeGroup(group)
                            group.flush()
                        }
                        val size = ciphertext.length()
                        require(size in 16..MAX_GROUP_BYTES + 16) { "Migration group exceeds its bounds" }
                        target.writeInt(wrapped.size)
                        target.write(wrapped)
                        target.write(iv)
                        target.writeLong(size)
                        ciphertext.inputStream().buffered().use { it.copyTo(target) }
                    } finally {
                        aes.fill(0)
                        check(ciphertext.delete() || !ciphertext.exists()) { "Could not clear encrypted migration staging" }
                    }
                }
                target.flush()
                file.fd.sync()
            }
            val signer = Signature.getInstance("SHA256withECDSA").apply { initSign(originSigning.private) }
            archive.inputStream().buffered().use { stream ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    signer.update(buffer, 0, count)
                }
            }
            val signature = signer.sign()
            require(signature.size in 1..256)
            FileOutputStream(archive, true).use { file ->
                val target = DataOutputStream(file)
                target.writeInt(signature.size)
                target.write(signature)
                target.flush()
                file.fd.sync()
            }
            val receipt = Receipt(groups.size, archive.length(), fileDigest(archive))
            check(!out.exists()) { "Migration output already exists" }
            check(archive.renameTo(out)) { "Could not commit sealed migration envelope" }
            return receipt
        } finally {
            check(archive.delete() || !archive.exists()) { "Could not clear encrypted migration staging" }
        }
    }

    internal fun header(binding: Binding, count: Int): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { output ->
            output.writeUTF(FORMAT)
            output.writeUTF(binding.originPackage)
            output.writeUTF(binding.destinationPackage)
            output.write(binding.challenge)
            output.write(binding.recipientKeyDigest)
            output.write(binding.originSigningKeyDigest)
            output.writeInt(count)
        }
    }.toByteArray()

    internal fun groupAad(header: ByteArray, index: Int, wrapped: ByteArray, iv: ByteArray): ByteArray =
        header + ByteBuffer.allocate(8).putInt(index).putInt(wrapped.size).array() + wrapped + iv

    fun fileDigest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private class LimitedOutput(target: OutputStream, private val limit: Long) : FilterOutputStream(target) {
        private var count = 0L
        override fun write(value: Int) {
            reserve(1)
            out.write(value)
        }
        override fun write(bytes: ByteArray, off: Int, len: Int) {
            require(off >= 0 && len >= 0 && off <= bytes.size - len)
            reserve(len.toLong())
            out.write(bytes, off, len)
        }
        private fun reserve(bytes: Long) {
            require(bytes >= 0 && bytes <= limit - count) { "Migration group exceeds its bounds" }
            count += bytes
        }
    }
}
