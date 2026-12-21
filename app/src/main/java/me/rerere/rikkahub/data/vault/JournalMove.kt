package me.rerere.rikkahub.data.vault

import kotlinx.serialization.json.*
import java.security.MessageDigest
import java.security.KeyPairGenerator
import java.security.spec.MGF1ParameterSpec
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.*

internal fun journalHash(s: String): String =
    MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

internal fun JsonObject.field(name: String) = getValue(name).jsonPrimitive.content

internal fun verifiedJournal(row: JsonObject, legacy: Boolean): JsonObject {
    val id = UUID.fromString(row.field("id"))
    check(id.toString() == row.field("id"))
    val tag = row.field("source_tag")
    require(tag.matches(Regex("AIRE-(JRN|HOF|INT)-[a-zA-Z0-9_.:-]{1,200}")))
    val kind = tag.substring(5, 8)
    check(row.field("createdAt").toLong() > 0)
    check(row.getValue("category").jsonPrimitive.isString && row.getValue("title").jsonPrimitive.isString)
    val body = row.field("body")
    check(row.getValue("body").jsonPrimitive.isString && body.isNotBlank())
    val digest = journalHash(body)
    if (legacy) check(row.field("digest") == digest)
    else check(row.field("kind") == kind && row.field("version").toLong() > 0)
    return if (!legacy) row else JsonObject(row + mapOf(
        "kind" to JsonPrimitive(kind), "version" to JsonPrimitive(1),
        "receipt" to JsonPrimitive(journalHash(row.toString()))
    ))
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
        unwrap.init(Cipher.DECRYPT_MODE, pair.private, OAEPParameterSpec("SHA-256", "MGF1",
            MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT))
        val raw = unwrap.doFinal(bytes("key"))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        try {
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(raw, "AES"), GCMParameterSpec(128, bytes("iv")))
        } finally { raw.fill(0) }
        cipher.updateAAD("infoset-local-v1".toByteArray())
        val clear = cipher.doFinal(bytes("data"))
        return try { Json.parseToJsonElement(clear.decodeToString()).jsonObject } finally { clear.fill(0) }
    }
}

internal suspend fun receiveLegacy(
    journal: LocalJournal, manifest: String, count: Int,
    fetch: suspend (Int) -> JsonObject, progress: suspend (Int) -> Unit
) {
    val ids = hashSetOf<String>()
    val tags = hashSetOf<String>()
    require(count >= 0 && manifest.matches(Regex("[a-f0-9]{64}")))
    while (ids.size < count) {
        val batch = fetch(ids.size)
        check(batch.field("manifest") == manifest && batch.field("count").toInt() == count &&
            batch.field("offset").toInt() == ids.size)
        val rows = batch.getValue("rows").jsonArray
        check(rows.size == minOf(4, count - ids.size))
        for (entry in rows) {
            val row = verifiedJournal(entry.jsonObject, true)
            check(ids.add(row.field("id")) && tags.add(row.field("source_tag")))
            journal.accept(row)
            progress(ids.size)
        }
    }
    check(ids.size == count)
    journal.finishMigration(manifest, count)
}
