package me.rerere.rikkahub.data.sync

import android.content.Context
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import me.rerere.rikkahub.data.db.fts.MESSAGE_FTS_PENDING_TABLE
import java.io.File
import me.rerere.rikkahub.data.db.migrations.migrateMessagesElement
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.vault.forOrdinaryExport
import me.rerere.rikkahub.utils.JsonInstant

internal object SelectiveDatabaseRestore {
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
                rewriteExportColumn(db, "message_node", "messages") { raw ->
                    val messages = JsonInstant.decodeFromString<List<UIMessage>>(raw)
                    JsonInstant.encodeToString(messages.map { it.forOrdinaryExport() })
                }
                rewriteExportColumn(db, "ConversationEntity", "nodes", "nodes <> '[]'") { raw ->
                    val nodes = JsonInstant.parseToJsonElement(raw).jsonArray.map { element ->
                        val fields = element.jsonObject
                        val messages = migrateMessagesElement(fields.getValue("messages"))
                        val node = JsonInstant.decodeFromJsonElement<MessageNode>(JsonObject(fields + ("messages" to messages)))
                        node.copy(messages = node.messages.map { it.forOrdinaryExport() })
                    }
                    JsonInstant.encodeToString(nodes)
                }
            }
            // A fresh compact file also excludes bytes from rows replaced above.
            DatabaseBackup.createSnapshot(db, destination)
        }
    }

    private fun rewriteExportColumn(
        db: SQLiteDatabase, table: String, column: String, predicate: String = "1",
        project: (String) -> String,
    ) {
        db.beginTransaction()
        try {
            var lastRow = 0L
            while (true) {
                val row = db.query(
                    "SELECT rowid, $column FROM $table WHERE rowid > ? AND $predicate ORDER BY rowid LIMIT 1",
                    arrayOf(lastRow),
                ).use { if (it.moveToFirst()) it.getLong(0) to it.getString(1) else null } ?: break
                lastRow = row.first
                val safe = project(row.second)
                if (safe != row.second) db.execSQL("UPDATE $table SET $column = ? WHERE rowid = ?", arrayOf<Any>(safe, lastRow))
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
        open(context, liveDatabase).use { db ->
            db.execSQL("PRAGMA foreign_keys=OFF")
            db.execSQL("ATTACH DATABASE ? AS selected_backup", arrayOf(backupDatabase.absolutePath))
            try {
                validateTables(db, tables + listOf("object_reference_edge", "object_source_state"))
                db.beginTransaction()
                try {
                    tables.asReversed().forEach { table ->
                        db.execSQL("DELETE FROM ${quoted(table)}")
                    }
                    tables.forEach { table ->
                        db.execSQL(
                            "INSERT INTO ${quoted(table)} SELECT * FROM selected_backup.${quoted(table)}"
                        )
                        db.execSQL("DELETE FROM sqlite_sequence WHERE name = ?", arrayOf(table))
                        db.execSQL(
                            """
                            INSERT INTO sqlite_sequence(name, seq)
                            SELECT name, seq FROM selected_backup.sqlite_sequence WHERE name = ?
                            """.trimIndent(),
                            arrayOf(table),
                        )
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

    private fun validateTables(db: SQLiteDatabase, tables: List<String>) {
        tables.distinct().forEach { table ->
            for (schema in listOf("main", "selected_backup")) {
                db.query(
                    "SELECT 1 FROM $schema.sqlite_master WHERE type='table' AND name=?",
                    arrayOf(table),
                ).use { cursor ->
                    require(cursor.moveToFirst()) { "Backup is missing required table: $table" }
                }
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
