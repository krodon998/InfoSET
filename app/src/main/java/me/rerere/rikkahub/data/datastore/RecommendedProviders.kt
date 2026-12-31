package me.rerere.rikkahub.data.datastore

import me.rerere.ai.provider.ProviderSetting
import kotlin.uuid.Uuid

// Migration fingerprints only. No entries from this list are offered for creation.
private val retiredTemplates = listOf(
    ProviderSetting.OpenAI(id = Uuid.parse("1b1395ed-b702-4aeb-8bc1-b681c4456953"), name = "AiHubMix", baseUrl = "https://aihubmix.com/v1"),
    ProviderSetting.OpenAI(id = Uuid.parse("2a05506f-3a59-450a-a493-33a82bc85a81"), name = "APIMart", baseUrl = "https://api.apimart.ai/v1"),
    ProviderSetting.OpenAI(id = Uuid.parse("da93779f-3956-48cc-82ef-67bb482eaaf7"), name = "302.AI", baseUrl = "https://api.302.ai/v1"),
    ProviderSetting.OpenAI(id = Uuid.parse("aecf04fd-cb5c-4582-aed2-e8bf393923fd"), name = "随想AI网关", baseUrl = "https://sui-xiang.com/v1"),
    ProviderSetting.OpenAI(id = Uuid.parse("afbc54ad-807e-4455-9594-7d7a546356ad"), name = "MaruCode", baseUrl = "https://api.muteki.site/v1"),
    ProviderSetting.OpenAI(id = Uuid.parse("3de58b04-7ac6-4f25-8880-2e2638aeb1d6"), name = "STA1N API🍪", baseUrl = "https://sta1n.ai/v1"),
    ProviderSetting.OpenAI(id = Uuid.parse("228e2443-f3bb-4222-970c-2c800aff514d"), name = "钠API", baseUrl = "https://naapi.cc/v1"),
).associateBy { it.id }

internal fun ProviderSetting.isUnusedRetiredTemplate(): Boolean {
    if (this !is ProviderSetting.OpenAI) return false
    val original = retiredTemplates[id] ?: return false
    // Compare every persistent option, including custom paths, headers and quota settings.
    return copy(builtIn = false, description = original.description,
        shortDescription = original.shortDescription) == original
}
