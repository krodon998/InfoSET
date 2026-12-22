package me.rerere.rikkahub.data.vault

import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.MGF1ParameterSpec
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.*
import kotlinx.serialization.json.*

internal fun journalHash(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

internal fun JsonObject.field(name: String) = getValue(name).jsonPrimitive.content

internal fun verifiedJournal(row: JsonObject, legacy: Boolean): JsonObject {
    val id = UUID.fromString(row.field("id"))
    check(id.toString() == row.field("id"))
    val tag = row.field("source_tag")
    // The legacy suffix is an opaque label, never a file name or an identifier to parse.
    // Keep its exact spelling for receipts. The old service accepted Unicode and punctuation.
    require(
        row.getValue("source_tag").jsonPrimitive.isString && tag.length in 10..200 &&
            tag == tag.trim() && tag.none { it.isISOControl() } &&
            tag.take(9) in setOf("AIRE-JRN-", "AIRE-HOF-", "AIRE-INT-")
    )
    val kind = tag.substring(5, 8)
    check(row.field("createdAt").toLong() > 0)
    check(row.getValue("category").jsonPrimitive.isString && row.getValue("title").jsonPrimitive.isString)
    val body = row.field("body")
    check(row.getValue("body").jsonPrimitive.isString && body.isNotBlank())
    val digest = journalHash(body)
    if (legacy) {
        check(row.field("digest") == digest)
        require(row.keys.none { it in setOf("diarySchema", "visibility", "owner", "events", "attachments") })
    } else {
        check(row.field("kind") == kind && row.field("version").toLong() > 0)
    }
    return if (!legacy) {
        row
    } else {
        JsonObject(
            // Legacy records have no local task bindings. A payload cannot bind a task on import.
            (row - localIntentKeys - setOf("handoffRevision", "handoffReceipt", "handoffArchived")) + mapOf(
                "kind" to JsonPrimitive(kind),
                "version" to JsonPrimitive(1),
                "receipt" to JsonPrimitive(journalHash(row.toString()))
            )
        )
    }
}

internal class JournalReceiver {
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    fun request(offset: Int, manifest: String) = buildJsonObject {
        put("purpose", "infoset-local-v1")
        put("key", Base64.getUrlEncoder().withoutPadding().encodeToString(pair.public.encoded))
        put("offset", offset)
        put("manifest", manifest)
    }

    fun open(reply: JsonObject): JsonObject {
        fun bytes(field: String) = Base64.getUrlDecoder().decode(reply.field(field))
        val unwrap = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        unwrap.init(
            Cipher.DECRYPT_MODE,
            pair.private,
            OAEPParameterSpec(
                "SHA-256",
                "MGF1",
                MGF1ParameterSpec.SHA256,
                PSource.PSpecified.DEFAULT
            )
        )
        val raw = unwrap.doFinal(bytes("key"))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        try {
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(raw, "AES"), GCMParameterSpec(128, bytes("iv")))
        } finally {
            raw.fill(0)
        }
        cipher.updateAAD("infoset-local-v1".toByteArray())
        val clear = cipher.doFinal(bytes("data"))
        return try {
            Json.parseToJsonElement(clear.decodeToString()).jsonObject
        } finally {
            clear.fill(0)
        }
    }
}

internal suspend fun receiveLegacy(
    journal: LocalJournal,
    manifest: String,
    count: Int,
    fetch: suspend (Int) -> JsonObject,
    progress: suspend (Int) -> Unit
) {
    require(count >= 0 && manifest.matches(Regex("[a-f0-9]{64}")))
    val ids = linkedSetOf<String>()
    val tags = hashSetOf<String>()
    // Only resume prefixes authenticated on this device for this source snapshot.
    val prefix = journal.prefix(manifest, count)
    for ((id, tag) in prefix) {
        check(ids.add(id) && tags.add(tag))
    }
    if (ids.isNotEmpty()) progress(ids.size)
    val prior = journal.legacyIdentities()
    while (ids.size < count) {
        val batch = fetch(ids.size)
        if (batch.field("manifest") != manifest || batch.field("count").toInt() != count ||
            batch.field("offset").toInt() != ids.size
        ) {
            throw MigrationIssue("旧库目录已变化，请重新核对数量")
        }
        val rows = batch.getValue("rows").jsonArray
        if (rows.size != minOf(4, count - ids.size)) throw MigrationIssue("收到的批次不完整")
        for (entry in rows) {
            val row = try {
                verifiedJournal(entry.jsonObject, true)
            } catch (_: Exception) {
                throw MigrationIssue("记录格式或内容摘要校验失败")
            }
            val id = row.field("id")
            val tag = row.field("source_tag")
            if (!ids.add(id) || !tags.add(tag) || prior[tag]?.let { it != id } == true) {
                throw MigrationIssue("编号重复或与本机记录冲突，已保留原件")
            }
            try {
                journal.accept(row)
            } catch (_: IllegalStateException) {
                throw MigrationIssue("本机记录有差异，已停止覆盖")
            }
            progress(ids.size)
        }
        journal.checkpoint(manifest, count, ids)
    }
    check(ids.size == count)
    journal.finishMigration(manifest, count)
}

internal class MigrationIssue(val reason: String) : IllegalStateException()
