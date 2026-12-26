package me.rerere.ai.provider.providers.chatgpt

import me.rerere.ai.provider.ProviderQuota
import me.rerere.ai.provider.UsageWindow
import kotlin.time.Instant

/** Only values explicitly attached to a normal provider response. Request-rate limits
 * and local token counts have no meaningful conversion to subscription percentages. */
internal fun subscriptionWindows(
    now: Long,
    header: (String) -> String?,
): ProviderQuota.UsageLimits? {
    val windows = listOf("primary", "secondary").mapNotNull { key ->
        val prefix = "x-codex-$key-"
        val used = header(prefix + "used-percent")?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return@mapNotNull null
        val minutes = header(prefix + "window-minutes")?.toIntOrNull()?.takeIf { it > 0 }
        val reset = header(prefix + "reset-at")?.toLongOrNull()
        if (reset != null && reset <= now) return@mapNotNull null
        UsageWindow(used, minutes, reset?.let { Instant.fromEpochSeconds(it) })
    }
    if (windows.isEmpty()) return null
    return ProviderQuota.UsageLimits(windows, windows.any { it.usedPercent >= 100.0 })
}
