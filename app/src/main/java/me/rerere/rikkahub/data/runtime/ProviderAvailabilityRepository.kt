package me.rerere.rikkahub.data.runtime

import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.ai.account.AccountLoginStatus
import me.rerere.rikkahub.data.ai.account.ProviderAccountManager
import kotlin.uuid.Uuid

enum class ProviderRuntimeAvailability {
    READY,
    DISABLED,
    AUTHORIZING,
    AUTH_REQUIRED,
    CONFIG_INCOMPLETE,
    AUTH_FAILED,
}

data class ProviderRuntimeStatus(
    val providerId: Uuid,
    val availability: ProviderRuntimeAvailability,
    /** Safe UI/audit reason. Never contains credentials. */
    val reason: String,
) {
    val ready: Boolean get() = availability == ProviderRuntimeAvailability.READY
}

/**
 * Live projection of Provider readiness. It reads the existing Provider settings/account vault;
 * it owns no duplicate provider state and never returns secret material.
 */
class ProviderAvailabilityRepository(
    private val accounts: ProviderAccountManager,
) {
    fun status(provider: ProviderSetting): ProviderRuntimeStatus {
        if (!provider.enabled) {
            return ProviderRuntimeStatus(provider.id, ProviderRuntimeAvailability.DISABLED, "provider_disabled")
        }
        accounts.loginStatus.value[provider.id]?.let { login ->
            return when (login) {
                AccountLoginStatus.Authorizing,
                is AccountLoginStatus.DeviceCode,
                -> ProviderRuntimeStatus(provider.id, ProviderRuntimeAvailability.AUTHORIZING, "authorization_in_progress")

                is AccountLoginStatus.Failed ->
                    ProviderRuntimeStatus(provider.id, ProviderRuntimeAvailability.AUTH_FAILED, "authorization_failed")
            }
        }
        return when (provider) {
            is ProviderSetting.Account -> if (accounts.hasStoredCredential(provider.id)) {
                ProviderRuntimeStatus(provider.id, ProviderRuntimeAvailability.READY, "ready")
            } else {
                ProviderRuntimeStatus(provider.id, ProviderRuntimeAvailability.AUTH_REQUIRED, "sign_in_required")
            }

            is ProviderSetting.Google -> {
                val configured = if (provider.useServiceAccount) {
                    provider.privateKey.isNotBlank() &&
                        provider.serviceAccountEmail.isNotBlank() &&
                        provider.projectId.isNotBlank()
                } else {
                    provider.apiKey.isNotBlank()
                }
                if (configured) ready(provider.id) else incomplete(provider.id)
            }

            is ProviderSetting.ApiKey ->
                if (provider.apiKey.isNotBlank() && provider.baseUrl.isNotBlank()) {
                    ready(provider.id)
                } else {
                    incomplete(provider.id)
                }
        }
    }

    private fun ready(id: Uuid) =
        ProviderRuntimeStatus(id, ProviderRuntimeAvailability.READY, "ready")

    private fun incomplete(id: Uuid) =
        ProviderRuntimeStatus(id, ProviderRuntimeAvailability.CONFIG_INCOMPLETE, "credential_or_endpoint_missing")
}
