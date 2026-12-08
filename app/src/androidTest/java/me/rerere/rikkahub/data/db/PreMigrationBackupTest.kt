package me.rerere.rikkahub.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.UUID

class PreMigrationBackupTest {
    @get:Rule
    val helper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            AppDatabase::class.java,
            emptyList(),
            RequerySQLiteOpenHelperFactory(),
        )

    @Test
    fun v52DatabaseIsProtectedWithManifestAndOlderCopyIsRemoved() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "pre-migration-" + UUID.randomUUID()
        val database = context.getDatabasePath(name)
        val root = File(context.noBackupFilesDir, "pre-migration")
        val stale = File(root, "v51")
        try {
            root.deleteRecursively()
            stale.mkdirs()
            File(stale, "stale").writeText("old")
            helper.createDatabase(name, 52).use { db ->
                db.execSQL(
                    """INSERT INTO memory_atom(id,memory_id,statement,created_at,updated_at)
                       VALUES ('backup-atom','m','Protected',1,1)"""
                )
            }

            val expectedSha = sha256(database)
            PreMigrationBackup.protectDatabaseIfNeeded(context, database)

            val protected = File(root, "v52")
            assertTrue(protected.isDirectory)
            assertFalse(stale.exists())
            val copied = File(protected, database.name)
            assertTrue(copied.isFile)
            assertEquals(database.length(), copied.length())
            assertEquals(expectedSha, sha256(copied))
            val manifest = JSONObject(File(protected, "manifest.json").readText())
            assertEquals(52, manifest.getInt("sourceVersion"))
            assertTrue(manifest.getLong("timestamp") > 0)
            assertTrue(manifest.getJSONArray("files").length() >= 1)
        } finally {
            context.deleteDatabase(name)
            root.deleteRecursively()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
