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
    private val bound = "ISETD003".toByteArray()
    private const val MAX_FRAME = 16_777_216
    private const val MAX_RECORDS = 1_000_000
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

    /** The portable mover requires a stable actor binding. Existing v1/v2 packs
     * remain readable as legacy disaster recovery, but cannot prove that binding. */
    fun write(journal: LocalJournal, pass: CharArray, output: OutputStream, diaryOnly: Boolean = false,
        actor: String? = null, generation: String? = null, checkpoint: () -> Unit = {}): Int {
        require((actor == null) == (generation == null))
        require(actor == null || runCatching { java.util.UUID.fromString(actor).toString() == actor }.getOrDefault(false))
        require(generation == null || runCatching { java.util.UUID.fromString(generation).toString() == generation }.getOrDefault(false))
        val header = (if (actor == null) current else bound) + ByteArray(28).also { SecureRandom().nextBytes(it) }
        val key = key(header, pass)
        val out = DataOutputStream(output)
        out.write(header)
        var index = 0
        fun seal(value: JsonObject) {
            checkpoint()
            val clear = value.toString().toByteArray()
            try {
                require(clear.size <= MAX_FRAME - 16) { "Journal frame too large" }
                val bytes = frame(key, header, index++, Cipher.ENCRYPT_MODE).doFinal(clear)
                out.writeInt(bytes.size)
                out.write(bytes)
            } finally { clear.fill(0) }
        }
        val count = journal.exportRowsWithLegacy(diaryOnly, actor != null, { size, legacy ->
            require(size in 0..MAX_RECORDS) { "Journal record limit exceeded" }
            seal(buildJsonObject {
                put("schema", if (actor == null) 2 else 3)
                actor?.let { put("actor", it) }
                generation?.let { put("generation", it) }
                if (actor != null && !diaryOnly) put("legacyEvidence", legacy)
                put("count", size)
                put("exportedAt", System.currentTimeMillis())
                put("scope", if (diaryOnly) "diary" else "all")
            })
        }, ::seal)
        out.flush()
        return count
    }

    fun restore(journal: LocalJournal, pass: CharArray, input: InputStream, diaryOnly: Boolean = false,
        expectedActor: String? = null, expectedGeneration: String? = null, requireBound: Boolean = false): Int {
        val source = DataInputStream(input)
        val header = ByteArray(36).also { source.readFully(it) }
        if (header.take(8) == magic.toList()) {
            check(!requireBound && expectedGeneration == null) { "Legacy package has no confirmed actor binding" }
            return restoreOld(journal, pass, source, header, diaryOnly)
        }
        val isBound = header.take(8) == bound.toList()
        check(isBound || header.take(8) == current.toList())
        check(isBound || (!requireBound && expectedGeneration == null)) { "Legacy package has no confirmed actor binding" }
        val key = key(header, pass)
        var index = 0
        fun read(): JsonObject {
            val size = source.readInt()
            require(size in 17..MAX_FRAME)
            val bytes = ByteArray(size).also { source.readFully(it) }
            val clear = frame(key, header, index++, Cipher.DECRYPT_MODE).doFinal(bytes)
            return try { Json.parseToJsonElement(clear.decodeToString()).jsonObject } finally { clear.fill(0) }
        }
        val manifest = read()
        require(manifest.field("schema") == (if (isBound) "3" else "2") &&
            manifest.field("scope") in setOf("diary", "all"))
        if (isBound) {
            // ISETD003 is the migration-only protocol, not a legacy disaster
            // recovery input. Caller must explicitly bind both dimensions.
            require(requireBound && expectedActor != null && expectedGeneration != null) {
                "Portable journal requires an authenticated actor and generation"
            }
            require(manifest.field("actor") == expectedActor) { "Journal belongs to a different actor" }
            val generation = manifest.field("generation")
            require(runCatching { java.util.UUID.fromString(generation).toString() == generation }.getOrDefault(false))
            require(generation == expectedGeneration) { "Journal generation mismatch" }
            if (requireBound && !diaryOnly) require(manifest.field("scope") == "all")
        }
        val count = manifest.field("count").toInt()
        require(count in 0..MAX_RECORDS)
        return journal.restoreStaged { staging ->
            var kept = 0
            repeat(count) {
                val row = verifiedJournal(read(), false)
                if (row.field("kind") == "JRN") {
                    val entry = DiaryEntry(row)
                    entry.validateStoredContent()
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
