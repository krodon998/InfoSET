package me.rerere.rikkahub.data.vault

import java.io.InputStream
import java.io.OutputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import kotlinx.serialization.json.*
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.*

internal object JournalPack {
    private val magic = "AIREV001".toByteArray()
    private const val MAX = 64 * 1024 * 1024

    private fun cipher(header: ByteArray, pass: CharArray, mode: Int): Cipher {
        require(pass.size >= 12 && header.size == 36 && header.take(8) == magic.toList())
        val spec = PBEKeySpec(pass, header.copyOfRange(8, 24), 600000, 256)
        val raw = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            try { init(mode, SecretKeySpec(raw, "AES"), GCMParameterSpec(128, header, 24, 12)) }
            finally { raw.fill(0) }
            updateAAD(header)
        }
    }

    fun write(journal: LocalJournal, pass: CharArray, output: OutputStream): Int {
        val ids = journal.ids(Int.MAX_VALUE)
        val header = magic + ByteArray(28).also { SecureRandom().nextBytes(it) }
        val cipher = cipher(header, pass, Cipher.ENCRYPT_MODE)
        val data = buildJsonObject {
            put("schema", 1)
            put("exportedAt", System.currentTimeMillis())
            put("count", ids.size)
            put("records", buildJsonArray {
                ids.forEach { id ->
                    val row = journal.load(id)
                    add(buildJsonObject {
                        put("record", row)
                        put("hash", journalHash(row.toString()))
                    })
                }
            })
        }.toString().toByteArray()
        try {
            require(data.size <= MAX - 52)
            val bytes = cipher.doFinal(data)
            output.write(header)
            output.write(bytes)
            output.flush()
        } finally { data.fill(0) }
        return ids.size
    }

    fun restore(journal: LocalJournal, pass: CharArray, input: InputStream): Int {
        val buffer = ByteArrayOutputStream()
        val block = ByteArray(8192)
        while (true) {
            val n = input.read(block)
            if (n < 0) break
            require(buffer.size() + n <= MAX)
            buffer.write(block, 0, n)
        }
        val bytes = buffer.toByteArray()
        require(bytes.size >= 52)
        val clear = cipher(bytes.copyOfRange(0, 36), pass, Cipher.DECRYPT_MODE).doFinal(bytes,36,bytes.size - 36)
        val data = try { Json.parseToJsonElement(clear.decodeToString()).jsonObject } finally { clear.fill(0) }
        val records = data.getValue("records").jsonArray
        check(data.field("schema") == "1" && data.field("count").toInt() == records.size)
        val rows = records.map {
            val row = it.jsonObject.getValue("record").jsonObject
            check(journalHash(row.toString()) == it.jsonObject.field("hash"))
            verifiedJournal(row, false)
        }
        check(rows.map { it.field("id") }.distinct().size == rows.size)
        check(rows.map { it.field("source_tag") }.distinct().size == rows.size)
        journal.merge(rows)
        return rows.size
    }
}
