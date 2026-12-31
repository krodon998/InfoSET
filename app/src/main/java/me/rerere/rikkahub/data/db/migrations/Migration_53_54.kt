package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_53_54 =
    object : Migration(53, 54) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS source_object_registry (
                    object_id TEXT NOT NULL,
                    source_binding_id TEXT NOT NULL,
                    source_repo TEXT NOT NULL,
                    current_path TEXT NOT NULL,
                    previous_paths_json TEXT NOT NULL,
                    identity_kind TEXT NOT NULL,
                    source_kind TEXT NOT NULL,
                    target_kind TEXT NOT NULL,
                    git_commit TEXT NOT NULL,
                    blob_sha TEXT NOT NULL,
                    content_sha256 TEXT NOT NULL,
                    document_version INTEGER NOT NULL,
                    import_revision INTEGER NOT NULL,
                    target_ref TEXT,
                    last_seen_commit TEXT NOT NULL,
                    state TEXT NOT NULL,
                    conflict_state TEXT,
                    enrichment_state TEXT NOT NULL,
                    enrichment_error TEXT,
                    updated_at INTEGER NOT NULL,
                    PRIMARY KEY(object_id)
                )""".trimIndent()
            )
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS source_document_version (
                    object_id TEXT NOT NULL,
                    document_version INTEGER NOT NULL,
                    source_binding_id TEXT NOT NULL,
                    source_repo TEXT NOT NULL,
                    source_path TEXT NOT NULL,
                    git_commit TEXT NOT NULL,
                    blob_sha TEXT NOT NULL,
                    content_sha256 TEXT NOT NULL,
                    source_kind TEXT NOT NULL,
                    target_kind TEXT NOT NULL,
                    bytes BLOB NOT NULL,
                    byte_count INTEGER NOT NULL,
                    created_at INTEGER NOT NULL,
                    PRIMARY KEY(object_id, document_version)
                )""".trimIndent()
            )
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS source_import_receipt (
                    id TEXT NOT NULL,
                    object_id TEXT NOT NULL,
                    imported_version INTEGER NOT NULL,
                    prior_registry_json TEXT,
                    created_at INTEGER NOT NULL,
                    rolled_back_at INTEGER,
                    PRIMARY KEY(id)
                )""".trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_source_object_registry_source_binding_id_current_path " +
                    "ON source_object_registry(source_binding_id, current_path)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_source_object_registry_source_binding_id_state " +
                    "ON source_object_registry(source_binding_id, state)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_source_object_registry_content_sha256 " +
                    "ON source_object_registry(content_sha256)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_source_document_version_content_sha256 " +
                    "ON source_document_version(content_sha256)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_source_document_version_source_binding_id_source_path " +
                    "ON source_document_version(source_binding_id, source_path)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_source_import_receipt_object_id_created_at " +
                    "ON source_import_receipt(object_id, created_at)"
            )
        }
    }
