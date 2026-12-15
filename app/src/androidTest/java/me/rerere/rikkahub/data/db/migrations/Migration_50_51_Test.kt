package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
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
                val service = MemoryGalaxyService(db, clock = { 20L })
                val galaxies = MemoryGalaxyRepository(db.memoryGalaxyDao(), db.memoryAtomDao(), service) { 20L }
                service.create(
                    library = "memory-a",
                    actor = UniverseActor.User,
                    name = "Legacy imports",
                    id = "g-legacy",
                )
                service.setMemberships(
                    library = "memory-a",
                    actor = UniverseActor.User,
                    atomId = "legacy-atom",
                    galaxyIds = setOf("g-legacy"),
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
                val service = MemoryGalaxyService(db, clock = { 2L })
                service.create("memory", UniverseActor.User, "Temporary", id = "galaxy")
                service.setMemberships(
                    library = "memory",
                    actor = UniverseActor.User,
                    atomId = "atom",
                    galaxyIds = setOf("galaxy"),
                )
                assertEquals(1, db.memoryGalaxyDao().deleteGalaxy("galaxy"))
                assertEquals("Keep me", db.memoryAtomDao().getAtom("atom")?.statement)
                assertTrue(db.memoryGalaxyDao().getMembershipsForAtom("atom").isEmpty())
            } finally {
                db.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
