package me.rerere.rikkahub.data.ai

import me.rerere.ai.core.VaultToolRequest
import me.rerere.ai.provider.providers.openai.isDirectOfficialOpenAITextEndpoint
import me.rerere.common.android.LogEntry
import me.rerere.common.android.Logging
import okhttp3.Interceptor
import okhttp3.Response
import okio.Buffer

internal val credentialHeaders = setOf("Authorization", "Proxy-Authorization", "Cookie", "Set-Cookie", "X-API-Key", "X-Goog-Api-Key")

class RequestLoggingInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (chain.request().tag(VaultToolRequest::class.java) != null ||
            chain.request().url.isDirectOfficialOpenAITextEndpoint() || !Logging.isRequestLoggingEnabled()) {
            return chain.proceed(chain.request())
        }

        val request = chain.request()
        val startTime = System.currentTimeMillis()

        val requestHeaders = request.headers.toMap()
        val requestBody = request.body?.let { body ->
            val buffer = Buffer()
            body.writeTo(buffer)
            buffer.readUtf8()
        }

        // Tool results can contain the complete user-authored skill or its private references.
        if (requestBody != null && ("use_skill" in requestBody || "infoset_create_skill" in requestBody)) {
            return chain.proceed(request)
        }

        val response: Response
        var error: String? = null

        try {
            response = chain.proceed(request)
        } catch (e: Exception) {
            error = e.message
            Logging.logRequest(
                LogEntry.RequestLog(
                    tag = "HTTP",
                    url = request.url.toString(),
                    method = request.method,
                    requestHeaders = requestHeaders,
                    requestBody = requestBody,
                    error = error
                )
            )
            throw e
        }

        val durationMs = System.currentTimeMillis() - startTime
        val responseHeaders = response.headers.toMap()

        Logging.logRequest(
            LogEntry.RequestLog(
                tag = "HTTP",
                url = request.url.toString(),
                method = request.method,
                requestHeaders = requestHeaders,
                requestBody = requestBody,
                responseCode = response.code,
                responseHeaders = responseHeaders,
                durationMs = durationMs,
                error = error
            )
        )

        return response
    }

    private fun okhttp3.Headers.toMap(): Map<String, String> {
        return names().associateWith { name ->
            if (credentialHeaders.any { it.equals(name, ignoreCase = true) }) {
                "██"
            } else {
                get(name) ?: ""
            }
        }
    }
}
