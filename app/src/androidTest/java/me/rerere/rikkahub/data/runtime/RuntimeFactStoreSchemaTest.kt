package me.rerere.rikkahub.data.runtime

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeFactStoreSchemaTest {
    private lateinit var database: AppDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).openHelperFactory(RequerySQLiteOpenHelperFactory()).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun concurrentStoresUpgradeLegacyAttemptTableExactlyOnce() = runBlocking {
        database.openHelper.writableDatabase.execSQL(
            """CREATE TABLE runtime_model_attempt_fact (
                id TEXT NOT NULL PRIMARY KEY,
                task_id TEXT NOT NULL,
                operation TEXT NOT NULL,
                conversation_id TEXT,
                step_key TEXT NOT NULL,
                sequence INTEGER NOT NULL,
                attempt_epoch INTEGER NOT NULL DEFAULT 0,
                provider_id TEXT NOT NULL,
                provider_name TEXT,
                model_id TEXT NOT NULL,
                model_name TEXT NOT NULL,
                model_display_name TEXT,
                status TEXT NOT NULL,
                decision_reason TEXT NOT NULL,
                fallback_reason TEXT,
                failure_reason TEXT,
                reasoning_level TEXT,
                context_segment_id TEXT,
                context_blocks_json TEXT,
                usage_record_id INTEGER,
                started_at INTEGER NOT NULL,
                finished_at INTEGER,
                billing_source TEXT,
                estimated_cost_micros INTEGER
            )""".trimIndent(),
        )

        val stores = List(24) {
            RuntimeFactStore(database, database.usageRecordDao())
        }
        coroutineScope {
            stores.map { store ->
                async(Dispatchers.IO) { store.taskDetail("missing") }
            }.awaitAll()
        }

        val columns = database.openHelper.writableDatabase
            .query("PRAGMA table_info(runtime_model_attempt_fact)")
            .use { cursor ->
                buildSet {
                    val nameIndex = cursor.getColumnIndex("name")
                    while (cursor.moveToNext()) add(cursor.getString(nameIndex))
                }
            }
        assertTrue(
            columns.containsAll(
                setOf(
                    "configured_model",
                    "actual_model",
                    "actual_model_evidence_source",
                    "response_id",
                    "fallback_from",
                    "fallback_to",
                ),
            ),
        )
    }
}
