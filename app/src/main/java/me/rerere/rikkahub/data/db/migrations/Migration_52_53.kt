package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_52_53 =
    object : Migration(52, 53) {
        override fun migrate(db: SupportSQLiteDatabase) {
            listOf(
                    "seed_key TEXT",
                    "origin TEXT NOT NULL DEFAULT 'MANUAL'",
                    "status TEXT NOT NULL DEFAULT 'ACTIVE'",
                    "redirect_to_id TEXT",
                    "archived_at INTEGER",
                    "lock_level TEXT NOT NULL DEFAULT 'OPEN'",
                    "locked_by_actor_id TEXT",
                    "locked_at INTEGER",
                    "manual_hold_until INTEGER",
                    "form_hint TEXT",
                    "revision INTEGER NOT NULL DEFAULT 0",
                )
                .forEach { db.execSQL("ALTER TABLE memory_galaxy ADD COLUMN $it") }
            db.execSQL(
                "UPDATE memory_galaxy SET origin='MANUAL' WHERE created_by_actor_id='user:self'"
            )
            db.execSQL(
                "UPDATE memory_galaxy SET origin='LEGACY_TOOL' " +
                    "WHERE created_by_actor_id NOT IN ('user:self','infoset:memory-universe')"
            )
            seed(db, "关于隐", "about_yin")
            seed(db, "关于 Aire", "about_aire")
            seed(db, "我们", "us")
            seed(db, "其他人事物", "others")
            seed(db, "长期板块", "long_arcs")
            seed(db, "当前关注", "current_focus")
            db.execSQL("UPDATE memory_galaxy SET status='REVIEW' WHERE seed_key IS NULL")

            listOf(
                    "role TEXT NOT NULL DEFAULT 'MEMBER'",
                    "origin TEXT NOT NULL DEFAULT 'LEGACY'",
                    "locked INTEGER NOT NULL DEFAULT 0",
                    "confidence REAL",
                    "updated_at INTEGER NOT NULL DEFAULT 0",
                )
                .forEach { db.execSQL("ALTER TABLE memory_galaxy_membership ADD COLUMN $it") }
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
                            g2.created_at, g2.id LIMIT 1)
                    FROM (SELECT DISTINCT m.atom_id FROM memory_galaxy_membership m
                        JOIN memory_galaxy g ON g.id=m.galaxy_id WHERE g.seed_key IS NOT NULL) a
                )"""
                    .trimIndent()
            )

            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `memory_galaxy_alias` " +
                    "(`memory_id` TEXT NOT NULL, `galaxy_id` TEXT NOT NULL, " +
                    "`alias` TEXT NOT NULL, `alias_key` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                    "`created_at` INTEGER NOT NULL, PRIMARY KEY(`galaxy_id`, `alias_key`))"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `memory_galaxy_lineage` " +
                    "(`memory_id` TEXT NOT NULL, `parent_id` TEXT NOT NULL, " +
                    "`child_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `change_id` TEXT NOT NULL, " +
                    "`created_at` INTEGER NOT NULL, PRIMARY KEY(`parent_id`, `child_id`, `change_id`))"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `memory_galaxy_change` " +
                    "(`id` TEXT NOT NULL, `memory_id` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                    "`actor_kind` TEXT NOT NULL, `actor_id` TEXT NOT NULL, `reason` TEXT, " +
                    "`basis_json` TEXT, `before_json` TEXT NOT NULL, `after_json` TEXT NOT NULL, " +
                    "`galaxy_ids_json` TEXT NOT NULL, `affected_atom_count` INTEGER NOT NULL, " +
                    "`proposal_id` TEXT, `undo_of_change_id` TEXT, `undone_by_change_id` TEXT, " +
                    "`created_at` INTEGER NOT NULL, PRIMARY KEY(`id`))"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `memory_galaxy_proposal` " +
                    "(`id` TEXT NOT NULL, `memory_id` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                    "`status` TEXT NOT NULL, `fingerprint` TEXT NOT NULL, `payload_json` TEXT NOT NULL, " +
                    "`basis_json` TEXT NOT NULL, `score` REAL NOT NULL, `runs_observed` INTEGER NOT NULL, " +
                    "`first_seen_at` INTEGER NOT NULL, `last_seen_at` INTEGER NOT NULL, `expires_at` INTEGER, " +
                    "`decided_at` INTEGER, `decided_by_actor_id` TEXT, `decision_note` TEXT, " +
                    "`applied_change_id` TEXT, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `memory_universe_event` " +
                    "(`id` TEXT NOT NULL, `memory_id` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                    "`subject_kind` TEXT NOT NULL, `subject_id` TEXT NOT NULL, " +
                    "`related_ids_json` TEXT NOT NULL, `occurred_at` INTEGER NOT NULL, " +
                    "`source_kind` TEXT NOT NULL, `source_id` TEXT NOT NULL, `intensity` REAL NOT NULL, " +
                    "`payload_json` TEXT NOT NULL, `seen_at` INTEGER, `created_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`))"
            )

            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memory_galaxy_memory_id_status` " +
                    "ON `memory_galaxy` (`memory_id`, `status`)"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_memory_galaxy_memory_id_seed_key` " +
                    "ON `memory_galaxy` (`memory_id`, `seed_key`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memory_galaxy_membership_atom_id_role` " +
                    "ON `memory_galaxy_membership` (`atom_id`, `role`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memory_galaxy_alias_memory_id_alias_key` " +
                    "ON `memory_galaxy_alias` (`memory_id`, `alias_key`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memory_galaxy_lineage_child_id` " +
                    "ON `memory_galaxy_lineage` (`child_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memory_galaxy_lineage_parent_id` " +
                    "ON `memory_galaxy_lineage` (`parent_id`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memory_galaxy_change_memory_id_created_at` " +
                    "ON `memory_galaxy_change` (`memory_id`, `created_at`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memory_galaxy_change_undo_of_change_id` " +
                    "ON `memory_galaxy_change` (`undo_of_change_id`)"
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_memory_galaxy_proposal_memory_id_kind_fingerprint` " +
                    "ON `memory_galaxy_proposal` (`memory_id`, `kind`, `fingerprint`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memory_galaxy_proposal_memory_id_status` " +
                    "ON `memory_galaxy_proposal` (`memory_id`, `status`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memory_universe_event_memory_id_occurred_at` " +
                    "ON `memory_universe_event` (`memory_id`, `occurred_at`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_memory_universe_event_subject_id` " +
                    "ON `memory_universe_event` (`subject_id`)"
            )
            db.execSQL("ALTER TABLE memory_recall_candidate ADD COLUMN state_at_selection TEXT")
            db.execSQL("ALTER TABLE memory_recall_candidate ADD COLUMN relation_score REAL")
        }

        private fun seed(
            db: SupportSQLiteDatabase,
            name: String,
            seedKey: String,
        ) {
            db.execSQL(
                """UPDATE memory_galaxy SET seed_key=?, origin='SEED', status='ACTIVE', lock_level='CONFIRM'
                   WHERE name=? AND id=(SELECT g2.id FROM memory_galaxy g2
                   WHERE g2.memory_id=memory_galaxy.memory_id AND g2.name=?
                   ORDER BY g2.created_at,g2.id LIMIT 1)"""
                    .trimIndent(),
                arrayOf(seedKey, name, name),
            )
        }
    }
