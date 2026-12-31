package me.rerere.rikkahub.service

import java.time.Instant
import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.chatCacheAuthorizationVersion
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import kotlin.uuid.Uuid
import org.junit.Assert.*
import org.junit.Test

class CacheKeepAliveEvidenceTest {
    @Test fun continuousConsentBindsExpiryWindowAndOutstandingChargesAcrossMidnight() {
        val now = Instant.parse("2026-12-27T16:10:00Z").toEpochMilli()
        val base = CacheKeepAliveConsent("task", "main", "provider", "model", now + 7200000L,
            1000L, continuous = true, binding = "prefix", armedAt = now - 3600000L)
        val spent = WarmCharge(now - 30 * 60000L, 600L)
        val plan = base.copy(ledger = listOf(spent), attempts = 1)
        assertTrue(plan.canReserve(now, 400))
        assertFalse(plan.canReserve(now, 401))
        assertFalse(plan.copy(continuous = false).canReserve(now, 1))
        assertFalse(plan.copy(attempts = 48).canReserve(now, 1))
        assertFalse(plan.copy(enabled = false).canReserve(now, 1))
        assertFalse(plan.canReserve(plan.expectedAt, 1))
        assertFalse(plan.copy(reservation = "busy").canReserve(now, 1))
        assertFalse(plan.copy(ledger = listOf(spent.copy(unknown = true))).canReserve(now, 1))
        assertFalse(plan.copy(ledger = listOf(spent.copy(at = now - 1))).canReserve(now, 1))
        assertTrue(base.restorable(now, "main", "prefix"))
        assertFalse(base.restorable(now, "main", "other"))
        assertFalse(base.restorable(now, "other", "prefix"))
        assertFalse(plan.restorable(now, "main", "prefix"))
        assertFalse(base.copy(reservation = "busy").restorable(now, "main", "prefix"))
        assertTrue(plan.rolling(spent.at + 86400000L).isEmpty())
    }

    @Test fun naturalHitCoversNextUseAndNoIdleLoopIsScheduled() {
        val minute = 60000L
        assertEquals(25 * minute, nextWarmCheck(0, 45 * minute, 120 * minute))
        assertNull(nextWarmCheck(20 * minute, 45 * minute, 120 * minute))
        assertNull(nextWarmCheck(0, 56 * minute, 120 * minute))
        assertNull(nextWarmCheck(0, 45 * minute, 44 * minute))
    }

    @Test fun onlyCurrentOfficialSolPricingMayAuthorizeAnEstimate() {
        val now = Instant.parse("2026-12-27T00:00:00Z").toEpochMilli()
        val rates = requireNotNull(verifiedCacheKeepAliveRates("gpt-5.6-sol", now))
        assertTrue(rates.verified)
        assertEquals(6.25, rates.cacheWrite30mPerMillion, 0.0)
        assertNull(verifiedCacheKeepAliveRates("gpt-6.2-sol", now))
        assertNull(verifiedCacheKeepAliveRates("gpt-5.6-sol", Instant.parse("2027-01-03T00:00:00Z").toEpochMilli()))
    }

    @Test fun contextVersionChangesAndUnverifiedProjectPromptDenyStaticProof() {
        val actor = Assistant()
        val settings = Settings()
        val config = ContextConfiguration()
        val window = Uuid.random()
        fun version(config: ContextConfiguration = ContextConfiguration(), system: String? = null) =
            chatCacheAuthorizationVersion(settings, actor, config, window, "segment", "shared", system, null, null)
        val original = requireNotNull(version(config))
        assertEquals(original, version(config))
        assertNotEquals(original, version(config.copy(version = config.version + 1)))
        assertNull(version(config, "project rule"))
    }
}
