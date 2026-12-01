package me.rerere.rikkahub.data.db

import androidx.sqlite.db.SupportSQLiteDatabase

/** Recall history stores both the candidate text and the assembled prompt. Redact both atomically. */
internal fun installMemoryRecallPrivacy(db: SupportSQLiteDatabase) {
    val eraseTrace = "UPDATE memory_recall_trace SET query = '', injected_content = '', injected_tokens = 0"
    val eraseCandidate = "UPDATE memory_recall_candidate SET statement = '', source_summary = NULL, " +
        "filtered_reason = 'SOURCE_DELETED', injected = 0, token_cost = 0"
    val missingAtom = "NOT EXISTS (SELECT 1 FROM memory_atom a WHERE a.id = memory_recall_candidate.atom_id " +
        "AND a.state != 'TOMBSTONED')"
    val eraseForAtom = """
        $eraseTrace WHERE id IN (SELECT trace_id FROM memory_recall_candidate WHERE atom_id = OLD.id AND injected = 1);
        $eraseCandidate WHERE atom_id = OLD.id;
    """.trimIndent()
    db.beginTransaction()
    try {
        db.execSQL("""
            CREATE TRIGGER IF NOT EXISTS memory_clear_tombstoned_recall AFTER UPDATE OF state ON memory_atom
            WHEN NEW.state = 'TOMBSTONED' AND OLD.state != NEW.state BEGIN $eraseForAtom END
        """.trimIndent())
        db.execSQL("""
            CREATE TRIGGER IF NOT EXISTS memory_clear_deleted_recall AFTER DELETE ON memory_atom
            BEGIN $eraseForAtom END
        """.trimIndent())
        // A recall selected before a concurrent deletion may be committed after the deletion.
        db.execSQL("""
            CREATE TRIGGER IF NOT EXISTS memory_clear_stale_candidate AFTER INSERT ON memory_recall_candidate
            WHEN NOT EXISTS (SELECT 1 FROM memory_atom WHERE id = NEW.atom_id AND state != 'TOMBSTONED')
            BEGIN
                $eraseTrace WHERE id = NEW.trace_id AND NEW.injected = 1;
                $eraseCandidate WHERE trace_id = NEW.trace_id AND atom_id = NEW.atom_id;
            END
        """.trimIndent())
        // Older databases and restored archives can contain snapshots written before the triggers existed.
        db.execSQL("$eraseTrace WHERE (query != '' OR injected_content != '' OR injected_tokens != 0) " +
            "AND id IN (SELECT trace_id FROM memory_recall_candidate WHERE injected = 1 AND $missingAtom)")
        db.execSQL("$eraseCandidate WHERE (statement != '' OR source_summary IS NOT NULL OR injected != 0 " +
            "OR token_cost != 0 OR filtered_reason IS NOT 'SOURCE_DELETED') AND $missingAtom")
        db.setTransactionSuccessful()
    } finally {
        db.endTransaction()
    }
}
