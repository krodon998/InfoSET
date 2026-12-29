package me.rerere.rikkahub.data.sync

import android.content.Context
import android.database.Cursor
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import me.rerere.rikkahub.data.db.fts.MESSAGE_FTS_PENDING_TABLE
import me.rerere.rikkahub.data.db.migrations.migrateMessagesElement
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.repository.decodeMessageNodePayload
import me.rerere.rikkahub.data.repository.encodeMessageNodePayload
import me.rerere.rikkahub.data.vault.forOrdinaryExport
import me.rerere.rikkahub.utils.JsonInstant
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest

internal object SelectiveDatabaseRestore {
    private val LEGACY_MISSING_MEMORY_TABLES =
        setOf(
            "memory_galaxy_alias",
            "memory_galaxy_lineage",
            "memory_galaxy_change",
            "memory_galaxy_proposal",
        )

    // Copy only the selected, known tables into an empty schema. Historical FTS,
    // diagnostic tables and free pages from the source never enter the archive.
    fun exportSelectedApps(context: Context, source: File, destination: File, selectedAppIds: List<String>) {
        val working = File(destination.parentFile, "selected-working.db")
        val room = AppDatabaseFactory.create(context, working.absolutePath)
        try {
            room.openHelper.writableDatabase
        } finally {
            room.close()
        }
        merge(context, working, source, selectedAppIds)
        open(context, working).use { db ->
            if (InfoSetBackupApp.CHAT.appId in selectedAppIds) {
                projectChatForExport(db)
            }
            // A fresh compact file also excludes bytes from rows replaced above.
            DatabaseBackup.createSnapshot(db, destination)
        }
    }

    /** Sanitize the detached full backup as well; retain canonical non-chat tables and
     * let Room recreate the derived message index when the restored database opens. */
    fun exportWholeDatabase(context: Context, source: File, destination: File): Int {
        return open(context, source).use { db ->
            val version = db.query("PRAGMA user_version").use { cursor ->
                check(cursor.moveToFirst())
                cursor.getInt(0)
            }
            projectChatForExport(db)
            db.execSQL("DROP TABLE IF EXISTS message_fts")
            db.execSQL("DROP TABLE IF EXISTS message_fts_rowid")
            db.execSQL("DROP TABLE IF EXISTS $MESSAGE_FTS_PENDING_TABLE")
            DatabaseBackup.createSnapshot(db, destination)
            version
        }
    }

    fun snapshotSchemaVersion(context: Context, source: File): Int =
        open(context, source).use { db ->
            db.query("PRAGMA user_version").use { cursor ->
                check(cursor.moveToFirst())
                cursor.getInt(0)
            }
        }

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean =
        db.query("PRAGMA table_info(${quoted(table)})").use { cursor ->
            val index = cursor.getColumnIndexOrThrow("name")
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(index).equals(column, ignoreCase = true)) {
                    found = true
                    break
                }
            }
            found
        }

    private fun projectChatForExport(db: SQLiteDatabase) {
        if (hasColumn(db, "message_node", "messages")) {
            rewriteExportColumn(db, "message_node", "messages") { raw ->
                val payload = decodeMessageNodePayload(raw)
                val messages = payload.messages.map { it.forOrdinaryExport() }
                if (raw.firstOrNull { !it.isWhitespace() } == '[') {
                    JsonInstant.encodeToString(messages)
                } else {
                    encodeMessageNodePayload(messages, payload.reactions)
                }
            }
        }
        if (hasColumn(db, "ConversationEntity", "nodes")) {
            rewriteExportColumn(db, "ConversationEntity", "nodes", "nodes <> '[]'") { raw ->
                val nodes = JsonInstant.parseToJsonElement(raw).jsonArray.map { element ->
                    val fields = element.jsonObject
                    val messages = migrateMessagesElement(fields.getValue("messages"))
                    val node = JsonInstant.decodeFromJsonElement<MessageNode>(
                        JsonObject(fields + ("messages" to messages))
                    )
                    node.copy(messages = node.messages.map { it.forOrdinaryExport() })
                }
                JsonInstant.encodeToString(nodes)
            }
        }
    }

    /** Fingerprint the selected logical rows, excluding SQLite headers, page layout,
     * derived FTS and sequence counters. Both sides use the same framed encoding. */
    fun fingerprint(context: Context, file: File, appId: String): BackupContentFingerprint {
        val app = InfoSetBackupApp.requireKnown(listOf(appId)).single()
        val tables = (app.tables + listOf("object_reference_edge", "object_source_state")).distinct().sorted()
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        val sink = object : OutputStream() {
            override fun write(value: Int) {
                digest.update(value.toByte())
                bytes++
            }
            override fun write(buffer: ByteArray, offset: Int, length: Int) {
                digest.update(buffer, offset, length)
                bytes += length
            }
        }
        val config = SQLiteConfiguration.configure(
            context,
            SQLiteDatabaseConfiguration(file.absolutePath, SQLiteDatabase.OPEN_READONLY)
        )
        SQLiteDatabase.openDatabase(config, null) { error("Invalid selected app database") }.use { db ->
            DataOutputStream(sink).use { out ->
                fun writeBytes(value: ByteArray) {
                    out.writeInt(value.size)
                    out.write(value)
                }
                fun writeText(value: String) = writeBytes(value.toByteArray(Charsets.UTF_8))
                writeText("infoset-app-content-v1")
                writeText(app.appId)
                out.writeInt(tables.size)
                for (table in tables) {
                    writeText(table)
                    val columns = db.query("SELECT * FROM ${quoted(table)} LIMIT 0").use {
                        it.columnNames.sorted()
                    }
                    require(columns.isNotEmpty())
                    out.writeInt(columns.size)
                    columns.forEach(::writeText)
                    val selected = columns.joinToString(",") { quoted(it) }
                    val order = columns.joinToString(",") {
                        "typeof(${quoted(it)}), ${quoted(it)} COLLATE BINARY"
                    }
                    db.query("SELECT $selected FROM ${quoted(table)} ORDER BY $order").use { cursor ->
                        while (cursor.moveToNext()) {
                            out.writeByte(1)
                            for (index in columns.indices) {
                                val type = cursor.getType(index)
                                out.writeByte(type)
                                when (type) {
                                    Cursor.FIELD_TYPE_NULL -> Unit
                                    Cursor.FIELD_TYPE_INTEGER -> out.writeLong(cursor.getLong(index))
                                    Cursor.FIELD_TYPE_FLOAT -> out.writeLong(cursor.getDouble(index).toBits())
                                    Cursor.FIELD_TYPE_STRING -> writeText(cursor.getString(index))
                                    Cursor.FIELD_TYPE_BLOB -> writeBytes(cursor.getBlob(index))
                                    else -> error("Unsupported SQLite value type")
                                }
                            }
                        }
                        out.writeByte(0)
                    }
                }
            }
        }
        return BackupContentFingerprint(app.appId, bytes, digest.digest().joinToString("") { "%02x".format(it) })
    }

    private fun rewriteExportColumn(
        db: SQLiteDatabase,
        table: String,
        column: String,
        predicate: String = "1",
        project: (String) -> String,
    ) {
        db.beginTransaction()
        try {
            // Start without a lower bound: old SQLite archives may contain zero or
            // negative rowids. Keyset paging avoids O(n) individual queries while
            // keeping the memory bound to a small batch (or one large message).
            var lastRow: Long? = null
            while (true) {
                val previous = lastRow
                val rows = db.query(
                    "SELECT rowid, $column FROM $table WHERE " +
                        (if (previous == null) "" else "rowid > ? AND ") +
                        "($predicate) ORDER BY rowid LIMIT 64",
                    if (previous == null) emptyArray<Any>() else arrayOf<Any>(previous),
                ).use { cursor ->
                    buildList<Pair<Long, String>> {
                        var chars = 0L
                        while (cursor.moveToNext()) {
                            val raw = cursor.getString(1)
                            add(cursor.getLong(0) to raw)
                            chars += raw.length
                            if (chars >= 1_048_576L) break
                        }
                    }
                }
                if (rows.isEmpty()) break
                for ((row, raw) in rows) {
                    val safe = project(raw)
                    if (safe != raw) db.execSQL("UPDATE $table SET $column = ? WHERE rowid = ?", arrayOf<Any>(safe, row))
                }
                lastRow = rows.last().first
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun merge(
        context: Context,
        liveDatabase: File,
        backupDatabase: File,
        selectedAppIds: List<String>,
    ) {
        require(liveDatabase.isFile) { "Live database is missing" }
        require(backupDatabase.isFile) { "Selected backup database is missing" }
        val selectedApps = InfoSetBackupApp.requireKnown(selectedAppIds)
        require(selectedApps.isNotEmpty()) { "Select at least one app to restore" }
        val tables = selectedApps.flatMap(InfoSetBackupApp::tables).distinct()
        val snapshotVersion = snapshotSchemaVersion(context, backupDatabase)
        val missingLegacyMemoryTables =
            if (InfoSetBackupApp.MEMORY in selectedApps && snapshotVersion < 53) {
                LEGACY_MISSING_MEMORY_TABLES
            } else {
                emptySet()
            }
        val copyTables = tables.filterNot(missingLegacyMemoryTables::contains)
        open(context, liveDatabase).use { db ->
            db.execSQL("PRAGMA foreign_keys=OFF")
            db.execSQL("ATTACH DATABASE ? AS selected_backup", arrayOf(backupDatabase.absolutePath))
            try {
                validateMainTables(db, tables + listOf("object_reference_edge", "object_source_state"))
                validateBackupTables(db, copyTables + listOf("object_reference_edge", "object_source_state"))
                db.beginTransaction()
                try {
                    tables.asReversed().forEach { table ->
                        db.execSQL("DELETE FROM ${quoted(table)}")
                    }
                    copyTables.forEach { table ->
                        copyCompatibleColumns(db, table)
                        db.execSQL("DELETE FROM sqlite_sequence WHERE name = ?", arrayOf(table))
                        db.execSQL(
                            """
                            INSERT INTO sqlite_sequence(name, seq)
                            SELECT name, seq FROM selected_backup.sqlite_sequence WHERE name = ?
                            """.trimIndent(),
                            arrayOf(table),
                        )
                    }
                    if (InfoSetBackupApp.MEMORY in selectedApps && snapshotVersion < 53) {
                        backfillLegacyMemoryV53(db)
                    }
                    if (InfoSetBackupApp.CHAT in selectedApps) {
                        // The next open must derive the index from the restored nodes.
                        db.execSQL("DROP TABLE IF EXISTS $MESSAGE_FTS_PENDING_TABLE")
                    }
                    val appIds = selectedApps.map(InfoSetBackupApp::appId)
                    db.execSQL(
                        "DELETE FROM object_reference_edge WHERE owner_app_id IN (${placeholders(appIds.size)})",
                        appIds.toTypedArray(),
                    )
                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO object_reference_edge
                        SELECT * FROM selected_backup.object_reference_edge
                        WHERE owner_app_id IN (${placeholders(appIds.size)})
                        """.trimIndent(),
                        appIds.toTypedArray(),
                    )
                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO object_source_state
                        SELECT state.* FROM selected_backup.object_source_state state
                        WHERE EXISTS (
                            SELECT 1 FROM selected_backup.object_reference_edge edge
                            WHERE edge.owner_app_id IN (${placeholders(appIds.size)})
                              AND edge.source_app_id = state.source_app_id
                              AND edge.source_object_type = state.source_object_type
                              AND edge.source_object_id = state.source_object_id
                        )
                        """.trimIndent(),
                        appIds.toTypedArray(),
                    )
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } finally {
                db.execSQL("DETACH DATABASE selected_backup")
                db.execSQL("PRAGMA foreign_keys=ON")
            }
        }
    }

    private fun copyCompatibleColumns(db: SQLiteDatabase, table: String) {
        val liveColumns = tableColumns(db, "main", table)
        val backupColumns = tableColumns(db, "selected_backup", table).toSet()
        val shared = liveColumns.filter(backupColumns::contains)
        require(shared.isNotEmpty()) { "No compatible columns for restore table: $table" }
        val projection = shared.joinToString(",") { quoted(it) }
        db.execSQL(
            "INSERT INTO ${quoted(table)} ($projection) " +
                "SELECT $projection FROM selected_backup.${quoted(table)}"
        )
    }

    private fun tableColumns(db: SQLiteDatabase, schema: String, table: String): List<String> {
        require(schema == "main" || schema == "selected_backup")
        return db.query("PRAGMA $schema.table_info(${quoted(table)})").use { cursor ->
            val name = cursor.getColumnIndexOrThrow("name")
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(name))
            }
        }
    }

    private fun backfillLegacyMemoryV53(db: SQLiteDatabase) {
        db.execSQL("UPDATE memory_galaxy SET origin='MANUAL' WHERE created_by_actor_id='user:self'")
        db.execSQL(
            "UPDATE memory_galaxy SET origin='LEGACY_TOOL' " +
                "WHERE created_by_actor_id NOT IN ('user:self','infoset:memory-universe')"
        )
        legacySeed(db, "关于隐", "about_yin")
        legacySeed(db, "关于 Aire", "about_aire")
        legacySeed(db, "我们", "us")
        legacySeed(db, "其他人事物", "others")
        legacySeed(db, "长期板块", "long_arcs")
        legacySeed(db, "当前关注", "current_focus")
        db.execSQL("UPDATE memory_galaxy SET status='REVIEW' WHERE seed_key IS NULL")
        db.execSQL("UPDATE memory_galaxy_membership SET updated_at=created_at")
        db.execSQL(
            "UPDATE memory_galaxy_membership SET origin='MANUAL', locked=1 " +
                "WHERE added_by_actor_id='user:self'"
        )
        db.execSQL(
            """UPDATE memory_galaxy_membership SET role='ANCHOR' WHERE rowid IN (
                SELECT (SELECT m2.rowid FROM memory_galaxy_membership m2
                    JOIN memory_galaxy g2 ON g2.id=m2.galaxy_id
                    WHERE m2.atom_id=a.atom_id AND g2.seed_key IS NOT NULL
                    ORDER BY CASE g2.seed_key
                        WHEN 'about_yin' THEN 0 WHEN 'about_aire' THEN 1 WHEN 'us' THEN 2
                        WHEN 'others' THEN 3 WHEN 'long_arcs' THEN 4 ELSE 5 END,
                        g2.created_at,g2.id LIMIT 1)
                FROM (SELECT DISTINCT m.atom_id FROM memory_galaxy_membership m
                    JOIN memory_galaxy g ON g.id=m.galaxy_id WHERE g.seed_key IS NOT NULL) a
            )""".trimIndent()
        )
    }

    private fun legacySeed(db: SQLiteDatabase, name: String, seedKey: String) {
        db.execSQL(
            """UPDATE memory_galaxy SET seed_key=?, origin='SEED', status='ACTIVE', lock_level='CONFIRM'
               WHERE name=? AND id=(SELECT g2.id FROM memory_galaxy g2
               WHERE g2.memory_id=memory_galaxy.memory_id AND g2.name=?
               ORDER BY g2.created_at,g2.id LIMIT 1)""".trimIndent(),
            arrayOf(seedKey, name, name),
        )
    }

    private fun validateMainTables(db: SQLiteDatabase, tables: List<String>) {
        tables.distinct().forEach { table ->
            db.query(
                "SELECT 1 FROM main.sqlite_master WHERE type='table' AND name=?",
                arrayOf(table),
            ).use { cursor ->
                require(cursor.moveToFirst()) { "Live database is missing required table: $table" }
            }
        }
    }

    private fun validateBackupTables(db: SQLiteDatabase, tables: List<String>) {
        tables.distinct().forEach { table ->
            db.query(
                "SELECT 1 FROM selected_backup.sqlite_master WHERE type='table' AND name=?",
                arrayOf(table),
            ).use { cursor ->
                require(cursor.moveToFirst()) { "Backup is missing required table: $table" }
            }
        }
    }

    private fun open(context: Context, file: File): SQLiteDatabase {
        val configuration = SQLiteConfiguration.configure(
            context,
            SQLiteDatabaseConfiguration(file.absolutePath, SQLiteDatabase.OPEN_READWRITE),
        )
        return SQLiteDatabase.openDatabase(configuration, null) {
            error("Database is corrupt: ${file.name}")
        }
    }

    private fun placeholders(size: Int): String {
        require(size > 0)
        return List(size) { "?" }.joinToString(",")
    }

    private fun quoted(identifier: String): String {
        require(identifier.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) { "Invalid SQL identifier" }
        return "`$identifier`"
    }
}
