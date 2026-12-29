package me.rerere.rikkahub.data.sync

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.SQLiteConfiguration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class MigrationWriteFenceDeviceTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext

    private class IsolatedContext(base: Context, private val root: File) : ContextWrapper(base) {
        private fun dir(name: String) = File(root, name).apply { mkdirs() }
        override fun getDataDir(): File = root
        override fun getCacheDir(): File = dir("cache")
        override fun getCodeCacheDir(): File = dir("code_cache")
        override fun getFilesDir(): File = dir("files")
        override fun getNoBackupFilesDir(): File = dir("no_backup")
        override fun getDatabasePath(name: String): File = File(dir("databases"), name)
        override fun getExternalFilesDirs(type: String?): Array<File> = emptyArray()
        override fun getExternalMediaDirs(): Array<File> = emptyArray()
    }

    private suspend fun <T> fixture(block: suspend (Context, AppDatabase, SettingsStore, File) -> T): T {
        android.util.Log.i("MigrationFenceTest", "fixture start")
        val root = Files.createTempDirectory(base.cacheDir.toPath(), "migration-fence-device-").toFile()
        val context = IsolatedContext(base, root)
        val settingsDir = context.filesDir
        val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = PreferenceDataStoreFactory.create(scope = settingsScope) {
            File(settingsDir, "synthetic.preferences_pb")
        }
        val settings = SettingsStore(dataStore, settingsScope)
        val database = Room.databaseBuilder(base, AppDatabase::class.java, context.getDatabasePath("synthetic").absolutePath)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .openHelperFactory(SQLiteConfiguration.openHelperFactory(base))
            .build()
        try {
            android.util.Log.i("MigrationFenceTest", "fixture database open")
            database.openHelper.writableDatabase.execSQL("CREATE TABLE synthetic_migration (id INTEGER PRIMARY KEY, value TEXT)")
            database.openHelper.writableDatabase.execSQL("INSERT INTO synthetic_migration(value) VALUES ('before')")
            android.util.Log.i("MigrationFenceTest", "fixture settings loading")
            settings.awaitLoaded()
            android.util.Log.i("MigrationFenceTest", "fixture settings ready")
            val source = File(context.filesDir, "synthetic-attachment").apply { writeText("before") }
            return block(context, database, settings, source)
        } finally {
            android.util.Log.i("MigrationFenceTest", "fixture closing")
            settingsScope.cancel()
            database.close()
            root.deleteRecursively()
        }
    }

    @Test fun actualSqliteWalSnapshotAndFileBytesUseOneGuardedGeneration() = runBlocking(Dispatchers.IO) {
        fixture { context, database, settings, source ->
            val dbSnapshot = File(context.cacheDir, "snapshot.db")
            val staged = File(context.cacheDir, "copy")
            val progress = java.util.Collections.synchronizedList(mutableListOf<MigrationFenceProgress>())
            android.util.Log.i("MigrationFenceTest", "actual generation capture start")
            val captured = MigrationWriteFence.withFrozenSnapshot(context, database, settings,
                onProgress = { progress += it }) { scope ->
                scope.stageFile(source, staged)
                scope.stageDatabaseSnapshot(dbSnapshot)
                scope.checkpoint()
                "done"
            }
            assertEquals("done", captured.value)
            assertTrue(progress.map { it.phase }.containsAll(
                listOf("ESTIMATE", "HASH_BEFORE", "STAGE_RAW", "STAGE_DATABASE", "HASH_AFTER", "VERIFY_STAGED", "VALIDATED_LOCAL")))
            assertTrue(progress.any { it.estimatedSourceBytes != null && it.captureTimeoutMs != null })
            assertEquals(1, captured.proof.stagedFiles)
            assertTrue(captured.proof.localInputs.scopeComplete)
            assertTrue(captured.proof.localInputs.databaseSnapshotStaged)
            assertFalse(captured.proof.allWritersProven) // no claim about external/system data
            assertEquals("before", staged.readText())
            database.openHelper.writableDatabase.execSQL("INSERT INTO synthetic_migration(value) VALUES ('after')")
            source.writeText("after")
            assertEquals("before", staged.readText())
            val configuration = SQLiteConfiguration.configure(base,
                SQLiteDatabaseConfiguration(dbSnapshot.absolutePath, SQLiteDatabase.OPEN_READONLY))
            SQLiteDatabase.openDatabase(configuration, null, null).use { restored ->
                assertEquals(1L, restored.longForQuery("SELECT count(*) FROM synthetic_migration", null))
                assertEquals("before", restored.stringForQuery("SELECT value FROM synthetic_migration", null))
            }
            assertFalse(MigrationActivityGate.capturing.value)
        }
    }

    @Test fun independentWriterRaceAndCancellationDoNotProduceProofAndPermitNextCapture() = runBlocking(Dispatchers.IO) {
        fixture { context, database, settings, source ->
            android.util.Log.i("MigrationFenceTest", "race and cancellation capture start")
            val marker = MigrationGenerationMarker(File(context.noBackupFilesDir, "migration-write-fence"))
            // A marker alone after process death is never authorization. Simulate stale durable
            // capture metadata and confirm a later independently validated generation replaces it.
            marker.mark("interrupted-old-generation", "CAPTURING", 1)
            val changed = runCatching {
                MigrationWriteFence.withFrozenSnapshot(context, database, settings) {
                    source.writeText("raced")
                }
            }
            assertTrue(changed.exceptionOrNull() is MigrationFenceException)
            assertEquals("ABORTED", marker.phase())
            assertFalse(MigrationActivityGate.capturing.value)
            val noByteChangeRace = runCatching {
                MigrationWriteFence.withFrozenSnapshot(context, database, settings) {
                    MigrationActivityGate.withLocalMutation { /* writer restored original bytes */ }
                }
            }
            assertEquals("MIGRATION_SOURCE_CHANGED", noByteChangeRace.exceptionOrNull()?.message)
            assertEquals("ABORTED", marker.phase())
            val cancelled = runCatching {
                MigrationWriteFence.withFrozenSnapshot(context, database, settings) {
                    throw CancellationException("synthetic user cancellation")
                }
            }
            assertTrue(cancelled.exceptionOrNull() is CancellationException)
            assertEquals("ABORTED", marker.phase())
            assertFalse(MigrationActivityGate.capturing.value)
            val recaptured = MigrationWriteFence.withFrozenSnapshot(context, database, settings) { scope ->
                scope.stageFile(source, File(context.cacheDir, "retry-copy"))
            }
            assertEquals("VALIDATED_LOCAL", marker.phase())
            assertEquals(1, recaptured.proof.stagedFiles)
            assertNotEquals("interrupted-old-generation", recaptured.proof.generation)
        }
    }
}
