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

/** One encrypted envelope per diary segment, for both writers and both visibility levels. */
internal class LocalJournal(private val root: File, private val key: SecretKey) {
    companion object {
        private val lock = Any()
    }

    private inline fun <T> mutate(block: () -> T): T =
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withLocalMutation { synchronized(lock) { block() } }

    private fun target(id: UUID) = File(root, "$id.a1")
    private fun aad(id: UUID) = "InfoSET/local/1/${root.name}/$id".toByteArray()

    fun merge(incoming: List<JsonObject>) = mutate {
        val rows = incoming.map { it.withDiaryDefaults() }
        rows.filter { it.field("kind") == "JRN" }.forEach {
            val entry = DiaryEntry(it)
            entry.validateStoredContent()
        }
        val existing = storedIds(Int.MAX_VALUE).associateBy { load(it).field("source_tag") }
        for (row in rows) {
            val id = UUID.fromString(row.field("id"))
            check(existing[row.field("source_tag")]?.let { it == id } != false)
            if (target(id).exists()) check(load(id) == row)
        }
        rows.forEach { accept(it) }
    }

    fun accept(raw: JsonObject) = mutate {
        val row = raw.withDiaryDefaults()
        val id = UUID.fromString(row.field("id"))
        if (!target(id).exists()) {
            if (row.field("kind") == "JRN") DiaryEntry(row)
            save(id, row)
        }
        val stored = load(id)
        check(
            stored == row || (
                row["receipt"] != null && stored["receipt"] == row["receipt"] &&
                    listOf("id", "body", "source_tag", "createdAt", "kind").all { row[it] == stored[it] } &&
                    stored.field("version").toLong() >= row.field("version").toLong()
                )
        )
    }

    private val pending get() = File(root, "legacy.progress")
    private val checkpointId = UUID.nameUUIDFromBytes("legacy-prefix-v1".toByteArray())

    fun checkpoint(manifest: String, count: Int, ids: Set<String>) = mutate {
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
        storedIds(Int.MAX_VALUE).associate { id -> load(id).field("source_tag") to id.toString() }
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
        storedIds(Int.MAX_VALUE).mapNotNull { id ->
            val row = load(id)
            val hidden = row.field("kind") == "JRN"
            if (hidden && "diaryRecycle" in row && DiaryEntry(row).trashed) return@mapNotNull null
            JournalStamp(
                id,
                row.field("kind"),
                row.field("createdAt").toLong(),
                row["receipt"] != null,
                if (hidden) "" else row.field("title"),
                if (hidden) "" else row.field("source_tag"),
                sequence[id.toString()],
                row["digest"]?.jsonPrimitive?.content?.let { it == journalHash(row.field("body")) }
            )
        }.sortedByDescending { it.created }
    }

    fun inspect(id: UUID): String = synchronized(lock) {
        val row = load(id)
        check(row.field("kind") != "JRN")
        val body = row.field("body")
        if ("receipt" in row) check(row.field("digest") == journalHash(body))
        body
    }

    fun finishMigration(manifest: String, count: Int) = mutate {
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
        loadFrom(id, target(id)).withDiaryDefaults()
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

    fun append(request: UUID, prefix: String, body: String): UUID = mutate {
        require(prefix in setOf("JRN", "HOF", "INT") && body.isNotBlank() && body.length <= 80000)
        val id = UUID.nameUUIDFromBytes("local-v1/$request".toByteArray())
        if (target(id).exists()) {
            val existing = load(id)
            check(existing.getValue("kind").jsonPrimitive.content == prefix)
            if (prefix == "JRN") check(existing.field("owner") == "aire" && existing.field("visibility") == "private")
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
                }.withDiaryDefaults()
            )
        }
        id
    }

    // Legacy Vault tools are restricted to the original author's private objects.
    fun aireRecord(id: UUID): JsonObject = load(id).also {
        if (it.field("kind") == "JRN") {
            val entry = DiaryEntry(it)
            check(entry.owner == DiaryOwner.AIRE && entry.privatePage)
        }
    }

    private fun isSharedProjection(existing: JsonObject, full: JsonObject): Boolean {
        // A v58 whole-house restore may precede the diary pack. Only enrich its exact projection.
        if (existing["origin"] != JsonPrimitive("room") || existing.field("version") != "1" ||
            existing["visibility"] != JsonPrimitive("shared") || existing["events"] != JsonArray(emptyList()) ||
            existing["tags"] != JsonArray(emptyList()) || existing["attachments"] != JsonArray(emptyList())) return false
        return listOf("id", "kind", "owner", "visibility", "day", "body", "createdAt", "editedAt").all {
            existing[it] == full[it]
        }
    }

    // Use the device key for staging so even an interrupted restore leaves no plaintext on disk.
    fun restoreStaged(receive: (LocalJournal) -> Int): Int {
        val migrationLease = me.rerere.rikkahub.data.sync.MigrationActivityGate.beginLocalMutation()
        try {
            check(root.isDirectory || root.mkdirs())
            val staging = Files.createTempDirectory(root.toPath(), "incoming-").toFile()
            try {
                val other = LocalJournal(staging, key)
                val count = receive(other)
                synchronized(lock) {
                    val incoming = other.storedIds(Int.MAX_VALUE)
                    check(incoming.size == count)
                    val known = legacyIdentities().toMutableMap()
                    val enrich = hashSetOf<UUID>()
                    incoming.forEach { id ->
                        val row = other.load(id)
                        check(known.put(row.field("source_tag"), id.toString())?.let { it == id.toString() } != false)
                        if (target(id).exists()) {
                            val existing = load(id)
                            if (existing != row) {
                                check(isSharedProjection(existing, row))
                                enrich.add(id)
                            }
                        }
                    }
                    incoming.forEach { id ->
                        val row = other.load(id)
                        if (id in enrich) save(id, row) else accept(row)
                    }
                }
                return count
            } finally {
                staging.deleteRecursively()
            }
        } finally { migrationLease.close() }
    }

    fun exportRows(diaryOnly: Boolean, begin: (Int) -> Unit, emit: (JsonObject) -> Unit): Int =
        exportRowsWithLegacy(diaryOnly, false, { size, _ -> begin(size) }, emit)

    /** Legacy receipts are historical evidence, never executable resume instructions.
     * Snapshot them under the same lock as journal rows. Diary-only packs exclude
     * the all-vault cursor and identity index. */
    internal fun exportRowsWithLegacy(diaryOnly: Boolean, includeLegacy: Boolean, begin: (Int, JsonObject) -> Unit,
        emit: (JsonObject) -> Unit): Int = synchronized(lock) {
        val selected = storedIds(Int.MAX_VALUE).filter { !diaryOnly || load(it).field("kind") == "JRN" }
        val legacy = buildJsonObject {
            if (!diaryOnly && includeLegacy) {
                if (pending.isFile) put("incomplete", loadFrom(checkpointId, pending))
                if (indexFile.isFile) put("index", loadFrom(checkpointId, indexFile))
                val receipt = File(root, "legacy.receipt")
                if (receipt.isFile) {
                    require(receipt.length() <= 8192L) { "Invalid legacy receipt" }
                    put("receipt", receipt.readText())
                }
            }
        }
        begin(selected.size, legacy)
        selected.forEach { emit(load(it)) }
        selected.size
    }

    // Keep names in the timeline. Read attachment bytes only when editing or saving one page.
    fun pages(
        viewer: DiaryOwner, now: Long = System.currentTimeMillis(), hidePrivate: Boolean = false,
    ): List<DiaryPageView> = synchronized(lock) {
        storedIds(Int.MAX_VALUE).mapNotNull { id ->
            val row = load(id)
            if (row.field("kind") != "JRN") return@mapNotNull null
            val entry = DiaryEntry(row)
            if (entry.trashed) return@mapNotNull null
            if (hidePrivate && entry.privatePage) entry.header() else entry.view(viewer, now, metadataOnly = true)
        }.sortedWith(compareByDescending<DiaryPageView> { it.day }.thenBy { it.created }.thenBy { it.id })
    }

    fun access(id: UUID) = DiaryEntry(load(id)).header()

    fun page(id: UUID, viewer: DiaryOwner, now: Long = System.currentTimeMillis()) =
        DiaryEntry(load(id)).view(viewer, now)

    fun importShared(row: JsonObject) = mutate {
        val incoming = DiaryEntry(row)
        check(!incoming.privatePage && !incoming.trashed)
        if (!target(incoming.id).exists()) accept(row)
        val current = DiaryEntry(load(incoming.id))
        check(!current.trashed && !current.privatePage && current.owner == incoming.owner && current.created == incoming.created)
        check(current.edited > incoming.edited || current.row.field("body") == row.field("body"))
    }

    fun writePage(actor: DiaryOwner, visibility: DiaryVisibility, body: String, tags: List<String>, files: List<DiaryFile>,
        id: UUID? = null, version: Long? = null): UUID = mutate {
        if (id == null) {
            val row = newDiary(actor, visibility, body, tags, files)
            accept(row)
            UUID.fromString(row.field("id"))
        } else {
            val current = DiaryEntry(load(id))
            check(current.version == version && current.visibility == visibility)
            save(id, current.edit(actor, body, tags, files, System.currentTimeMillis()))
            id
        }
    }

    fun share(id: UUID, version: Long, actor: DiaryOwner, action: DiaryAction, now: Long = System.currentTimeMillis()) =
        mutate {
            val current = DiaryEntry(load(id))
            if (current.version != version) throw DiaryVersionChanged()
            val next = current.change(actor, action, now)
            save(id, next)
            // Check the stored event and revision before acknowledging a permission change.
            val stored = load(id)
            check(stored == next)
            DiaryEntry(stored).view(actor, now)
        }

    fun deletePage(id: UUID, version: Long, actor: DiaryOwner): DiaryReceipt? = mutate {
        val entry = DiaryEntry(load(id))
        if (!entry.privatePage) return@mutate recyclePage(id, version, actor)
        check(entry.owner == actor && entry.version == version && !entry.imported)
        check(target(id).delete())
        null
    }

    fun recyclePage(
        id: UUID, version: Long, actor: DiaryOwner, restoring: UUID? = null, now: Long = System.currentTimeMillis(),
    ): DiaryReceipt = mutate {
        val entry = DiaryEntry(load(id))
        val record = entry.recycleChange(actor, version, restoring, now)
        if (record != entry.recycle) {
            val next = entry.withReceipt(record)
            check(DiaryEntry(next).recycle == record)
            save(id, next)
            check(load(id) == next)
        }
        record
    }

    /** The precise deletion cycle shown in the confirmation must still be current. */
    fun purgeRecycled(record: DiaryReceipt, actor: DiaryOwner) = mutate {
        val entry = DiaryEntry(load(record.id))
        check(entry.owner == actor && !entry.privatePage && !entry.imported)
        if (!record.trashed || entry.recycle != record) throw DiaryReceiptMismatch()
        // The attachments are stored inside the same encrypted record.
        check(target(record.id).delete())
    }

    fun trash(actor: DiaryOwner): List<DiaryTrashItem> = synchronized(lock) {
        storedIds(Int.MAX_VALUE).mapNotNull { id ->
            val row = load(id)
            if ("diaryRecycle" !in row || row.field("kind") != "JRN") return@mapNotNull null
            val record = DiaryEntry(row).recycle ?: return@mapNotNull null
            if (!record.trashed || record.owner != actor) return@mapNotNull null
            DiaryTrashItem(
                record, if (actor == DiaryOwner.YIN) row.field("body").trim().take(80) else "",
                row.getValue("attachments").jsonArray.size,
            )
        }.sortedWith(compareByDescending<DiaryTrashItem> { it.record.deletedAt }.thenBy { it.record.id })
    }

    fun intentSource(actor: String, id: UUID, handoff: Boolean): JsonObject = synchronized(lock) {
        check(root.name == actor)
        if (!target(id).isFile) throw IntentReviewFailure("NOT_FOUND")
        val row = load(id)
        val kind = if (handoff) "HOF" else "INT"
        if (row.field("kind") != kind || !row.field("source_tag").startsWith("AIRE-$kind-"))
            throw IntentReviewFailure("NOT_FOUND")
        if ("receipt" in row) check(row.field("digest") == journalHash(row.field("body")))
        row
    }

    /** One follow-up per source. Leave the handoff intact even when the new work is already linked. */
    fun followHandoff(actor: String, source: JsonObject, body: String): IntentRecord = mutate {
        val id = UUID.fromString(source.field("id"))
        if (intentSource(actor, id, true) != source || source.handoffArchived())
            throw IntentReviewFailure("STALE_VERSION")
        val request = UUID.nameUUIDFromBytes("private-follow-up/$actor/$id".toByteArray())
        intent(actor, append(request, "INT", body))
    }

    /** Enumerate every handoff independently of metadata search limits. No plaintext is projected. */
    fun handoffs(actor: String, args: JsonObject): JsonObject = mutate {
        check(root.name == actor)
        require(me.rerere.ai.core.validIntentArguments(args))
        val action = args.field("action")
        fun checked(id: UUID): JsonObject {
            val row = load(id)
            check(row.field("kind") == "HOF" && row.field("source_tag").startsWith("AIRE-HOF-"))
            if ("receipt" in row) check(row.field("digest") == journalHash(row.field("body")))
            return row
        }
        fun project(row: JsonObject) = buildJsonObject {
            put("ref", row.field("id"))
            put("kind", "handoff")
            put("version", row.field("version").toLong())
            put("createdAt", row.field("createdAt").toLong())
            put("archived", row.handoffArchived())
            if (row["handoffRevision"] == row["version"]) row["handoffReceipt"]?.let { put("receipt", it) }
        }
        if (action == "handoff_list") {
            val after = args["after"]?.jsonPrimitive?.content?.lowercase().orEmpty()
            val limit = args["limit"]?.jsonPrimitive?.int ?: me.rerere.ai.core.INTENT_PAGE_SIZE
            val all = storedIds(Int.MAX_VALUE).asSequence().mapNotNull { id ->
                if (load(id).field("kind") != "HOF") null else project(checked(id))
            }.filter { "archived" !in args || it["archived"] == args["archived"] }
                .sortedBy { it.field("ref") }.toList()
            val page = all.asSequence().filter { it.field("ref") > after }.take(limit + 1).toList()
            return@mutate buildJsonObject {
                put("items", JsonArray(page.take(limit)))
                put("total", all.size)
                put("hasMore", page.size > limit)
                if (page.size > limit) put("next", page[limit - 1].field("ref"))
            }
        }
        require(action in setOf("handoff_archive", "handoff_restore"))
        val id = UUID.fromString(args.field("ref"))
        val row = checked(id)
        val revision = row.field("version").toLong()
        val wanted = action == "handoff_archive"
        val same = row.handoffArchived() == wanted
        val expected = args.field("version").toLong()
        if (expected != revision && !(same && expected == revision - 1L &&
                row["handoffRevision"] == row["version"] && "handoffReceipt" in row)) {
            return@mutate buildJsonObject { put("ref", args.field("ref")); put("code", "STALE_VERSION") }
        }
        if (same) return@mutate project(row)
        val next = JsonPrimitive(Math.addExact(revision, 1L))
        val changed = JsonObject(row + mapOf(
            "version" to next, "handoffRevision" to next, "handoffArchived" to JsonPrimitive(wanted),
            "handoffReceipt" to JsonPrimitive(UUID.randomUUID().toString()),
        ))
        save(id, changed)
        project(checked(id).also { check(it == changed) })
    }

    private fun intentRow(actor: String, id: UUID): JsonObject {
        check(root.name == actor)
        return checkedIntent(load(id))
    }

    private fun checkedIntent(row: JsonObject): JsonObject {
        check(row.field("kind") == "INT" && row.field("source_tag").startsWith("AIRE-INT-"))
        if ("receipt" in row) check(row.field("digest") == journalHash(row.field("body")))
        return row
    }

    fun intent(actor: String, id: UUID, withBodyKey: Boolean = false) = synchronized(lock) {
        intentRow(actor, id).asIntent(actor, withBodyKey)
    }

    fun intents(actor: String, withBodyKey: Boolean): List<IntentRecord> = synchronized(lock) {
        check(root.name == actor)
        storedIds(Int.MAX_VALUE).mapNotNull { id ->
            val row = load(id)
            if (row.field("kind") != "INT") return@mapNotNull null
            checkedIntent(row).asIntent(actor, withBodyKey)
        }
    }

    fun reserveIntent(actor: String, before: IntentRecord, promotion: IntentPromotion) = mutate {
        val row = intentRow(actor, before.id)
        check(row.asIntent(actor) == before && before.target == null && before.reservation == null)
        val next = JsonObject(row + ("intentReservation" to promotion.encode()))
        save(before.id, next)
        intentRow(actor, before.id).also { check(it == next) }.asIntent(actor)
    }

    fun commitIntent(
        actor: String, before: IntentRecord, plan: JsonObject, target: IntentTaskTarget?,
        operation: String, undo: Boolean = false, duplicateOf: IntentRecord? = null,
    ): IntentRecord = mutate {
        val row = intentRow(actor, before.id)
        check(row.asIntent(actor, before.bodyKey != null) == before)
        if (duplicateOf != null) {
            check(before.id != duplicateOf.id && before.bodyKey != null && before.bodyKey == duplicateOf.bodyKey)
            check(intent(actor, duplicateOf.id, true) == duplicateOf)
        }
        if (!undo && before.target == target && before.plan == plan && before.reservation == null) {
            return@mutate before.copy(bodyKey = null)
        }
        val version = Math.addExact(before.version, 1L)
        val next = buildJsonObject {
            for ((name, value) in row) if (name !in localIntentKeys) put(name, value)
            put("version", version)
            put("intentPlan", plan)
            target?.let { put("intentTask", it.encode(actor)) }
            if (!undo) put("intentPrevious", before.previous(actor, version))
            put("intentReceipt", buildJsonObject {
                put("id", UUID.randomUUID().toString())
                put("version", version)
                put("operation", operation)
            })
        }
        save(before.id, next)
        intentRow(actor, before.id).also { check(it == next) }.asIntent(actor)
    }

    fun remove(id: UUID) = mutate {
        aireRecord(id)
        check(target(id).delete())
    }

    fun ids(limit: Int): List<UUID> = synchronized(lock) {
        storedIds(Int.MAX_VALUE).asSequence().filterNot {
            val row = load(it)
            "diaryRecycle" in row && row.field("kind") == "JRN" && DiaryEntry(row).trashed
        }.take(limit).toList()
    }

    // Backups, migration and identity checks must include pages in the bin.
    fun storedIds(limit: Int): List<UUID> = synchronized(lock) {
        if (!root.exists()) return@synchronized emptyList()
        checkNotNull(root.listFiles()).filter { it.extension == "a1" }
            .sortedByDescending { it.lastModified() }.take(limit).map { UUID.fromString(it.nameWithoutExtension) }
    }

    fun revise(id: UUID, version: String, patch: JsonObject?) = mutate {
        val old = aireRecord(id)
        check("intentReservation" !in old)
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

internal fun JsonObject.handoffArchived(): Boolean = this["kind"] == JsonPrimitive("HOF") &&
    (this["handoffArchived"]?.jsonPrimitive?.booleanOrNull ?: (this["category"] == JsonPrimitive("handoff-archive")))
