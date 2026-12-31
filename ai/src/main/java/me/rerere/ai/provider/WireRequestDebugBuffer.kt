package me.rerere.ai.provider

import kotlinx.serialization.json.*
import okhttp3.Request
import okio.Buffer

/**
 * Explicit local troubleshooting opt-in. One conversation, 30 minutes, bounded RAM
 * only. Never logs, persists, or transmits the capture. Stop/switch clears the buffer.
 * Only the accepted HTTP body is used: no generated reconstruction, headers or URL.
 */
object WireRequestDebugBuffer {
    data class Captured(val body: String, val redacted: Boolean)
    private const val TTL_MS = 30L * 60 * 1000
    private const val LIMIT_BYTES = 2L * 1024 * 1024
    private const val MAX_ENTRIES = 6
    private var conversation: String? = null
    private var expiresAt = 0L
    private val entries = linkedMapOf<String, Captured>()
    private var expiryTimer: java.util.Timer? = null

    @Synchronized
    fun enable(conversationId: String) {
        clear()
        conversation = conversationId
        expiresAt = androidlessNow() + TTL_MS
        val expiry = expiresAt
        expiryTimer = java.util.Timer("WireDebugExpiry", true).also { timer -> timer.schedule(object : java.util.TimerTask() {
            override fun run() { synchronized(WireRequestDebugBuffer) { if (expiry == expiresAt) clear() } }
        }, TTL_MS) }
    }

    @Synchronized
    fun stop(conversationId: String) {
        if (conversation == conversationId) clear()
    }

    @Synchronized
    fun enabled(conversationId: String): Boolean {
        if (expiresAt <= androidlessNow()) clear()
        return conversation == conversationId
    }

    @Synchronized
    fun get(conversationId: String, attemptId: String): Captured? =
        if (enabled(conversationId)) entries[attemptId] else null

    @Synchronized
    internal fun observe(conversationId: String, attemptId: String, accepted: Request) {
        if (!enabled(conversationId)) return
        val body = accepted.body ?: return
        if (body.isDuplex() || body.isOneShot() || body.contentLength() !in 1L..LIMIT_BYTES) return
        if (body.contentType()?.subtype != "json") return
        val buffer = Buffer()
        body.writeTo(buffer)
        if (buffer.size !in 1L..LIMIT_BYTES) return
        val original = buffer.readUtf8()
        val parsed = Json.parseToJsonElement(original) as? JsonObject ?: return
        var redacted = false
        val secretKeys = setOf("authorization","apikey","accesskey","clientsecret","accesstoken",
            "refreshtoken","idtoken","token","password","secret","credential","credentials","cookie",
            "sessiontoken","sessioncookie","sessionid","promptcachekey","previousresponseid",
            "comparisonresponseid","responseid","safetyidentifier","conversation","encryptedcontent")
        val known = accepted.headers.values("Authorization").map { it.removePrefix("Bearer ") }
            .filter { it.length >= 8 } + accepted.headers.values("x-api-key").filter { it.length >= 8 }
        val credentialPattern = Regex("""(?i)\b(?:Bearer\s+[A-Za-z0-9._~+/=-]{8,}|sk-[A-Za-z0-9_-]{12,}|eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,})""")
        fun clean(element: JsonElement): JsonElement = when (element) {
            is JsonObject -> JsonObject(element.mapValues { (key, value) ->
                if (key.lowercase().filter(Char::isLetterOrDigit) in secretKeys && value != JsonNull) {
                    redacted = true; JsonPrimitive("[REDACTED]")
                } else clean(value)
            })
            is JsonArray -> JsonArray(element.map(::clean))
            is JsonPrimitive -> if (element.isString) {
                val text = element.content
                var safe = credentialPattern.replace(text, "[REDACTED]")
                for (token in known) safe = safe.replace(token, "[REDACTED]")
                if (safe != text) { redacted = true; JsonPrimitive(safe) } else element
            } else element
        }
        val safe = clean(parsed)
        // If no field was scrubbed, keep the actual bytes byte-for-byte. If scrubbed, keep
        // JSON key and array order, and disclose that the copy has been redacted.
        entries[attemptId] = Captured(if (redacted) safe.toString() else original, redacted)
        while (entries.size > MAX_ENTRIES) entries.remove(entries.keys.first())
    }

    private fun clear() { expiryTimer?.cancel(); expiryTimer = null; entries.clear(); conversation = null; expiresAt = 0L }
    private fun androidlessNow() = System.nanoTime() / 1_000_000L
}
