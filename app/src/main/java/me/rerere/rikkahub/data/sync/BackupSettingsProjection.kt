package me.rerere.rikkahub.data.sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Keep account configuration portable, and require authentication after restoring it. */
internal object BackupSettingsProjection {
    private val connectionSettings = setOf(
        "providers", "assistants", "searchServices", "mcpServers", "networkSetting", "webDavConfig",
        "s3Config", "uploadS3Config", "mediaGenerationProviders", "ttsProviders", "asrProviders",
    )
    private val credentialFields = setOf(
        "apiKey", "privateKey", "credential", "accessToken", "refreshToken", "clientSecret",
        "password", "proxyPassword", "accessKeyId", "secretAccessKey",
    )
    private val sensitiveNames = setOf(
        "authorization", "proxyauthorization", "apikey", "xapikey", "key", "token",
        "accesstoken", "refreshtoken", "clientsecret", "secret", "password", "signature",
    )

    private val schemaFields = setOf("tools", "inputSchema", "lorebook", "promptInjections")
    private val publicHeaders = setOf("accept", "content-type", "accept-language", "anthropic-version", "openai-beta")

    fun export(settings: JsonObject): JsonObject = JsonObject(settings.mapNotNull { (key, value) ->
        when (key) {
            "webServerAccessPassword" -> null
            "webServerEnabled" -> key to JsonPrimitive(false)
            in connectionSettings -> key to portable(value)
            else -> key to value
        }
    }.toMap())

    private fun portable(value: JsonElement): JsonElement = when (value) {
        is JsonArray -> JsonArray(value.map(::portable))
        is JsonObject -> JsonObject(value.mapNotNull { (key, field) ->
            when {
                key in credentialFields -> null
                (key == "headers" || key == "customHeaders") && field is JsonArray ->
                    key to JsonArray(field.filter(::portableHeader))
                key == "customBodies" && field is JsonArray -> key to JsonArray(field.filterNot {
                    val name = ((it as? JsonObject)?.get("key") as? JsonPrimitive)?.contentOrNull
                    name != null && sensitive(name)
                })
                key == "quotaQuery" && field is JsonObject -> key to portable(JsonObject(field - "body"))
                (key.endsWith("Url", ignoreCase = true) || key.endsWith("endpoint", ignoreCase = true)) &&
                    field is JsonPrimitive -> key to cleanUrl(field)
                // Tool schemas and user-authored data may contain arbitrary field names.
                key in schemaFields -> key to field
                else -> key to portable(field)
            }
        }.toMap())
        else -> value
    }

    private fun portableHeader(entry: JsonElement): Boolean {
        val header = entry as? JsonObject ?: return false
        val name = ((header["name"] ?: header["first"]) as? JsonPrimitive)?.contentOrNull
        val value = ((header["value"] ?: header["second"]) as? JsonPrimitive)?.contentOrNull
        return name?.lowercase() in publicHeaders || value == "{{apiKey}}" || value == "Bearer {{apiKey}}"
    }

    private fun sensitive(name: String): Boolean {
        val normalized = name.lowercase().filter { it.isLetterOrDigit() }
        return normalized in sensitiveNames || normalized.endsWith("apikey") ||
            normalized.endsWith("token") || normalized.endsWith("signature") || normalized.endsWith("secret")
    }

    private fun cleanUrl(field: JsonPrimitive): JsonPrimitive {
        val url = field.contentOrNull?.toHttpUrlOrNull() ?: return field
        val privateParams = url.queryParameterNames.filter(::sensitive)
        if (url.username.isEmpty() && url.password.isEmpty() && privateParams.isEmpty()) return field
        val builder = url.newBuilder().username("").password("")
        privateParams.forEach { builder.removeAllQueryParameters(it) }
        return JsonPrimitive(builder.build().toString())
    }
}
