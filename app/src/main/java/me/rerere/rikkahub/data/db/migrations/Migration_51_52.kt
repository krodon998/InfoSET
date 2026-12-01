package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_51_52 = object : Migration(51, 52) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS memory_galaxy (
                id TEXT NOT NULL,
                memory_id TEXT NOT NULL,
                name TEXT NOT NULL,
                color_index INTEGER NOT NULL,
                created_by_actor_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(id)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_memory_galaxy_memory_id_updated_at " +
                "ON memory_galaxy(memory_id, updated_at)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS memory_galaxy_membership (
                galaxy_id TEXT NOT NULL,
                atom_id TEXT NOT NULL,
                created_by_actor_id TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                PRIMARY KEY(galaxy_id, atom_id),
                FOREIGN KEY(galaxy_id) REFERENCES memory_galaxy(id) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(atom_id) REFERENCES memory_atom(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_memory_galaxy_membership_atom_id " +
                "ON memory_galaxy_membership(atom_id)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_memory_galaxy_membership_galaxy_id_created_at " +
                "ON memory_galaxy_membership(galaxy_id, created_at)"
        )
    }
}
