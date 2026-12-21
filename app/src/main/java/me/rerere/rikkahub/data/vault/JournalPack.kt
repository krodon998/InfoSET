package me.rerere.rikkahub.data.vault

import java.io.DataInputStream
import java.io.DataOutputStream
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
    private val current = "ISETD002".toByteArray()
    private const val MAX = 64 * 1024 * 1024

    private fun key(header: ByteArray, pass: CharArray): SecretKeySpec {
        require(pass.size >= 12 && header.size == 36)
        val spec = PBEKeySpec(pass, header.copyOfRange(8, 24), 600000, 256)
        val raw = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
        return try { SecretKeySpec(raw, "AES") } finally { raw.fill(0) }
    }

    // Bound peak memory to one page, authenticate the package header, sequence and count.
    private fun frame(key: SecretKeySpec, header: ByteArray, index: Int, mode: Int): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            val iv = header.copyOfRange(24, 36)
            java.nio.ByteBuffer.wrap(iv).putInt(8, index)
            init(mode, key, GCMParameterSpec(128, iv))
            updateAAD(header)
        }

    fun write(journal: LocalJournal, pass: CharArray, output: OutputStream, diaryOnly: Boolean = false): Int {
        val header = current + ByteArray(28).also { SecureRandom().nextBytes(it) }
        val key = key(header, pass)
        val out = DataOutputStream(output)
        out.write(header)
        var index = 0
        fun seal(value: JsonObject) {
            val clear = value.toString().toByteArray()
            try {
                val bytes = frame(key, header, index++, Cipher.ENCRYPT_MODE).doFinal(clear)
                out.writeInt(bytes.size)
                out.write(bytes)
            } finally { clear.fill(0) }
        }
        val count = journal.exportRows(diaryOnly, { size ->
            seal(buildJsonObject {
                put("schema", 2)
                put("count", size)
                put("exportedAt", System.currentTimeMillis())
                put("scope", if (diaryOnly) "diary" else "all")
            })
        }, ::seal)
        out.flush()
        return count
    }

    fun restore(journal: LocalJournal, pass: CharArray, input: InputStream, diaryOnly: Boolean = false): Int {
        val source = DataInputStream(input)
        val header = ByteArray(36).also { source.readFully(it) }
        if (header.take(8) == magic.toList()) return restoreOld(journal, pass, source, header, diaryOnly)
        check(header.take(8) == current.toList())
        val key = key(header, pass)
        var index = 0
        fun read(): JsonObject {
            val size = source.readInt()
            require(size in 17..16777216)
            val bytes = ByteArray(size).also { source.readFully(it) }
            val clear = frame(key, header, index++, Cipher.DECRYPT_MODE).doFinal(bytes)
            return try { Json.parseToJsonElement(clear.decodeToString()).jsonObject } finally { clear.fill(0) }
        }
        val manifest = read()
        require(manifest.field("schema") == "2" && manifest.field("scope") in setOf("diary", "all"))
        val count = manifest.field("count").toInt()
        require(count in 0..1_000_000)
        return journal.restoreStaged { staging ->
            var kept = 0
            repeat(count) {
                val row = verifiedJournal(read(), false)
                if (row.field("kind") == "JRN") {
                    val entry = DiaryEntry(row)
                    entry.view(entry.owner, System.currentTimeMillis())
                } else {
                    check(manifest.field("scope") == "all")
                    if (diaryOnly) return@repeat
                }
                staging.accept(row)
                kept++
            }
            check(source.read() == -1)
            kept
        }
    }

    private fun restoreOld(journal: LocalJournal, pass: CharArray, input: InputStream, header: ByteArray, diaryOnly: Boolean): Int {
        val buffer = ByteArrayOutputStream()
        buffer.write(header)
        val block = ByteArray(8192)
        while (true) {
            val n = input.read(block)
            if (n < 0) break
            require(buffer.size() + n <= MAX)
            buffer.write(block, 0, n)
        }
        val bytes = buffer.toByteArray()
        require(bytes.size >= 52)
        val clear = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(header, pass), GCMParameterSpec(128, header, 24, 12))
            updateAAD(header)
        }.doFinal(bytes, 36, bytes.size - 36)
        val data = try { Json.parseToJsonElement(clear.decodeToString()).jsonObject } finally { clear.fill(0) }
        val records = data.getValue("records").jsonArray
        check(data.field("schema") == "1" && data.field("count").toInt() == records.size)
        val rows = records.map {
            val row = it.jsonObject.getValue("record").jsonObject
            check(journalHash(row.toString()) == it.jsonObject.field("hash"))
            require("diarySchema" !in row)
            verifiedJournal(row, false)
        }.filter { !diaryOnly || it.field("kind") == "JRN" }
        check(rows.map { it.field("id") }.distinct().size == rows.size)
        check(rows.map { it.field("source_tag") }.distinct().size == rows.size)
        journal.merge(rows)
        return rows.size
    }
}
