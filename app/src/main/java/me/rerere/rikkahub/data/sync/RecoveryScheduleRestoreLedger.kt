package me.rerere.rikkahub.data.sync

import android.content.Context
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import java.io.File

/**
 * Keeps final occurrence outcomes from the live installation when a whole-database restore replaces it.
 * This is what makes importing the same older backup idempotent across separate app restarts.
 */
internal object RecoveryScheduleRestoreLedger {
    fun mergeFinalOutcomes(
        context: Context,
        restoredDatabase: File,
        previousDatabase: File,
    ) {
        if (!restoredDatabase.isFile || !previousDatabase.isFile) return
        open(context, restoredDatabase).use { db ->
            db.execSQL("ATTACH DATABASE ? AS previous_live", arrayOf(previousDatabase.absolutePath))
            try {
                if (!hasTable(db, "previous_live", "scheduler_checkpoint")) return
                db.beginTransaction()
                try {
                    db.execSQL(
                        """
                        INSERT OR REPLACE INTO scheduler_checkpoint
                        SELECT * FROM previous_live.scheduler_checkpoint
                        WHERE status IN ('DELIVERED','MISSED','PUBLISHED')
                        """.trimIndent()
                    )
                    if (hasTable(db, "previous_live", "reminder_delivery_event")) {
                        db.execSQL(
                            """
                            INSERT OR REPLACE INTO reminder_delivery_event
                            SELECT * FROM previous_live.reminder_delivery_event
                            """.trimIndent()
                        )
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } finally {
                db.execSQL("DETACH DATABASE previous_live")
            }
        }
    }

    private fun hasTable(db: SQLiteDatabase, schema: String, table: String): Boolean =
        db.query(
            "SELECT 1 FROM $schema.sqlite_master WHERE type='table' AND name=?",
            arrayOf(table),
        ).use { it.moveToFirst() }

    private fun open(context: Context, file: File): SQLiteDatabase {
        val configuration = SQLiteConfiguration.configure(
            context,
            SQLiteDatabaseConfiguration(file.absolutePath, SQLiteDatabase.OPEN_READWRITE),
        )
        return SQLiteDatabase.openDatabase(configuration, null) {
            error("Database is corrupt: ${file.name}")
        }
    }
}
