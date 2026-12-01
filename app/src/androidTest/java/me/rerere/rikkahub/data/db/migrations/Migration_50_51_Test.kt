package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class Migration_50_51_Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun legacyAtomsSurviveAndCanJoinNewGalaxies() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "memory-galaxy-v51-" + UUID.randomUUID()
        try {
            helper.createDatabase(name, 50).use { old ->
                old.execSQL(
                    """INSERT INTO memory_atom(id, memory_id, statement, created_at, updated_at)
                       VALUES ('legacy-atom', 'memory-a', 'Legacy stable memory', 10, 10)"""
                )
            }

            val db = AppDatabaseFactory.create(context, name)
            try {
                assertEquals(
                    "Legacy stable memory",
                    db.memoryAtomDao().getAtom("legacy-atom")?.statement,
                )
                val galaxies = MemoryGalaxyRepository(db.memoryGalaxyDao(), db.memoryAtomDao()) { 20L }
                val galaxy = galaxies.create(
                    memoryId = "memory-a",
                    name = "Legacy imports",
                    actorId = "user:self",
                    id = "g-legacy",
                )
                galaxies.setAtomMemberships(
                    atomId = "legacy-atom",
                    galaxyIds = setOf(galaxy.id),
                    actorId = "user:self",
                )
                assertEquals(
                    setOf("legacy-atom"),
                    galaxies.observe("memory-a").first().single().atomIds,
                )
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun deletingGalaxyCascadesOnlyMemberships() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "memory-galaxy-cascade-" + UUID.randomUUID()
        try {
            val db = AppDatabaseFactory.create(context, name)
            try {
                db.memoryAtomDao().upsertAtom(
                    me.rerere.rikkahub.data.db.entity.MemoryAtomEntity(
                        id = "atom",
                        memoryId = "memory",
                        statement = "Keep me",
                        createdAt = 1,
                        updatedAt = 1,
                    )
                )
                val galaxies = MemoryGalaxyRepository(db.memoryGalaxyDao(), db.memoryAtomDao()) { 2L }
                val galaxy = galaxies.create("memory", "Temporary", "user:self", id = "galaxy")
                galaxies.setAtomMemberships("atom", setOf(galaxy.id), "user:self")
                assertTrue(galaxies.delete(galaxy.id))
                assertEquals("Keep me", db.memoryAtomDao().getAtom("atom")?.statement)
                assertTrue(galaxies.galaxyIdsForAtom("atom").isEmpty())
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
