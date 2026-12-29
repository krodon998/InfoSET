package me.rerere.rikkahub.data.sync

import android.os.SystemClock
import io.requery.android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.ArrayDeque

internal enum class MigrationMailCopySurface {
    CHAT,
    MEMORY,
    SOURCE,
    READING,
    LIFE,
    PRIVATE_DIARY,
    ACTIVITY,
    CONFIG_AND_FILE_METADATA,
    METADATA_REFERENCE_OR_COUNTER,
    UNKNOWN_SCHEMA,
    DETACHED_FILES,
}
internal enum class MigrationMailCopyLimit {
    // These flags describe how much was actually inspected, never an approval to export.
    UNVERIFIED_LINKAGE,
    UNKNOWN_SCHEMA,
    NEEDLE_LIMIT,
    CELL_TOO_LARGE,
    SCAN_BYTE_OR_TIME_LIMIT,
    BINARY_OR_ENCODED_CONTENT_UNCLASSIFIED,
    JSON_CONTENT_UNCLASSIFIED,
    FILE_INVENTORY_NOT_PROVEN_COMPLETE,
    CROSS_DOMAIN_AUTHORITY_NOT_PROVEN,
    SNAPSHOT_UNVERIFIABLE,
}
internal data class MigrationMailCopyCount(
    val surface: MigrationMailCopySurface,
    val tablesOrFiles: Int,
    val rowsOrFiles: Long,
    val examinedPayloadCells: Long,
    val examinedBytes: Long,
    val exactProtectedCellMatches: Long,
    val containingProtectedTextMatches: Long,
    val protectedReferenceMentions: Long,
    val unclassifiedPayloadCells: Long,
)
internal data class MigrationMailCopyReport(
    val protectedPayloadSignatures: Int,
    val derivedTablesToOmitAndRebuild: Int,
    val inspectedFileCount: Int,
    val surfaces: List<MigrationMailCopyCount>,
    val limits: Set<MigrationMailCopyLimit>,
    /**
     * This tool detects direct copies and typed reference mentions. It deliberately cannot
     * prove the absence of partial snippets, transformed/semantic copies, or arbitrary
     * content-origin associations. It never promotes a raw DB or unclassified payload.
     */
    val ordinaryPayloadAuthorised: Boolean = false,
    val snapshotFailureStage: MigrationMailSnapshotFailureStage? = null,
)

/**
 * Bounded private old-app probe over a detached DB and already-authorised staged file copies.
 * Returns counts/known surface categories only: never titles, paths, content, hashes or IDs.
 * Cells from protected canonical rows are used in memory as exact-match signatures, not
 * disclosed. Limit hits and all opaque/unknown origin data require destination-only
 * transport or explicit coverage/authority resolution by the native logical export.
 */
internal object MigrationMailCopyInventory {
    private const val PREFIX = 24
    private const val MAX_CELL_BYTES = 256 * 1024
    private const val MAX_NEEDLES = 2048
    private const val MAX_NEEDLE_BYTES = 8L * 1024 * 1024
    private const val MAX_SCAN_BYTES = 48L * 1024 * 1024
    private const val MAX_SCAN_MS = 10_000L
    private const val MAX_PAYLOAD_CELLS = 100_000L
    private const val MAX_TABLES = 256
    private const val MAX_COLUMNS = 512
    private const val MAX_FILES = 10_000
    private val identifier = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val digest = { bytes: ByteArray ->
        val hashed = MessageDigest.getInstance("SHA-256").digest(bytes)
        buildString(hashed.size * 2) {
            val hex = "0123456789abcdef"
            hashed.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(hex[value ushr 4]); append(hex[value and 15])
            }
        }
    }

    // Reviewed classifications at 1252 schema 64. Metadata categories are candidates
    // for typed minimal projection, NOT permission to export arbitrary text cells.
    // Unknown tables are always unclassified and the output does not expose their names.
    private val known = buildMap {
        fun add(surface: MigrationMailCopySurface, vararg names: String) = names.forEach { put(it, surface) }
        add(MigrationMailCopySurface.CHAT, "ConversationEntity", "message_node", "conversation_folder", "favorites")
        add(MigrationMailCopySurface.MEMORY, "memory_atom", "memory_file", "memory_galaxy", "memory_galaxy_alias",
            "memory_galaxy_change", "memory_galaxy_proposal", "memory_universe_event", "memory_recall_trace",
            "memory_recall_candidate", "memory_galaxy_membership", "memory_galaxy_lineage", "memory_consolidation")
        add(MigrationMailCopySurface.SOURCE, "source_object_registry", "source_document_version", "source_import_receipt",
            "github_repository_binding", "workspaces")
        add(MigrationMailCopySurface.READING, "reading_item", "reading_series", "reading_group",
            "reading_annotation", "reading_comment", "reading_series_member", "reading_group_membership",
            "reading_progress", "reading_preference")
        add(MigrationMailCopySurface.LIFE, "dynamic_post", "dynamic_post_object", "dynamic_post_interaction",
            "shared_state_event", "life_random_pool", "life_random_pool_member", "life_random_draw",
            "habitat_room_layout", "habitat_room_object", "habitat_room_placement", "habitat_room_object_link",
            "todo_task", "calendar_event", "translation_history", "GenMediaEntity", "media_creation_session",
            "media_creation_node", "media_creation_record")
        add(MigrationMailCopySurface.PRIVATE_DIARY, "diary_segment")
        add(MigrationMailCopySurface.ACTIVITY, "actor_audit_event", "activity_journal", "aire_event_inbox",
            "aire_event_rule", "cross_app_operation", "cross_app_operation_attempt", "cross_app_confirmation",
            "cross_app_operation_result", "home_maintenance_incident", "reminder_schedule")
        add(MigrationMailCopySurface.CONFIG_AND_FILE_METADATA, "managed_files", "actor_capability_grant")
        add(MigrationMailCopySurface.METADATA_REFERENCE_OR_COUNTER, "object_reference_edge", "object_source_state",
            "todo_transition", "usage_record", "scheduler_checkpoint", "scheduler_dependency", "reminder_delivery_event",
            "navigation_origin")
    }
    private val sourceTables = setOf("source_object_registry", "source_document_version", "source_import_receipt")
    private fun derived(name: String) = name in setOf("room_master_table", "android_metadata") ||
        name.startsWith("sqlite_") || name == "message_fts" || name.startsWith("message_fts_")

    private class Counts(val surface: MigrationMailCopySurface) {
        var tables = 0
        var rows = 0L
        var cells = 0L
        var bytes = 0L
        var exact = 0L
        var containing = 0L
        var refs = 0L
        var unclassified = 0L
        fun freeze() = MigrationMailCopyCount(surface, tables, rows, cells, bytes, exact, containing, refs, unclassified)
    }

    private class Needles {
        val hashes = hashSetOf<String>()
        val textPatterns = hashSetOf<String>()
        var sizeBytes = 0L
        fun add(content: ByteArray, flags: MutableSet<MigrationMailCopyLimit>) {
            if (content.isEmpty()) return
            val hash = digest(content)
            if (hash in hashes) return
            if (hashes.size >= MAX_NEEDLES || content.size.toLong() > MAX_NEEDLE_BYTES - sizeBytes) {
                flags += MigrationMailCopyLimit.NEEDLE_LIMIT
                return
            }
            hashes += hash
            sizeBytes += content.size
            strictText(content)?.takeIf { it.length >= PREFIX }?.let(textPatterns::add)
        }
    }

    /** Linear rolling-prefix candidate scan; verifies the full string on a candidate hit,
     * never equates hash or short substring with ownership. Bounds avoid O(mail * DB text). */
    private class Matcher(needles: Collection<String>) {
        private val long = needles.filter { it.length >= PREFIX }.groupBy { prefixHash(it) }
        private val short = needles.filter { it.length < PREFIX && it.isNotEmpty() }.toSet()
        fun hit(text: String): Boolean {
            if (text in short) return true
            if (text.length < PREFIX || long.isEmpty()) return false
            var hash = prefixHash(text)
            for (offset in 0..text.length - PREFIX) {
                if (long[hash]?.any { needle ->
                        needle.length <= text.length - offset && text.regionMatches(offset, needle, 0, needle.length)
                    } == true) return true
                if (offset + PREFIX < text.length) {
                    hash = (hash - text[offset].code.toLong() * FACTOR) * BASE + text[offset + PREFIX].code.toLong()
                }
            }
            return false
        }
        companion object {
            private const val BASE = 31L
            private val FACTOR = (1 until PREFIX).fold(1L) { n, _ -> n * BASE }
            private fun prefixHash(text: String): Long = (0 until PREFIX).fold(0L) { n, i -> n * BASE + text[i].code }
        }
    }

    internal fun inspect(
        db: SQLiteDatabase,
        mailIds: Set<String>,
        protectedSourceIds: Set<String>,
        detachedFiles: List<File>,
        linkageVerified: Boolean,
    ): MigrationMailCopyReport {
        val flags = linkedSetOf(MigrationMailCopyLimit.FILE_INVENTORY_NOT_PROVEN_COMPLETE,
            MigrationMailCopyLimit.CROSS_DOMAIN_AUTHORITY_NOT_PROVEN)
        if (!linkageVerified) flags += MigrationMailCopyLimit.UNVERIFIED_LINKAGE
        val deadline = SystemClock.elapsedRealtime() + MAX_SCAN_MS
        val needles = Needles()
        val references = Matcher((mailIds + protectedSourceIds).take(MAX_NEEDLES))
        if (mailIds.size + protectedSourceIds.size > MAX_NEEDLES) flags += MigrationMailCopyLimit.NEEDLE_LIMIT

        fun collecting() = SystemClock.elapsedRealtime() < deadline && needles.hashes.size < MAX_NEEDLES &&
            needles.sizeBytes < MAX_NEEDLE_BYTES
        fun collect(sql: String, id: String, fields: Int) {
            if (!collecting()) { flags += MigrationMailCopyLimit.NEEDLE_LIMIT; return }
            db.query(sql, arrayOf(id)).use { cursor ->
                while (cursor.moveToNext()) {
                    if (!collecting()) { flags += MigrationMailCopyLimit.NEEDLE_LIMIT; break }
                    for (i in 0 until fields) {
                        if (cursor.isNull(i * 2)) continue
                        val len = cursor.getLong(i * 2)
                        if (len > MAX_CELL_BYTES || cursor.isNull(i * 2 + 1)) {
                            flags += MigrationMailCopyLimit.CELL_TOO_LARGE
                            continue
                        }
                        val bytes = cursor.getBlob(i * 2 + 1)
                        try { needles.add(bytes, flags) } finally { bytes.fill(0) }
                    }
                }
            }
        }
        for (id in mailIds.take(MAX_NEEDLES)) {
            if (!collecting()) { flags += MigrationMailCopyLimit.NEEDLE_LIMIT; break }
            for (field in listOf("body", "title", "summary", "salutation", "signature", "source_ref")) {
                collect("SELECT length(CAST($field AS BLOB)), CASE WHEN length(CAST($field AS BLOB)) <= $MAX_CELL_BYTES " +
                    "THEN CAST($field AS BLOB) END FROM mailbox_letters WHERE id=?", id, 1)
            }
        }
        for (id in protectedSourceIds.take(MAX_NEEDLES)) {
            if (!collecting()) { flags += MigrationMailCopyLimit.NEEDLE_LIMIT; break }
            collect("SELECT length(bytes), CASE WHEN length(bytes) <= $MAX_CELL_BYTES THEN bytes END " +
                "FROM source_document_version WHERE object_id=?", id, 1)
        }
        val content = Matcher(needles.textPatterns)
        val counts = linkedMapOf<MigrationMailCopySurface, Counts>()
        fun count(surface: MigrationMailCopySurface) = counts.getOrPut(surface) { Counts(surface) }
        var examinedBytes = 0L
        var cells = 0L
        var derivedCount = 0
        var inspectedFiles = 0
        fun budget(): Boolean {
            val ok = examinedBytes < MAX_SCAN_BYTES && cells < MAX_PAYLOAD_CELLS && SystemClock.elapsedRealtime() < deadline
            if (!ok) flags += MigrationMailCopyLimit.SCAN_BYTE_OR_TIME_LIMIT
            return ok
        }
        fun inspectCell(value: ByteArray, stats: Counts) {
            cells++
            examinedBytes += value.size
            stats.cells++
            stats.bytes += value.size
            // Every arbitrary payload is still unclassified in terms of authority, even if
            // the direct copy probe does not find a match.
            stats.unclassified++
            if (digest(value) in needles.hashes) stats.exact++
            val text = strictText(value)
            if (text == null) {
                flags += MigrationMailCopyLimit.BINARY_OR_ENCODED_CONTENT_UNCLASSIFIED
                return
            }
            var containing = content.hit(text)
            var ref = references.hit(text)
            val trimmed = text.trimStart()
            if ((!containing || !ref) && (trimmed.startsWith("{") || trimmed.startsWith("["))) {
                if (shallowJson(text)) {
                    try {
                        val queue = ArrayDeque<kotlinx.serialization.json.JsonElement>()
                        queue += Json.parseToJsonElement(text)
                        var visited = 0
                        while (queue.isNotEmpty() && visited++ < 20_000 && SystemClock.elapsedRealtime() < deadline) {
                            when (val element = queue.removeFirst()) {
                                is JsonPrimitive -> if (element.isString) {
                                    if (!containing) containing = content.hit(element.content)
                                    if (!ref) ref = references.hit(element.content)
                                }
                                is JsonArray -> element.forEach { queue += it }
                                is JsonObject -> element.values.forEach { queue += it }
                            }
                            if (containing && ref) break
                        }
                        if (queue.isNotEmpty() && !(containing && ref)) flags += MigrationMailCopyLimit.JSON_CONTENT_UNCLASSIFIED
                    } catch (_: Exception) {
                        flags += MigrationMailCopyLimit.JSON_CONTENT_UNCLASSIFIED
                    }
                } else flags += MigrationMailCopyLimit.JSON_CONTENT_UNCLASSIFIED
            }
            if (containing) stats.containing++
            if (ref) stats.refs++
        }

        val tables = db.query("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name").use { cursor ->
            buildList {
                while (cursor.moveToNext() && size < MAX_TABLES + 1) add(cursor.getString(0))
            }
        }
        if (tables.size > MAX_TABLES) flags += MigrationMailCopyLimit.UNKNOWN_SCHEMA
        tableLoop@ for (table in tables.take(MAX_TABLES)) {
            if (derived(table)) { derivedCount++; continue }
            if (table == "mailbox_letters") continue
            if (!budget()) break
            val surface = known[table] ?: MigrationMailCopySurface.UNKNOWN_SCHEMA.also {
                flags += MigrationMailCopyLimit.UNKNOWN_SCHEMA
            }
            val stats = count(surface)
            stats.tables++
            if (!identifier.matches(table)) {
                flags += MigrationMailCopyLimit.UNKNOWN_SCHEMA
                continue
            }
            val qTable = quote(table)
            val columns = db.query("PRAGMA table_info($qTable)").use { cursor ->
                buildList {
                    while (cursor.moveToNext() && size < MAX_COLUMNS + 1) add(cursor.getString(1))
                }
            }
            if (columns.isEmpty() || columns.size > MAX_COLUMNS || columns.any { !identifier.matches(it) }) {
                flags += MigrationMailCopyLimit.UNKNOWN_SCHEMA
                continue
            }
            val excludeCanonical = table in sourceTables
            if (excludeCanonical && "object_id" !in columns) {
                flags += MigrationMailCopyLimit.UNKNOWN_SCHEMA
                continue
            }
            // Batching at most four capped fields bounds Android CursorWindow row size. Both
            // length and CAST are derived from the actual stored types, not schema claims.
            for ((batchIndex, batch) in columns.chunked(4).withIndex()) {
                if (!budget()) break@tableLoop
                val projection = batch.joinToString(", ") { column ->
                    val q = quote(column)
                    val payload = "typeof($q) IN ('text','blob')"
                    val len = "length(CAST($q AS BLOB))"
                    "CASE WHEN $payload THEN $len ELSE NULL END, CASE WHEN $payload AND $len <= $MAX_CELL_BYTES THEN CAST($q AS BLOB) ELSE NULL END"
                }
                db.query("SELECT " + (if (excludeCanonical) "object_id, " else "") + "$projection FROM $qTable").use { cursor ->
                    val offset = if (excludeCanonical) 1 else 0
                    while (cursor.moveToNext()) {
                        if (!budget()) break
                        if (excludeCanonical && cursor.getString(0) in protectedSourceIds) continue
                        if (batchIndex == 0) stats.rows++
                        for (i in batch.indices) {
                            if (!budget()) break
                            val pos = offset + i * 2
                            if (cursor.isNull(pos)) continue
                            val length = cursor.getLong(pos)
                            if (length > MAX_CELL_BYTES || cursor.isNull(pos + 1)) {
                                flags += MigrationMailCopyLimit.CELL_TOO_LARGE
                                stats.unclassified++
                                continue
                            }
                            if (length > MAX_SCAN_BYTES - examinedBytes) {
                                flags += MigrationMailCopyLimit.SCAN_BYTE_OR_TIME_LIMIT
                                examinedBytes = MAX_SCAN_BYTES
                                stats.unclassified++
                                break
                            }
                            val bytes = cursor.getBlob(pos + 1)
                            try { inspectCell(bytes, stats) } finally { bytes.fill(0) }
                        }
                    }
                }
            }
        }
        val fileStats = if (detachedFiles.isNotEmpty()) count(MigrationMailCopySurface.DETACHED_FILES) else null
        if (detachedFiles.size > MAX_FILES) flags += MigrationMailCopyLimit.FILE_INVENTORY_NOT_PROVEN_COMPLETE
        for (file in detachedFiles.take(MAX_FILES)) {
            if (!budget()) break
            val stats = requireNotNull(fileStats)
            stats.tables++
            stats.rows++
            if (file.length() > MAX_CELL_BYTES || file.length() > MAX_SCAN_BYTES - examinedBytes) {
                flags += MigrationMailCopyLimit.CELL_TOO_LARGE
                stats.unclassified++
                continue
            }
            // File list is independently verified to contain only detached staging copies.
            // No recursive following of untrusted paths or ZIP extraction.
            if (!file.isFile) { flags += MigrationMailCopyLimit.FILE_INVENTORY_NOT_PROVEN_COMPLETE; continue }
            val bytes = file.inputStream().use { stream ->
                val target = ByteArray((file.length().coerceAtMost(MAX_CELL_BYTES.toLong())).toInt())
                var filled = 0
                while (filled < target.size) {
                    val n = stream.read(target, filled, target.size - filled)
                    if (n < 0) break
                    filled += n
                }
                if (filled != target.size || stream.read() != -1) {
                    target.fill(0)
                    null
                } else target
            }
            if (bytes == null) {
                flags += MigrationMailCopyLimit.FILE_INVENTORY_NOT_PROVEN_COMPLETE
                stats.unclassified++
            } else {
                try { inspectCell(bytes, stats); inspectedFiles++ } finally { bytes.fill(0) }
            }
        }
        return MigrationMailCopyReport(needles.hashes.size, derivedCount, inspectedFiles,
            counts.values.map { it.freeze() }, flags)
    }

    private fun quote(name: String) = "\"$name\""

    private fun strictText(bytes: ByteArray): String? {
        // NUL is a binary indicator even though it is valid UTF-8.
        if (bytes.any { it == 0.toByte() }) return null
        return runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
    }

    /** Bound nesting before kotlinx JSON parser; malformed/opaque encoding is not evidence. */
    private fun shallowJson(text: String): Boolean {
        var depth = 0
        var quoted = false
        var escaped = false
        for (c in text) {
            when {
                escaped -> escaped = false
                quoted && c == '\\' -> escaped = true
                c == '"' -> quoted = !quoted
                !quoted && (c == '{' || c == '[') -> if (++depth > 64) return false
                !quoted && (c == '}' || c == ']') -> if (--depth < 0) return false
            }
        }
        return !quoted && !escaped && depth == 0
    }
}
