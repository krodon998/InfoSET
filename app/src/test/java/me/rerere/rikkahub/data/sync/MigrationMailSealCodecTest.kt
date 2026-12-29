package me.rerere.rikkahub.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class MigrationMailSealCodecTest {
    private fun rsa(bits: Int = 3072) = KeyPairGenerator.getInstance("RSA").apply {
        initialize(bits)
    }.generateKeyPair()
    private fun ec() = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private fun binding(recipient: KeyPair, signer: KeyPair) = MigrationMailSealCodec.Binding(
        "com.infoset.app", "com.infoset.home", ByteArray(32) { 0x31 },
        MigrationMailSealCodec.digest(recipient.public.encoded),
        MigrationMailSealCodec.digest(signer.public.encoded),
    )

    private data class Packet(val wrapped: ByteArray, val iv: ByteArray, val encrypted: ByteArray)
    private data class Parsed(val header: ByteArray, val packets: List<Packet>, val signedBytes: ByteArray, val signature: ByteArray)

    /** Synthetic new-side fixture. This private key is NEVER in the converter or old live app.
     * The production receiver must validate exact stored pairing and signature before decryption. */
    private fun parse(bytes: ByteArray, expectedGroups: Int): Parsed {
        val backing = ByteArrayInputStream(bytes)
        return DataInputStream(backing).use { input ->
            val headerSize = input.readInt()
            require(headerSize in 1..1024)
            val header = ByteArray(headerSize).also(input::readFully)
            val packets = List(expectedGroups) {
                val wrappedSize = input.readInt()
                require(wrappedSize in 384..512)
                val wrapped = ByteArray(wrappedSize).also(input::readFully)
                val iv = ByteArray(12).also(input::readFully)
                val size = input.readLong()
                require(size in 16..1_000_000)
                Packet(wrapped, iv, ByteArray(size.toInt()).also(input::readFully))
            }
            val signedBytes = bytes.copyOfRange(0, bytes.size - backing.available())
            val signatureLength = input.readInt()
            require(signatureLength in 1..256)
            val sig = ByteArray(signatureLength).also(input::readFully)
            require(input.read() == -1)
            Parsed(header, packets, signedBytes, sig)
        }
    }

    private fun verified(parsed: Parsed, signer: KeyPair) = Signature.getInstance("SHA256withECDSA").run {
        initVerify(signer.public)
        update(parsed.signedBytes)
        verify(parsed.signature)
    }

    private fun open(parsed: Parsed, index: Int, recipient: KeyPair): String {
        val packet = parsed.packets[index]
        val wrap = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").apply {
            init(Cipher.DECRYPT_MODE, recipient.private, MigrationMailSealCodec.oaep)
        }
        val aes = wrap.doFinal(packet.wrapped)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, packet.iv))
                updateAAD(MigrationMailSealCodec.groupAad(parsed.header, index, packet.wrapped, packet.iv))
            }
            cipher.doFinal(packet.encrypted).toString(Charsets.UTF_8)
        } finally {
            aes.fill(0)
        }
    }

    @Test fun sameSignerReceiverRecoversSeparateAuthorityGroupsAndNoPlaintextLeaks() {
        val dir = Files.createTempDirectory("mail-seal-codec").toFile()
        try {
            val target = rsa()
            val origin = ec()
            val binding = binding(target, origin)
            val archive = File(dir, "mail.sealed")
            val secret1 = "native time-locked body only for verified destination"
            val secret2 = "different authority with unopened source version and tombstone"
            val result = MigrationMailSealCodec.write(archive, binding, target.public, origin,
                listOf({ it.write(secret1.toByteArray()) }, { it.write(secret2.toByteArray()) }))
            val raw = archive.readBytes()
            assertEquals(result.byteCount, archive.length())
            assertEquals(result.sha256, MigrationMailSealCodec.fileDigest(archive))
            assertEquals(2, result.groups)
            assertFalse(raw.toString(Charsets.ISO_8859_1).contains(secret1))
            assertFalse(raw.toString(Charsets.ISO_8859_1).contains(secret2))
            val parsed = parse(raw, 2)
            assertTrue(parsed.header.contentEquals(MigrationMailSealCodec.header(binding, 2)))
            assertTrue(verified(parsed, origin))
            assertFalse(verified(parsed, ec()))
            assertEquals(secret1, open(parsed, 0, target))
            assertEquals(secret2, open(parsed, 1, target))
            assertFalse(runCatching { open(parsed, 0, rsa()) }.isSuccess)
            assertEquals(listOf("mail.sealed"), dir.list()?.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun modifiedCiphertextWrongNonceAndReorderedPacketsFailAuthentication() {
        val dir = Files.createTempDirectory("mail-seal-tamper").toFile()
        try {
            val target = rsa()
            val origin = ec()
            val binding = binding(target, origin)
            val archive = File(dir, "mail.sealed")
            MigrationMailSealCodec.write(archive, binding, target.public, origin,
                listOf({ it.writeUTF("synthetic locked") }, { it.writeUTF("synthetic alias") }))
            val raw = archive.readBytes()
            val parsed = parse(raw, 2)
            val flipped = raw.copyOf().apply { this[parsed.signedBytes.size - 1] = (lastSigned(this, parsed) xor 1).toByte() }
            assertFalse(verified(parse(flipped, 2), origin))
            val wrongNonce = binding.copy(challenge = ByteArray(32) { 0x32 })
            val wrongHeader = MigrationMailSealCodec.header(wrongNonce, 2)
            assertFalse(parsed.header.contentEquals(wrongHeader))
            assertFalse(runCatching { open(parsed.copy(header = wrongHeader), 0, target) }.isSuccess)
            assertFalse(runCatching { open(parsed.copy(packets = parsed.packets.reversed()), 0, target) }.isSuccess)
            val foreignObject = File(dir, "forged.sealed")
            val wrongSigner = ec()
            val forgedBinding = binding(target, wrongSigner)
            MigrationMailSealCodec.write(foreignObject, forgedBinding, target.public, wrongSigner,
                listOf({ it.writeUTF("forged") }, { it.writeUTF("forged") }))
            assertFalse(verified(parse(foreignObject.readBytes(), 2), origin))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun lastSigned(bytes: ByteArray, parsed: Parsed) = bytes[parsed.signedBytes.size - 1].toInt()

    @Test fun interruptedWriterAndUntrustedRecipientNeverLeaveAnOutput() {
        val dir = Files.createTempDirectory("mail-seal-abort").toFile()
        try {
            val target = rsa()
            val origin = ec()
            val binding = binding(target, origin)
            val archive = File(dir, "mail.sealed")
            assertFalse(runCatching {
                MigrationMailSealCodec.write(archive, binding, target.public, origin, listOf({
                    it.writeUTF("private")
                    error("synthetic interruption")
                }))
            }.isSuccess)
            assertFalse(archive.exists())
            assertTrue(dir.list().orEmpty().isEmpty())
            assertFalse(runCatching {
                MigrationMailSealCodec.write(archive, binding, rsa().public, origin,
                    listOf({ it.writeUTF("blocked") }))
            }.isSuccess)
            assertFalse(archive.exists())
            assertFalse(runCatching { MigrationMailSealCodec.validateRecipient(rsa(2048).public) }.isSuccess)
        } finally {
            dir.deleteRecursively()
        }
    }
}
