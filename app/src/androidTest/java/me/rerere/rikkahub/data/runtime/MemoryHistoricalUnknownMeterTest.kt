package me.rerere.rikkahub.data.runtime

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import me.rerere.ai.core.TokenUsage
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryHistoricalUnknownMeterTest {
    @Test(timeout = 45_000)
    fun acknowledgedHistoricalUsageDoesNotReplayAndNewReservationStillObeysRealDailyCap() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(app.cacheDir, "meter-history-fixture-${UUID.randomUUID()}").apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir(): File = directory
        }
        try {
            val today = LocalDate.now().toString()
            val oldDay = LocalDate.now().minusDays(1).toString()
            val price = MemoryPrice("1", "2")
            val old = MemoryCharge("old", oldDay, "historic", "星系复核", "m", null, null, 1L,
                status = "未定价", input = 120, output = 20)
            val known = old.copy(id = "paid", day = today, status = "手动核对", estimate = 70, price = price)
            // The legacy row is written through the real encrypted store; nothing
            // touches the application's genuine meter or initiates provider traffic.
            val disk = EncryptedSnapshotStore(File(directory, "memory-meter"), MemorySpending.serializer(), compress = true)
            val key = UUID.nameUUIDFromBytes("memory-spending-v1".toByteArray())
            disk.write(key, MemorySpending(MemoryLimits(enabled = true, daily = 200,
                task = 100, roundCeiling = 200, prices = mapOf("m" to price)), listOf(old, known)))
            val meter = MemoryMeter(context)
            assertFalse(fullReviewBudget(meter.load(), today, setOf("m")).canStart)
            var blocked = false
            try { meter.before("new", "星系复核", "m", 100, 10) }
            catch (_: MemoryBudgetStop) { blocked = true }
            assertTrue(blocked)
            assertEquals(2, meter.load().charges.size)
            meter.startRoundAcknowledgingUnknown(setOf("old"))
            val restarted = MemoryMeter(context)
            val baseline = restarted.load()
            assertEquals(2, baseline.charges.size)
            assertNull(baseline.charges.first().counted)
            assertEquals(old, baseline.charges.first().copy(acknowledgedBeforeRound = null))
            assertTrue(fullReviewBudget(baseline, today, setOf("m")).canStart)
            val accepted = restarted.before("new", "星系复核", "m", 100, 10)
            // 70 already spent + 120 reserved = 190 of 200.
            blocked = false
            try { restarted.before("other", "星系复核", "m", 11, 0) }
            catch (_: MemoryBudgetStop) { blocked = true }
            assertTrue(blocked)
            restarted.finish(accepted, TokenUsage(promptTokens = 100, completionTokens = 10), failed = false)
            val result = restarted.load()
            assertEquals(3, result.charges.size)
            assertEquals(true, result.charges.last().responseCompleted)
            assertEquals(120L, result.charges.last().counted)
            assertEquals(70L, result.charges.single { it.id == "paid" }.counted)
            assertNull(result.charges.single { it.id == "old" }.counted)
        } finally { directory.deleteRecursively() }
    }
}
