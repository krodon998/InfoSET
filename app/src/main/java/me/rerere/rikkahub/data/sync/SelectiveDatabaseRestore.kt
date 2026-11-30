package me.rerere.rikkahub.data.sync

import android.content.Context
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import me.rerere.rikkahub.data.db.fts.MESSAGE_FTS_PENDING_TABLE
import java.io.File

internal object SelectiveDatabaseRestore {
    private val appTables = InfoSetBackupApp.entries.flatMap(InfoSetBackupApp::tables).distinct()
    private val privateRuntimeTables = listOf(
        "managed_files",
        "favorites",
        "actor_capability_grant",
        "actor_audit_event",
        "navigation_origin",
        "scheduler_checkpoint",
        "message_fts_rowid",
        "message_fts",
    )

    fun pruneForExport(
        context: Context,
        databaseFile: File,
        selectedAppIds: List<String>,
    ) {
        val selectedApps = InfoSetBackupApp.requireKnown(selectedAppIds)
        val selectedTables = selectedApps.flatMap(InfoSetBackupApp::tables).toSet()
        open(context, databaseFile).use { db ->
            db.execSQL("PRAGMA foreign_keys=OFF")
            db.beginTransaction()
            try {
                (appTables - selectedTables).asReversed().forEach { table ->
                    db.execSQL("DELETE FROM ${quoted(table)}")
                }
                privateRuntimeTables.forEach { table ->
                    db.execSQL("DELETE FROM ${quoted(table)}")
                }
                db.execSQL("DROP TABLE IF EXISTS $MESSAGE_FTS_PENDING_TABLE")
                val appIds = selectedApps.map(InfoSetBackupApp::appId)
                db.execSQL(
                    "DELETE FROM object_reference_edge WHERE owner_app_id NOT IN (${placeholders(appIds.size)})",
                    appIds.toTypedArray(),
                )
                db.execSQL(
                    """
                    DELETE FROM object_source_state
                    WHERE NOT EXISTS (
                        SELECT 1 FROM object_reference_edge edge
                        WHERE edge.source_app_id = object_source_state.source_app_id
                          AND edge.source_object_type = object_source_state.source_object_type
                          AND edge.source_object_id = object_source_state.source_object_id
                    )
                    """.trimIndent()
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
                db.execSQL("PRAGMA foreign_keys=ON")
            }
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
