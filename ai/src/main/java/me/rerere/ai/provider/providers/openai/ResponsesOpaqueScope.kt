package me.rerere.ai.provider.providers.openai

import okhttp3.Headers
import java.security.MessageDigest

/** Local capability to replay opaque provider items. Never serialized to an API payload. */
internal class ResponsesOpaqueScope(val value: String?) {
    override fun toString() = "ResponsesOpaqueScope(redacted)"
}

internal fun responsesOpaqueScope(route: String, providerId: String, credentialIdentity: String?,
    headers: Headers, compatibleModel: String? = null): ResponsesOpaqueScope {
    if (credentialIdentity.isNullOrBlank() || headers.values("Authorization").isNotEmpty() ||
        headers.values("ChatGPT-Account-Id").isNotEmpty()) return ResponsesOpaqueScope(null)
    val digest = MessageDigest.getInstance("SHA-256")
    val values = listOf("infoset-responses-replay-v1", route, providerId,
        credentialIdentity, compatibleModel.orEmpty()) +
        listOf("OpenAI-Organization","OpenAI-Project").flatMap { name ->
            listOf(name, headers.values(name).size.toString()) + headers.values(name)
        }
    values.forEach { value ->
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update(bytes.size.toString().toByteArray(Charsets.US_ASCII))
        digest.update(0.toByte())
        digest.update(bytes)
    }
    // High-entropy credential identity is never retained here; keep a truncated domain-separated
    // fingerprint only in the original local metadata, never as a request identifier or log field.
    return ResponsesOpaqueScope(digest.digest().take(16).joinToString("") { "%02x".format(it.toInt() and 255) })
}
