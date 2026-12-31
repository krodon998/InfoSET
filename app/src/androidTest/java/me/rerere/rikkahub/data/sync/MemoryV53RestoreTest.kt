package me.rerere.rikkahub.data.sync

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.APP_DATABASE_VERSION
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class MemoryV53RestoreTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun d17_wholeV52DatabaseOpensAndMigratesToV53() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "whole-v52-" + UUID.randomUUID()
        try {
            helper.createDatabase(name, 52).use { db ->
                db.execSQL(
                    """INSERT INTO memory_atom(id,memory_id,statement,created_at,updated_at)
                       VALUES ('legacy','m','Legacy atom',1,1)"""
                )
            }
            val room = AppDatabaseFactory.create(context, name)
            try {
                // Schema has evolved past v53; the invariant under test is that a v52
                // database migrates to the CURRENT schema with legacy rows preserved.
                assertEquals(APP_DATABASE_VERSION, room.openHelper.writableDatabase.version)
                assertEquals("Legacy atom", room.memoryAtomDao().getAtom("legacy")?.statement)
            } finally {
                room.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun d17_selectiveV52MemoryRestoreLeavesNewUniverseTablesEmpty() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backupName = "selected-v52-" + UUID.randomUUID()
        val liveName = "selected-live-v53-" + UUID.randomUUID()
        try {
            helper.createDatabase(backupName, 52).use { db ->
                db.execSQL(
                    """INSERT INTO memory_atom(id,memory_id,statement,created_at,updated_at)
                       VALUES ('legacy','m','Legacy selective atom',1,1)"""
                )
                db.execSQL(
                    """INSERT INTO memory_galaxy(
                        id,memory_id,name,created_by_actor_id,created_at,updated_at
                    ) VALUES ('seed','m','关于隐','infoset:memory-universe',1,1)"""
                )
                db.execSQL(
                    """INSERT INTO memory_galaxy(
                        id,memory_id,name,created_by_actor_id,created_at,updated_at
                    ) VALUES ('review','m','旧主题','assistant:old',2,2)"""
                )
                db.execSQL(
                    """INSERT INTO memory_galaxy_membership(
                        galaxy_id,atom_id,added_by_actor_id,created_at
                    ) VALUES ('seed','legacy','assistant:old',3)"""
                )
            }
            val live = AppDatabaseFactory.create(context, liveName)
            try {
                live.memoryUniverseDao().upsertAlias(
                    MemoryGalaxyAliasEntity("m", "old", "Old", "old", "NAME", 1)
                )
            } finally {
                live.close()
            }

            SelectiveDatabaseRestore.merge(
                context = context,
                liveDatabase = context.getDatabasePath(liveName),
                backupDatabase = context.getDatabasePath(backupName),
                selectedAppIds = listOf(InfoSetBackupApp.MEMORY.appId),
            )

            val reopened = AppDatabaseFactory.create(context, liveName)
            try {
                assertEquals("Legacy selective atom", reopened.memoryAtomDao().getAtom("legacy")?.statement)
                assertEquals("seed", reopened.memoryGalaxyDao().findBySeedKey("m", "about_yin")?.id)
                assertEquals("REVIEW", reopened.memoryGalaxyDao().getGalaxy("review")?.status)
                assertEquals(
                    "ANCHOR",
                    reopened.memoryGalaxyDao().getMembershipsForGalaxy("seed").single().role,
                )
                assertTrue(reopened.memoryUniverseDao().aliasesForGalaxy("old").isEmpty())
                val sql = reopened.openHelper.writableDatabase
                for (table in listOf(
                    "memory_galaxy_alias",
                    "memory_galaxy_lineage",
                    "memory_galaxy_change",
                    "memory_galaxy_proposal",
                )) {
                    sql.query("SELECT COUNT(*) FROM $table").use {
                        assertTrue(it.moveToFirst())
                        assertEquals(0, it.getInt(0))
                    }
                }
            } finally {
                reopened.close()
            }
        } finally {
            context.deleteDatabase(backupName)
            context.deleteDatabase(liveName)
        }
    }
}
