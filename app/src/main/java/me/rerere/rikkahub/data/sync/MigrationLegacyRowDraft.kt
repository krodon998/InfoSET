package me.rerere.rikkahub.data.sync

import android.content.Context
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.model.SshWorkspaceSettings
import me.rerere.rikkahub.utils.JsonInstant
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files

/**
 * Old-side extraction experiment only. No SQLite file, INSERT statements, old
 * DB schema or this draft decoder belongs in permanent native-home recovery.
 * All groups are opaque to the converter. The destination still needs the
 * agreed native record contract before an ACTIVATABLE export can exist.
 */
internal object MigrationLegacyRowDraft {
    const val FORMAT = "OLD-ROW-DRAFT-1"
    private const val PAGE_ROWS = 64
    private const val MAX_CELL = 64 * 1024 * 1024
    private const val PAGE_ESTIMATED_BYTES = 48L * 1024 * 1024

    internal data class Page(val table: String, val columns: List<String>, val first: Long?,
        val last: Long?, val count: Int)

    private fun quoted(name: String): String {
        require(name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) { "Unknown draft column identifier" }
        return "\"$name\""
    }

    /** Each page has bounded row count/estimated payload. Rowid is evidence,
     * not a new house identity; stable product IDs remain unchanged in cells. */
    private fun pages(db: SQLiteDatabase, table: String, checkpoint: () -> Unit): List<Page> {
        val qTable = quoted(table)
        val columns = db.query("PRAGMA table_info($qTable)").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(1)) }
        }
        require(columns.isNotEmpty() && columns.distinct().size == columns.size)
        columns.forEach { quoted(it) }
        val estimate = columns.joinToString(" + ") { "COALESCE(length(CAST(${quoted(it)} AS BLOB)),0)+16" }
        val pages = mutableListOf<Page>()
        var first: Long? = null
        var last: Long? = null
        var count = 0
        var bytes = 0L
        fun flush() {
            pages += Page(table, columns, first, last, count)
            first = null; last = null; count = 0; bytes = 0
            require(pages.size <= MigrationMailSealCodec.MAX_GROUPS)
        }
        db.query("SELECT rowid, ($estimate) FROM $qTable ORDER BY rowid").use { cursor ->
            while (cursor.moveToNext()) {
                checkpoint()
                val rowid = cursor.getLong(0)
                val size = cursor.getLong(1)
                require(size >= 0 && size < MigrationMailSealCodec.MAX_GROUP_BYTES / 2) { "Oversized old row" }
                if (count > 0 && (count >= PAGE_ROWS || bytes + size > PAGE_ESTIMATED_BYTES)) flush()
                if (first == null) first = rowid
                last = rowid
                count++
                bytes += size
            }
        }
        if (count != 0 || pages.isEmpty()) flush()  // Preserve empty table catalog too.
        return pages
    }

    /** No plaintext draft file is materialized. Only a trusted paired caller
     * can use these closures with the authenticated ciphertext writer. */
    internal fun <T> withGroups(context: Context, snapshot: File, generation: String,
        checkpoint: () -> Unit = {}, use: (List<(DataOutputStream) -> Unit>, Map<String, Long>) -> T): T {
        val uuid = java.util.UUID.fromString(generation)
        require(uuid.toString() == generation)
        val canonical = snapshot.canonicalFile
        require(canonical.toPath().startsWith(context.cacheDir.canonicalFile.toPath()) &&
            canonical.isFile && !Files.isSymbolicLink(snapshot.toPath()))
        require(listOf("-wal", "-shm", "-journal").none { File(canonical.path + it).exists() })
        val before = MigrationMailSealCodec.fileDigest(canonical)
        val config = SQLiteConfiguration.configure(context,
            SQLiteDatabaseConfiguration(canonical.absolutePath, SQLiteDatabase.OPEN_READONLY))
        return SQLiteDatabase.openDatabase(config, null) { error("Detached draft snapshot unreadable") }.use { db ->
            val schema = db.query("PRAGMA user_version").use { check(it.moveToFirst()); it.getInt(0) }
            check(schema == MigrationMailSeal.SOURCE_SCHEMA) { "Unknown old schema" }
            val actual = db.query("SELECT name FROM sqlite_master WHERE type='table'").use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            val expected = MigrationPreparationCollector.expectedTables
            check(actual.containsAll(expected) && (actual - expected - MigrationPreparationCollector.derivedTables).isEmpty()) {
                "Migration row catalog changed; explicit review needed"
            }
            val plan = expected.sorted().flatMap { table -> pages(db, table, checkpoint) }
            require(plan.size in 1..MigrationMailSealCodec.MAX_GROUPS)
            val counts = plan.groupBy { it.table }.mapValues { (_, pages) -> pages.sumOf { it.count.toLong() } }
            val groups = plan.map { page ->
                val emit: (DataOutputStream) -> Unit = { out ->
                    checkpoint()
                    writePage(db, out, page, schema, generation, checkpoint)
                }
                emit
            }
            use(groups, counts).also {
                check(MigrationMailSealCodec.fileDigest(canonical) == before) { "Detached draft snapshot changed" }
            }
        }
    }

    private fun writePage(db: SQLiteDatabase, out: DataOutputStream, page: Page,
        schema: Int, generation: String, checkpoint: () -> Unit) {
        out.writeUTF(FORMAT)
        out.writeUTF(generation)
        out.writeInt(schema)
        out.writeUTF(page.table)
        out.writeUTF(if (page.table in historicalOnlyTables) "HISTORICAL_NO_REPLAY" else "SOURCE_FACT_NOT_ACTIVATABLE")
        out.writeInt(page.columns.size)
        page.columns.forEach(out::writeUTF)
        out.writeInt(page.count)
        if (page.count == 0) return
        // SQLite text is read as exact stored bytes, including embedded NUL and
        // non-ASCII, not converted through a potentially lossy Java String.
        val fields = page.columns.joinToString(",") { column ->
            val c = quoted(column)
            "typeof($c),CASE WHEN typeof($c)='text' THEN CAST($c AS BLOB) ELSE $c END"
        }
        val sql = "SELECT rowid,$fields FROM ${quoted(page.table)} WHERE rowid>=? AND rowid<=? ORDER BY rowid"
        var count = 0
        db.query(sql, arrayOf(requireNotEmpty(page.first), requireNotEmpty(page.last))).use { cursor ->
            while (cursor.moveToNext()) {
                checkpoint()
                out.writeLong(cursor.getLong(0))
                for (index in page.columns.indices) {
                    val type = cursor.getString(index * 2 + 1)
                    val cell = index * 2 + 2
                    // The device-encrypted SSH settings are not portable input.
                    // Keep explicit non-secret connection intent, never the old
                    // encrypted password/key/passphrase or active host trust.
                    if (page.table == "workspaces" && page.columns[index] == "ssh_config" && type != "null") {
                        require(type == "text") { "Unexpected SSH source storage class" }
                        val bytes = cursor.getBlob(cell)
                        try {
                            val projected = sshConnectionFacts(bytes.decodeToString()).toByteArray(Charsets.UTF_8)
                            try {
                                out.writeByte(5) // explicitly projected, never a byte-for-byte source cell
                                out.writeInt(projected.size); out.write(projected)
                            } finally { projected.fill(0) }
                        } finally { bytes.fill(0) }
                        continue
                    }
                    when (type) {
                        "null" -> out.writeByte(0)
                        "integer" -> { out.writeByte(1); out.writeLong(cursor.getLong(cell)) }
                        "real" -> { out.writeByte(2); out.writeLong(java.lang.Double.doubleToRawLongBits(cursor.getDouble(cell))) }
                        "text", "blob" -> {
                            val bytes = cursor.getBlob(cell)
                            try {
                                require(bytes.size <= MAX_CELL) { "Oversized old cell" }
                                out.writeByte(if (type == "text") 3 else 4)
                                out.writeInt(bytes.size)
                                out.write(bytes)
                            } finally { bytes.fill(0) }
                        }
                        else -> error("Unknown SQLite storage class")
                    }
                }
                count++
            }
        }
        check(count == page.count)
    }

    private val historicalOnlyTables = setOf("actor_capability_grant", "actor_audit_event",
        "cross_app_operation", "cross_app_operation_attempt", "cross_app_confirmation", "cross_app_operation_result",
        "scheduler_checkpoint", "scheduler_dependency", "reminder_schedule", "reminder_delivery_event",
        "usage_record", "memory_galaxy_proposal", "memory_consolidation")

    private fun sshConnectionFacts(raw: String): String {
        val source = JsonInstant.parseToJsonElement(raw).jsonObject
        val recognised = setOf("host", "port", "username", "authType", "hostKey",
            "encryptedPassword", "encryptedPrivateKey", "encryptedPassphrase")
        require(source.keys.all { it in recognised || it == "remoteDir" || it == "jumpHost" }) {
            "Unrecognised SSH connection fields"
        }
        val jump = source["jumpHost"]
        require(jump == null || jump == JsonNull || jump.jsonObject.keys.all { it in recognised }) {
            "Unrecognised SSH jump connection fields"
        }
        val value = JsonInstant.decodeFromString<SshWorkspaceSettings>(raw)
        return buildJsonObject {
            put("host", value.host); put("port", value.port); put("username", value.username)
            put("authType", value.authType.name); put("remoteDir", value.remoteDir)
            put("oldHostKeyRecorded", value.hostKey != null); put("activation", "REAUTH_REQUIRED")
            value.jumpHost?.let { jump ->
                put("jumpHost", buildJsonObject {
                    put("host", jump.host); put("port", jump.port); put("username", jump.username)
                    put("authType", jump.authType.name); put("oldHostKeyRecorded", jump.hostKey != null)
                    put("activation", "REAUTH_REQUIRED")
                })
            }
        }.toString()
    }

    private fun requireNotEmpty(value: Long?): Long = requireNotNull(value)

    /** Deliberately not called from preparation UI. Only a verified receiver
     * may accept this experiment; it has no native activation semantics. */
    internal fun sealDraft(context: Context, snapshot: File, out: File,
        recipient: VerifiedMigrationMailRecipient, generation: String,
        attachments: List<MigrationLegacyFileDraft.CapturedFile> = emptyList(),
        checkpoint: () -> Unit = {}): MigrationMailSealCodec.Receipt {
        val cache = context.cacheDir.canonicalFile.toPath()
        require(!out.exists() && out.parentFile?.isDirectory == true &&
            out.canonicalFile.toPath().startsWith(cache) && !Files.isSymbolicLink(out.toPath()))
        require(attachments.all { file ->
            file.sourceRoot in MigrationLegacyFileDraft.oldAttachmentRoots &&
                file.staged.canonicalFile.toPath().startsWith(cache) && !Files.isSymbolicLink(file.staged.toPath()) &&
                file.relativePath.isNotBlank() && '\\' !in file.relativePath &&
                file.relativePath.split('/').none { it.isBlank() || it == "." || it == ".." } &&
                file.bytes >= 0 && file.sha256.matches(Regex("[a-f0-9]{64}"))
        })
        return try {
            // One-use challenge covers the entire draft. No second envelope can
            // replay the same pairing or reuse an origin signing key implicitly.
            MigrationLegacyFileDraft.verifyStaging(attachments)
            withGroups(context, snapshot, generation, checkpoint) { groups, _ ->
                val binding = recipient.claim(context)
                MigrationMailSealCodec.write(out, binding, recipient.key, recipient.originSigning,
                    groups + MigrationLegacyFileDraft.groups(attachments, generation, checkpoint))
                    .also { recipient.checkTrusted(context) }
            }.also { MigrationLegacyFileDraft.verifyStaging(attachments) }
        } catch (failure: Throwable) {
            out.delete()
            throw failure
        }
    }
}
