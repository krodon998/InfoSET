package com.infoset.home.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Explicit portable JCA suite, NOT libsodium secretstream and never a fallback for it.
 * Streaming reads must target a private disposable staging sink, not active storage.
 * A valid prefix is not a complete stream until authenticated FINAL and EOF.
 * Callers own and erase their independent recovery/realm key arrays.
 */
interface HomeCrypto {
    val suite: String
    fun randomKey(): ByteArray
    fun seal(key: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray
    fun open(key: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray
}

object JcaHomeCrypto : HomeCrypto {
    const val SUITE = "AES256_GCM_FRAME_V1"
    const val KEY_BYTES = 32
    const val MAX_FRAME = 1024 * 1024
    override val suite: String get() = SUITE
    const val MAX_BYTES = 16 * 1024 * 1024
    const val MAX_STREAM = 256L * 1024 * 1024
    private const val TAG_BYTES = 16
    private const val MAX_AAD = 4 * 1024 * 1024
    private const val MAX_FRAMES = 256L
    private val magic = "ISETGCM1".toByteArray(Charsets.US_ASCII)
    private val info = "infoset.home/AES256_GCM_FRAME_V1".toByteArray(Charsets.US_ASCII)
    private val wrapPrefix = "infoset.home/key-wrap/v1\u0000".toByteArray(Charsets.US_ASCII)
    private val random = SecureRandom()

    override fun randomKey(): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)

    override fun seal(key: ByteArray, aad: ByteArray, plaintext: ByteArray): ByteArray {
        require(plaintext.size <= MAX_BYTES)
        return ByteArrayOutputStream().also { encrypt(key, aad, ByteArrayInputStream(plaintext), it) }.toByteArray()
    }

    override fun open(key: ByteArray, aad: ByteArray, ciphertext: ByteArray): ByteArray {
        require(ciphertext.size <= MAX_BYTES + magic.size + KEY_BYTES + (MAX_BYTES / MAX_FRAME + 1) * (5 + TAG_BYTES))
        val sink = object : ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) {
                require(size() + len <= MAX_BYTES)
                super.write(b, off, len)
            }
        }
        return sink.also { decrypt(key, aad, ByteArrayInputStream(ciphertext), it) }.toByteArray()
    }

    /** Never closes caller-owned streams. A failure may leave partial ciphertext in output. */
    fun encrypt(key: ByteArray, aad: ByteArray, input: InputStream, output: OutputStream) {
        encryptWithSalt(key, aad, input, output, randomKey())
    }

    // Private solely to permit deterministic cross-implementation fixture via reflection.
    private fun encryptWithSalt(key: ByteArray, aad: ByteArray, input: InputStream, output: OutputStream, salt: ByteArray) {
        require(key.size == KEY_BYTES && aad.size <= MAX_AAD && salt.size == KEY_BYTES)
        val derived = derive(key, salt)
        val aadHash = MessageDigest.getInstance("SHA-256").digest(aad)
        val out = DataOutputStream(output)
        val plain = ByteArray(MAX_FRAME)
        try {
            out.write(magic)
            out.write(salt)
            var seq = 0L
            var total = 0L
            while (true) {
                var count = 0
                while (count < plain.size) {
                    val n = input.read(plain, count, plain.size - count)
                    if (n < 0) break
                    // A broken InputStream must not produce an infinite loop.
                    require(n > 0) { "Invalid stream progress" }
                    count += n
                }
                if (count == 0) break
                total += count
                require(total <= MAX_STREAM && seq < MAX_FRAMES)
                writeFrame(out, derived, salt, aadHash, seq++, count, 0, plain)
                if (count < plain.size) break
            }
            writeFrame(out, derived, salt, aadHash, seq, 0, 1, plain)
            out.flush()
        } finally {
            derived.fill(0)
            plain.fill(0)
        }
    }

    /**
     * Decrypt only to private staging. Frames are independently authenticated but
     * this method succeeds only on complete authentication, with no trailing bytes.
     * If it throws, discard the entire staging sink.
     */
    fun decrypt(key: ByteArray, aad: ByteArray, input: InputStream, output: OutputStream) {
        require(key.size == KEY_BYTES && aad.size <= MAX_AAD)
        val source = DataInputStream(input)
        val actualMagic = ByteArray(magic.size).also(source::readFully)
        require(MessageDigest.isEqual(actualMagic, magic)) { "Unsupported encrypted stream" }
        val salt = ByteArray(KEY_BYTES).also(source::readFully)
        val derived = derive(key, salt)
        val aadHash = MessageDigest.getInstance("SHA-256").digest(aad)
        try {
            var seq = 0L
            var total = 0L
            var previousShortData = false
            while (true) {
                val count = source.readInt()
                val flag = source.readUnsignedByte()
                require(
                    flag == 1 && count == 0 && seq <= MAX_FRAMES ||
                    flag == 0 && count in 1..MAX_FRAME && seq < MAX_FRAMES && !previousShortData
                ) { "Invalid encrypted frame" }
                total += count
                require(total <= MAX_STREAM)
                val encrypted = ByteArray(count + TAG_BYTES).also(source::readFully)
                val cipher = cipher(Cipher.DECRYPT_MODE, derived, salt, aadHash, seq, count, flag)
                val plain = cipher.doFinal(encrypted)
                try {
                    check(plain.size == count)
                    if (flag == 1) {
                        require(source.read() == -1) { "Trailing encrypted bytes" }
                        output.flush()
                        return
                    }
                    output.write(plain)
                } finally {
                    plain.fill(0)
                }
                previousShortData = count < MAX_FRAME
                seq++
            }
        } finally {
            derived.fill(0)
        }
    }

    fun wrapKey(recoveryKey: ByteArray, aad: ByteArray, dataKey: ByteArray): ByteArray {
        require(recoveryKey.size == KEY_BYTES && dataKey.size == KEY_BYTES && aad.size <= MAX_AAD - wrapPrefix.size)
        require(!MessageDigest.isEqual(recoveryKey, dataKey)) { "Independent recovery key required" }
        return seal(recoveryKey, wrapPrefix + aad, dataKey)
    }

    fun unwrapKey(recoveryKey: ByteArray, aad: ByteArray, wrapped: ByteArray): ByteArray {
        require(recoveryKey.size == KEY_BYTES && aad.size <= MAX_AAD - wrapPrefix.size)
        // Fixed 40 byte header + DATA header/32+tag + FINAL header/tag.
        require(wrapped.size == 40 + 5 + KEY_BYTES + TAG_BYTES + 5 + TAG_BYTES) { "Invalid wrapped key size" }
        val result = open(recoveryKey, wrapPrefix + aad, wrapped)
        if (result.size != KEY_BYTES || MessageDigest.isEqual(result, recoveryKey)) {
            result.fill(0)
            error("Invalid wrapped key")
        }
        return result
    }

    /** RFC5869 Extract and Expand, one SHA256 output block (L=32). */
    private fun derive(key: ByteArray, salt: ByteArray): ByteArray = hkdf32(key, salt, info)

    private fun hkdf32(key: ByteArray, salt: ByteArray, context: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(key)
        try {
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(context)
            return mac.doFinal(byteArrayOf(1))
        } finally {
            prk.fill(0)
        }
    }

    private fun cipher(mode: Int, key: ByteArray, salt: ByteArray, hash: ByteArray,
                       seq: Long, count: Int, flag: Int): Cipher {
        val nonce = ByteBuffer.allocate(12).putInt(0).putLong(seq).array()
        val bound = ByteBuffer.allocate(magic.size + salt.size + hash.size + 8 + 4 + 1)
            .put(magic).put(salt).put(hash).putLong(seq).putInt(count).put(flag.toByte()).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, nonce))
            updateAAD(bound)
        }
    }

    private fun writeFrame(out: DataOutputStream, key: ByteArray, salt: ByteArray, hash: ByteArray,
                           seq: Long, count: Int, flag: Int, data: ByteArray) {
        val ciphertext = cipher(Cipher.ENCRYPT_MODE, key, salt, hash, seq, count, flag)
            .doFinal(data, 0, count)
        check(ciphertext.size == count + TAG_BYTES)
        out.writeInt(count)
        out.writeByte(flag)
        out.write(ciphertext)
    }
}
