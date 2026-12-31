package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.repository.HABITAT_VAULT_OBJECT_ID
import me.rerere.rikkahub.data.repository.HABITAT_VAULT_SOURCE_APP
import me.rerere.rikkahub.data.repository.HABITAT_VAULT_SOURCE_TYPE
import me.rerere.rikkahub.data.repository.HabitatContainers
import me.rerere.rikkahub.data.repository.HabitatRoomRepository
import me.rerere.rikkahub.data.repository.ObjectRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class Migration_51_52_Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java,
        emptyList(), RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun migrationPreservesGalaxiesAndConcurrentVaultInitializationSurvivesReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "habitat-migration-" + UUID.randomUUID()
        val target = ObjectRef(HABITAT_VAULT_SOURCE_APP, HABITAT_VAULT_SOURCE_TYPE, "test-entry")
        try {
            helper.createDatabase(name, 51).use { db ->
                db.execSQL("""INSERT INTO memory_galaxy
                    (id, memory_id, name, created_by_actor_id, created_at, updated_at)
                    VALUES ('g', 'm', 'original', 'user:self', 1, 1)""")
            }
            helper.runMigrationsAndValidate(name, 52, true, Migration_51_52).use { db ->
                db.query("SELECT name FROM memory_galaxy WHERE id = 'g'").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("original", cursor.getString(0))
                }
            }
            val first = AppDatabaseFactory.create(context, name)
            try {
                val room = HabitatRoomRepository(first.habitatRoomDao())
                coroutineScope {
                    repeat(8) {
                        launch(Dispatchers.IO) { room.bindVaultSource(target.objectId) }
                    }
                }
                assertTrue(runCatching { room.linkObject(HABITAT_VAULT_OBJECT_ID, target) }.isFailure)
            } finally {
                first.close()
            }
            val reopened = AppDatabaseFactory.create(context, name)
            try {
                val room = HabitatRoomRepository(reopened.habitatRoomDao())
                room.ensureStructuralVault()
                val vault = room.snapshot().single()
                // d3a74ffd introduced the STRUCTURE container; vault now lives at slot 0 within it.
                // The old design (commit 607670dd) used slotIndex = 100 without a container column.
                assertEquals(HABITAT_VAULT_OBJECT_ID, vault.objectRow.id)
                assertEquals(HabitatContainers.STRUCTURE, vault.placements.single().containerKey)
                assertEquals(0, vault.placements.single().slotIndex)
                assertEquals(target.objectId, vault.links.single().sourceObjectId)
                assertEquals(target, room.vaultSourceRef())
            } finally {
                reopened.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
