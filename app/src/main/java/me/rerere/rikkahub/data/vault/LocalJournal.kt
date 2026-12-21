package me.rerere.rikkahub.data.vault

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.json.*

/** One authenticated envelope per object. Always called on IO, never indexed by Room. */
internal class LocalJournal(private val root: File, private val key: SecretKey) {
    companion object {
        private val lock = Any()
    }

    private fun target(id: UUID) = File(root, "$id.a1")
    private fun aad(id: UUID) = "InfoSET/local/1/${root.name}/$id".toByteArray()

    private fun save(id: UUID, record: JsonObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad(id))
        val clear = record.toString().toByteArray()
        val sealedBytes = try { cipher.doFinal(clear) } finally { clear.fill(0) }
        check(cipher.iv.size == 12)
        check(root.isDirectory || root.mkdirs())
        val temp = File.createTempFile("pending", ".tmp", root)
        try {
            FileOutputStream(temp).use {
                it.write(cipher.iv)
                it.write(sealedBytes)
                it.fd.sync()
            }
            Files.move(temp.toPath(), target(id).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    fun load(id: UUID): JsonObject = synchronized(lock) {
        val file = target(id)
        check(file.length() in 29L..1048576L)
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(aad(id))
        val clear = cipher.doFinal(bytes, 12, bytes.size - 12)
        try {
            Json.parseToJsonElement(clear.decodeToString()).jsonObject.also {
                check(it.getValue("id").jsonPrimitive.content == id.toString())
            }
        } catch (_: Exception) {
            error("Invalid private record")
        } finally {
            clear.fill(0)
        }
    }

    fun append(request: UUID, prefix: String, body: String): UUID = synchronized(lock) {
        require(prefix in setOf("JRN", "HOF", "INT") && body.isNotBlank() && body.length <= 80000)
        val id = UUID.nameUUIDFromBytes("local-v1/$request".toByteArray())
        if (target(id).exists()) {
            check(load(id).getValue("kind").jsonPrimitive.content == prefix)
        } else {
            save(id, buildJsonObject {
                put("id", id.toString())
                put("kind", prefix)
                put("source_tag", "AIRE-$prefix-$id")
                put("createdAt", System.currentTimeMillis())
                put("version", 1)
                put("title", "")
                put("category", prefix)
                put("body", body)
            })
        }
        id
    }

    fun remove(id: UUID) = synchronized(lock) {
        load(id)
        check(target(id).delete())
    }

    fun ids(limit: Int): List<UUID> = synchronized(lock) {
        if (!root.exists()) return@synchronized emptyList()
        checkNotNull(root.listFiles()).filter { it.extension == "a1" }
            .sortedByDescending { it.lastModified() }.take(limit).map { UUID.fromString(it.nameWithoutExtension) }
    }

    fun revise(id: UUID, version: String, patch: JsonObject?) = synchronized(lock) {
        val old = load(id)
        check(old.getValue("version").jsonPrimitive.content == version)
        val previous = JsonObject(old.filterKeys { it == "title" || it == "category" })
        val edits = patch ?: old.getValue("previous").jsonObject
        require(edits.keys.all { it in setOf("title", "category", "clear_title") })
        val next = old.toMutableMap()
        for (field in listOf("title", "category")) {
            edits[field]?.let {
                require(it.jsonPrimitive.isString && it.jsonPrimitive.content.length <= 200)
                next[field] = it
            }
        }
        if (edits["clear_title"] == JsonPrimitive(true)) next["title"] = JsonPrimitive("")
        next["previous"] = previous
        next["version"] = JsonPrimitive(version.toLong() + 1)
        save(id, JsonObject(next))
    }
}
