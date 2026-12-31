package me.rerere.rikkahub.data.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderQuota
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.supportsQuota
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid

data class ProviderRuntimeQuotaStatus(
    val known: Boolean,
    val limitReached: Boolean,
    val reason: String,
)

/**
 * Small runtime-only quota cache. Quota checks are advisory routing facts: failure to query never
 * makes a Provider unavailable, while an explicit account usage-limit signal can skip it.
 */
class ProviderRuntimeQuotaRepository(
    private val providerManager: ProviderManager,
) {
    private data class CacheEntry(
        val fingerprint: Int,
        val checkedAt: Long,
        val status: ProviderRuntimeQuotaStatus,
    )

    private val cache = ConcurrentHashMap<Uuid, CacheEntry>()

    suspend fun status(provider: ProviderSetting): ProviderRuntimeQuotaStatus {
        if (!provider.supportsQuota) return UNKNOWN
        val now = System.currentTimeMillis()
        val fingerprint = when (provider) {
            is ProviderSetting.ApiKey -> provider.quotaQuery.hashCode()
            is ProviderSetting.Account -> provider.credential?.accountId.hashCode()
        }
        cache[provider.id]
            ?.takeIf { it.fingerprint == fingerprint && now - it.checkedAt < CACHE_MS }
            ?.let { return it.status }

        val status = withTimeoutOrNull(QUERY_TIMEOUT_MS) {
            try {
                providerManager.getProviderByType(provider).getQuota(provider)?.toRuntimeStatus()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        } ?: UNKNOWN

        cache[provider.id] = CacheEntry(fingerprint, now, status)
        return status
    }

    private fun ProviderQuota.toRuntimeStatus(): ProviderRuntimeQuotaStatus = when (this) {
        is ProviderQuota.UsageLimits -> ProviderRuntimeQuotaStatus(
            known = true,
            limitReached = limitReached,
            reason = if (limitReached) "quota_limit_reached" else "quota_available",
        )
        is ProviderQuota.Balance -> ProviderRuntimeQuotaStatus(
            known = true,
            // Balance values are user-defined strings; Runtime must not guess whether they mean
            // remaining credit, consumed credit or another vendor-specific number.
            limitReached = false,
            reason = "quota_balance_observed",
        )
    }

    companion object {
        private val UNKNOWN = ProviderRuntimeQuotaStatus(false, false, "quota_unknown")
        private const val CACHE_MS = 2L * 60L * 1000L
        private const val QUERY_TIMEOUT_MS = 1_500L
    }
}
