package me.rerere.rikkahub.data.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.ai.account.ProviderAccountManager
import me.rerere.rikkahub.data.datastore.SettingsStore

/**
 * Watches only safe Provider/auth state. It never runs a business step; it asks Runtime to mark
 * eligible waiting tasks READY_TO_RESUME, leaving the one-shot claim to the owning executor.
 */
class RuntimeReconcileCoordinator(
    private val scope: AppScope,
    private val settingsStore: SettingsStore,
    private val accounts: ProviderAccountManager,
    private val engine: ModelRoutingEngine,
) {
    @Volatile private var started = false

    fun start() {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
            scope.launch(Dispatchers.IO) {
                settingsStore.awaitLoaded()
                combine(
                    settingsStore.settingsFlow.map { settings ->
                        settings.providers.joinToString("|") { provider ->
                            buildString {
                                append(provider.id)
                                append(':')
                                append(provider.enabled)
                                append(':')
                                append(provider.models.size)
                                append(':')
                                append(
                                    when (provider) {
                                        is me.rerere.ai.provider.ProviderSetting.Account ->
                                            provider.credential != null
                                        is me.rerere.ai.provider.ProviderSetting.ApiKey ->
                                            provider.apiKey.isNotBlank()
                                    }
                                )
                            }
                        }
                    },
                    accounts.loginStatus,
                ) { providerSignature, login ->
                    providerSignature + "#" + login.entries
                        .sortedBy { it.key.toString() }
                        .joinToString("|") { "${it.key}:${it.value::class.simpleName}" }
                }
                    .distinctUntilChanged()
                    .drop(1)
                    .collect {
                        engine.reconcile(RuntimeReconcileTrigger.PROVIDER_CHANGED)
                    }
            }
        }
    }
}
