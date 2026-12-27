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
