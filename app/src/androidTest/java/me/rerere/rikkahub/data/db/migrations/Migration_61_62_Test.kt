package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import java.util.UUID
import me.rerere.rikkahub.data.db.APP_DATABASE_VERSION
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class Migration_61_62_Test {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java, emptyList(), RequerySQLiteOpenHelperFactory())

    @Test fun oldUsageRemainsIntactAndReceiptFieldsAreUnknown() {
        val name = "usage-v62-" + UUID.randomUUID()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            helper.createDatabase(name, 53).use { db ->
                db.execSQL("INSERT INTO usage_record(created_at,source,prompt_tokens,completion_tokens,cached_tokens,cache_write_tokens,estimated_cost_micros) VALUES(1,'CHAT',123,10,40,7,999)")
            }
            val room = AppDatabaseFactory.create(context, name)
            try {
                val db = room.openHelper.writableDatabase
                assertEquals(APP_DATABASE_VERSION, db.version)
                db.query("SELECT prompt_tokens,cache_write_tokens,estimated_cost_micros,service_tier,cache_write_30m_tokens,cache_write_12h_tokens,estimated_cost_known,prefix_relation,cache_read_reported,cache_write_reported,actual_model_name,actual_model_evidence_source FROM usage_record").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(123L, it.getLong(0))
                    assertEquals(7L, it.getLong(1))
                    assertEquals(999L, it.getLong(2))
                    for (n in 3..11) assertTrue(it.isNull(n))
                }
                kotlinx.coroutines.runBlocking {
                    val dao = room.usageRecordDao()
                    dao.insert(me.rerere.rikkahub.data.db.entity.UsageRecordEntity(
                        createdAt = 2, source = "CHAT", providerId = "fixture", modelId = "configured-id",
                        modelName = "configured", assistantId = null, conversationId = null,
                        promptTokens = 10, completionTokens = 1, cachedTokens = 0,
                        actualModelName = "reported", actualModelEvidenceSource = "response.model"))
                    val reported = dao.getTotalsByReportedModel(0).associate { it.actualModelName to it.totalTokens }
                    assertEquals(mapOf(null to 133L, "reported" to 11L), reported)
                }
            } finally { room.close() }
        } finally { context.deleteDatabase(name) }
    }
}
