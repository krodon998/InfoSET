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

    fun merge(rows: List<JsonObject>) = synchronized(lock) {
        val existing = ids(Int.MAX_VALUE).associateBy { load(it).field("source_tag") }
        for (row in rows) {
            val id = UUID.fromString(row.field("id"))
            check(existing[row.field("source_tag")]?.let { it == id } != false)
            if (target(id).exists()) check(load(id) == row)
        }
        rows.forEach { accept(it) }
    }

    fun accept(row: JsonObject) = synchronized(lock) {
        val id = UUID.fromString(row.field("id"))
        if (!target(id).exists()) save(id, row)
        val stored = load(id)
        check(
            stored == row || (
                row["receipt"] != null && stored["receipt"] == row["receipt"] &&
                    listOf("id", "body", "source_tag", "createdAt", "kind").all { row[it] == stored[it] } &&
                    stored.field("version").toLong() > row.field("version").toLong()
                )
        )
    }

    private val pending get() = File(root, "legacy.progress")
    private val checkpointId = UUID.nameUUIDFromBytes("legacy-prefix-v1".toByteArray())

    fun checkpoint(manifest: String, count: Int, ids: Set<String>) = synchronized(lock) {
        save(
            checkpointId,
            buildJsonObject {
                put("id", checkpointId.toString())
                put("manifest", manifest)
                put("count", count)
                put("prefix", buildJsonArray { ids.forEach { add(it) } })
            },
            pending
        )
    }

    fun prefix(manifest: String, count: Int): List<Pair<String, String>> = synchronized(lock) {
        if (!pending.isFile) return@synchronized emptyList()
        try {
            val data = loadFrom(checkpointId, pending)
            if (data.field("manifest") != manifest || data.field("count").toInt() != count) {
                return@synchronized emptyList()
            }
            val entries = data.getValue("prefix").jsonArray
            check(entries.size <= count)
            entries.map {
                val id = it.jsonPrimitive.content
                val row = load(UUID.fromString(id))
                check(row["receipt"] != null && row.field("digest") == journalHash(row.field("body")))
                id to row.field("source_tag")
            }
        } catch (_: Exception) {
            // A missing object or unreadable cursor means full revalidation, never a skipped row.
            emptyList()
        }
    }

    fun legacyIdentities(): Map<String, String> = synchronized(lock) {
        ids(Int.MAX_VALUE).associate { id -> load(id).field("source_tag") to id.toString() }
    }

    private val indexFile get() = File(root, "legacy.index")

    // This is a UI projection only. The imported rows stay inside this actor's encrypted journal.
    fun stamps(): List<JournalStamp> = synchronized(lock) {
        val sequence = listOf(pending, indexFile).firstNotNullOfOrNull { file ->
            if (!file.exists()) {
                null
            } else {
                runCatching {
                    loadFrom(checkpointId, file).getValue("prefix").jsonArray
                        .mapIndexed { i, value -> value.jsonPrimitive.content to i + 1 }.toMap()
                }.getOrNull()
            }
        }.orEmpty()
        ids(Int.MAX_VALUE).map { id ->
            val row = load(id)
            JournalStamp(
                id,
                row.field("kind"),
                row.field("createdAt").toLong(),
                row["receipt"] != null,
                row.field("title"),
                row.field("source_tag"),
                sequence[id.toString()],
                row["digest"]?.jsonPrimitive?.content?.let { it == journalHash(row.field("body")) }
            )
        }.sortedByDescending { it.created }
    }

    fun inspect(id: UUID): String = synchronized(lock) {
        val row = load(id)
        val body = row.field("body")
        if ("receipt" in row) check(row.field("digest") == journalHash(body))
        body
    }

    fun finishMigration(manifest: String, count: Int) = synchronized(lock) {
        check(root.isDirectory || root.mkdirs())
        File(root, "legacy.receipt").writeText("$manifest/$count")
        if (count > 0 && pending.exists()) {
            Files.move(
                pending.toPath(),
                indexFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        }
        Unit
    }

    fun status(): String = synchronized(lock) {
        val files = root.listFiles()?.filter { it.extension == "a1" }.orEmpty()
        val last = files.maxOfOrNull { it.lastModified() }?.let {
            " · " + java.text.DateFormat.getDateTimeInstance(3, 3).format(java.util.Date(it))
        }.orEmpty()
        "本机 · ${files.size} 条$last" + if (File(root, "legacy.receipt").exists()) " · 已迁入" else ""
    }

    private fun save(id: UUID, record: JsonObject, file: File = target(id)) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(if (file == pending || file == indexFile) "InfoSET/resume/1/${root.name}".toByteArray() else aad(id))
        val clear = record.toString().toByteArray()
        val sealedBytes = try {
            cipher.doFinal(clear)
        } finally {
            clear.fill(0)
        }
        check(cipher.iv.size == 12 && sealedBytes.size <= 16777204)
        check(root.isDirectory || root.mkdirs())
        val temp = File.createTempFile("pending", ".tmp", root)
        try {
            FileOutputStream(temp).use {
                it.write(cipher.iv)
                it.write(sealedBytes)
                it.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    fun load(id: UUID): JsonObject = synchronized(lock) {
        loadFrom(id, target(id))
    }

    private fun loadFrom(id: UUID, file: File): JsonObject {
        check(file.length() in 29L..16777216L)
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(if (file == pending || file == indexFile) "InfoSET/resume/1/${root.name}".toByteArray() else aad(id))
        val clear = cipher.doFinal(bytes, 12, bytes.size - 12)
        return try {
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
            save(
                id,
                buildJsonObject {
                    put("id", id.toString())
                    put("kind", prefix)
                    put("source_tag", "AIRE-$prefix-$id")
                    put("createdAt", System.currentTimeMillis())
                    put("version", 1)
                    put("title", "")
                    put("category", prefix)
                    put("body", body)
                }
            )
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

internal data class JournalStamp(
    val id: UUID,
    val kind: String,
    val created: Long,
    val imported: Boolean,
    val title: String,
    val tag: String,
    val position: Int?,
    val matches: Boolean?,
) {
    val label: String get() = when (kind) {
        "INT" -> "意图"
        "HOF" -> "交接"
        else -> "日记"
    }
    val day: String get() = java.time.Instant.ofEpochMilli(created).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
}
