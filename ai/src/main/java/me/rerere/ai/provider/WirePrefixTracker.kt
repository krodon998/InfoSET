package me.rerere.ai.provider

import kotlinx.serialization.json.*
import okhttp3.Request
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Local, bounded observation of the FINAL provider JSON, after schema serialization and
 * custom-body merge. Only fixed codes/counts leave this tracker. A per-process random
 * HMAC key, the digests and all route identity comparison stay in memory; no text,
 * URL, account ID, token, arbitrary cache value or hash is persisted/logged.
 *
 * A cache hit is exclusively a provider receipt. Dialogue characters are NOT token
 * counts, and a provider may place tools before the dialogue on its own side.
 */
data class WirePrefixEvidence(
    val relation: String,
    val route: String,
    val cacheMode: String,
    val sameSegment: Boolean?,
    val commonTextChars: Int?,
    val previousTextChars: Int?,
    val currentTextChars: Int,
    val changeKind: String?,
    val sameTools: Boolean?,
    val limited: Boolean,
    /** Full local input-item endpoint comparison, never a provider hit/retention claim. */
    val eligibleBoundary: String = "UNOBSERVED",
    val reasoningContext: String = "UNREPORTED",
    val prefixMismatchCount: Int? = null,
    val commonInputItems: Int? = null,
    val previousInputItems: Int? = null,
    val currentInputItems: Int? = null,
    val firstChangedInputKind: String? = null,
    val matchedRemovedReasoning: Int? = null,
    val repeatedRemovedReasoning: Int? = null,
    val firstRemovedReasoningIndex: Int? = null,
)

class WirePrefixTracker {
    private val secret = ByteArray(32).also(SecureRandom()::nextBytes)
    internal data class UnitDigest(val hash: ByteArray, val length: Int, val kind: String)
    internal data class EligibleEndpoint(val digest: ByteArray, val initialDeveloper: Boolean)
    internal data class ExactInputItem(val digest: ByteArray, val kind: String, val reasoningId: String? = null)
    internal data class Snapshot(
        val routeHash: ByteArray, val requestModel: ByteArray, val actualModel: String,
        val segment: String?, val turn: String?, val units: List<UnitDigest>,
        val tools: ByteArray?, val options: ByteArray, val chars: Int, val limited: Boolean,
        val route: String, val mode: String,
        val eligibleEndpoints: List<EligibleEndpoint>?,
        val exactInputs: List<ExactInputItem>?,
        val explicitEndpoints: Boolean = false,
        val matchedRemovedIds: Set<String>? = null,
    )
    private val history = object : LinkedHashMap<String, Snapshot>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Snapshot>?): Boolean = size > 16
    }

    private var generation = 0L
    private val latest = object : LinkedHashMap<String, Long>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 16
    }
    @Synchronized
    fun begin(conversation: String, providerId: String, subscription: Boolean, segment: String?, turn: String?,
        attemptId: String? = null, isolatedMemorySessionId: String? = null): Capture {
        val ordinal = ++generation
        latest[conversation] = ordinal
        return Capture(conversation, providerId, subscription, segment, turn, ordinal, history.remove(conversation),
            attemptId, isolatedMemorySessionId)
    }

    /** A receipt always uses its actual successful HTTP request, not the initial auth attempt.
     * If the network rewrote the body or HTTP method, observation is unavailable. */
    inner class Capture internal constructor(
        private val conversation: String, private val provider: String,
        private val subscription: Boolean, private val segment: String?, private val turn: String?,
        private val ordinal: Long, private var prior: Snapshot?,
        private val attemptId: String?,
        private val isolatedMemorySessionId: String?,
    ) {
        private var pending: Snapshot? = null
        private var reasoningContext = "UNREPORTED"
        private var prefixMismatchCount: Int? = null
        private var removedReasoningIds: Set<String>? = null

        /** Safe, optional server metadata from this existing response. Never retain item IDs/content. */
        @Synchronized
        fun observeResponseMetadata(response: JsonObject) {
            reasoningContext = when (((response["reasoning"] as? JsonObject)?.get("context") as? JsonPrimitive)?.contentOrNull) {
                "all_turns" -> "ALL_TURNS"
                "current_turn" -> "CURRENT_TURN"
                else -> "UNREPORTED"
            }
            val transformations = response["input_transformations"] as? JsonArray
            prefixMismatchCount = transformations?.takeIf { items -> items.all { it is JsonObject } }?.count {
                val item = it as JsonObject
                (item["reason"] as? JsonPrimitive)?.contentOrNull == "prefix_mismatch" &&
                    (item["action"] as? JsonPrimitive)?.contentOrNull == "removed"
            }
            // Match only documented exact IDs for prefix-mismatch reasoning removals.
            // Keep keyed digests exclusively in process; never expose/retain server IDs.
            removedReasoningIds = transformations?.takeIf { it.size <= 8192 && it.all { row -> row is JsonObject } }
                ?.mapNotNull { row ->
                    val item = row as JsonObject
                    if ((item["reason"] as? JsonPrimitive)?.contentOrNull != "prefix_mismatch" ||
                        (item["action"] as? JsonPrimitive)?.contentOrNull != "removed" ||
                        (item["type"] as? JsonPrimitive)?.contentOrNull != "reasoning") return@mapNotNull null
                    val id = (item["id"] as? JsonPrimitive)?.contentOrNull
                        ?.takeIf { it.length in 1..180 } ?: return@mapNotNull null
                    digestReasoningId(id)
                }?.toSet()
        }
        @Synchronized
        fun observe(body: JsonObject, sent: Request, accepted: Request, protectedPayload: Boolean = false) {
            pending = null
            if (sent.body == null || sent.body !== accepted.body || sent.method != accepted.method || sent.url != accepted.url)
                return
            pending = runCatching { snapshot(body, accepted, provider, subscription, segment, turn, isolatedMemorySessionId) }.getOrNull()
            if (!protectedPayload) attemptId?.let { id -> runCatching { WireRequestDebugBuffer.observe(conversation, id, accepted) } }
        }

        @Synchronized
        fun complete(actualModel: String?): WirePrefixEvidence? {
            val before = prior
            prior = null
            val next = pending ?: return null
            pending = null
            val matched = removedReasoningIds?.let { removed -> next.exactInputs?.mapIndexedNotNull { i, item ->
                item.reasoningId?.takeIf { id -> id in removed }?.let { i to it }
            } }
            val normalized = next.copy(matchedRemovedIds = matched?.map { it.second }?.toSet())
            val evidence = finish(conversation, ordinal, before, normalized, actualModel)
            val repeats = if (evidence.relation in setOf("SAME_TURN", "CROSS_TURN") && before?.matchedRemovedIds != null && matched != null)
                matched.count { (_, id) -> id in before.matchedRemovedIds } else null
            return evidence.copy(reasoningContext = reasoningContext, prefixMismatchCount = prefixMismatchCount,
                matchedRemovedReasoning = matched?.size, repeatedRemovedReasoning = repeats,
                firstRemovedReasoningIndex = matched?.firstOrNull()?.first)
        }
    }

    @Synchronized
    private fun finish(conversation: String, ordinal: Long, previous: Snapshot?, next: Snapshot, actualModel: String?): WirePrefixEvidence {
        val actual = actualModel?.takeIf { it.isNotBlank() && it.length <= 180 }
        if (actual != null && latest[conversation] == ordinal) history[conversation] = next.copy(actualModel = actual)
        val routeMatches = previous != null && previous.routeHash.contentEquals(next.routeHash) &&
            previous.requestModel.contentEquals(next.requestModel) && previous.actualModel == actual
        val relation = when {
            actual == null -> "ACTUAL_MODEL_UNKNOWN"
            previous == null -> "FIRST_OR_PROCESS_RESTART"
            !routeMatches -> "ROUTE_CHANGED"
            next.turn == null || previous.turn == null -> "UNKNOWN_TURN"
            next.turn == previous.turn -> "SAME_TURN"
            else -> "CROSS_TURN"
        }
        if (!routeMatches || previous == null || actual == null) return WirePrefixEvidence(
            relation, next.route, next.mode, null, null, null, next.chars, null, null, next.limited)
        var count = 0
        var chars = 0
        while (count < minOf(next.units.size, previous.units.size) &&
            previous.units[count].hash.contentEquals(next.units[count].hash)) {
            chars += next.units[count].length
            count++
        }
        val sameTools = if (previous.tools == null || next.tools == null) null else previous.tools.contentEquals(next.tools)
        val change = when {
            !previous.options.contentEquals(next.options) -> "REQUEST_OPTIONS"
            sameTools == false -> "TOOLS_CHANGED"
            count < minOf(previous.units.size, next.units.size) -> {
                val before = previous.units[count].kind
                val after = next.units[count].kind
                when {
                    "RUNTIME_STATE" in setOf(before, after) -> "RUNTIME_STATE"
                    "SYNTHETIC_CONTEXT" in setOf(before, after) -> "SYNTHETIC_CONTEXT"
                    else -> after
                }
            }
            previous.limited || next.limited -> "LIMIT_REACHED"
            count == previous.units.size && count == next.units.size -> "IDENTICAL"
            count == previous.units.size -> "APPENDED"
            else -> "REMOVED_SUFFIX"
        }
        val eligible = compareEligibleEndpoints(previous.eligibleEndpoints, next.eligibleEndpoints,
            previous.options.contentEquals(next.options) && sameTools == true &&
                previous.explicitEndpoints == next.explicitEndpoints, next.explicitEndpoints)
        val oldItems = previous.exactInputs
        val newItems = next.exactInputs
        val commonItems = if (oldItems == null || newItems == null) null else
            oldItems.zip(newItems).takeWhile { (a, b) -> a.digest.contentEquals(b.digest) }.size
        val changedKind = if (commonItems == null || oldItems == null || newItems == null) null else when {
            commonItems < minOf(oldItems.size, newItems.size) -> newItems[commonItems].kind
            commonItems == oldItems.size && commonItems < newItems.size -> "APPENDED"
            commonItems == newItems.size && commonItems < oldItems.size -> "REMOVED_SUFFIX"
            else -> "IDENTICAL"
        }
        return WirePrefixEvidence(relation, next.route, next.mode,
            previous.segment?.let { old -> next.segment?.let { old == it } }, chars, previous.chars, next.chars,
            change, sameTools, previous.limited || next.limited, eligible,
            commonInputItems = commonItems, previousInputItems = oldItems?.size,
            currentInputItems = newItems?.size, firstChangedInputKind = changedKind)
    }

    /** All complete known implicit endpoints, independent of the legacy character sampler.
     * Limit CPU/memory and report UNKNOWN, never a false negative, on oversized input.
     * Digests are keyed per process; no transcript or digest leaves memory. */
    private fun eligibleEndpoints(body: JsonObject, route: String): List<EligibleEndpoint>? {
        if (route !in setOf("CHATGPT_RESPONSES", "OPENAI_RESPONSES")) return null
        if (isExplicit(body)) return explicitEndpoints(body)
        // A custom instructions envelope or stateful conversation needs a different
        // renderer contract. Do not label an incomplete local input as a known boundary.
        if (body.keys.any { it in setOf("instructions", "previous_response_id", "conversation") }) return null
        val input = body["input"] as? JsonArray ?: return null
        if (input.size > 8192) return null
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        var digest = mac.doFinal("eligible-input-v1".toByteArray(Charsets.UTF_8))
        var bytes = 0L
        val endpoints = mutableListOf<EligibleEndpoint>()
        fun role(item: JsonElement?) = ((item as? JsonObject)?.get("role") as? JsonPrimitive)?.contentOrNull
        fun type(item: JsonElement?) = ((item as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull
        var initialDeveloper = true
        input.forEachIndexed { index, item ->
            if (item !is JsonObject) return null
            val data = item.toString().toByteArray(Charsets.UTF_8)
            bytes += data.size
            if (bytes > 16L * 1024 * 1024) return null
            // Fixed-size keyed digest defines the exact previous complete item prefix;
            // item serialization includes encrypted reasoning and all non-text fields.
            mac.update(digest)
            digest = mac.doFinal(data)
            val developer = role(item) == "developer" && initialDeveloper
            if (!developer) initialDeveloper = false
            val next = input.getOrNull(index + 1)
            if (role(item) == "user" || developer && role(next) != "developer" ||
                type(item) == "function_call_output" && type(next) != "function_call_output") {
                endpoints += EligibleEndpoint(digest, developer)
            }
        }
        return endpoints
    }

    private fun compareEligibleEndpoints(previous: List<EligibleEndpoint>?, current: List<EligibleEndpoint>?,
        sameSettings: Boolean, explicit: Boolean = false): String {
        if (!sameSettings || previous == null || current == null) return "UNOBSERVED"
        val last = previous.lastOrNull() ?: return "NO_PREVIOUS_ENDPOINT"
        val index = current.indexOfFirst { it.digest.contentEquals(last.digest) }
        if (index < 0) return "PREVIOUS_ENDPOINT_ABSENT"
        if ((if (explicit) index < 2 || index >= (current.size - 50).coerceAtLeast(0)
             else current[index].initialDeveloper || index >= (current.size - 21).coerceAtLeast(0)))
            return "PREVIOUS_ENDPOINT_PRESENT"
        return "PREVIOUS_ENDPOINT_OLDER"
    }

    private fun isExplicit(body: JsonObject): Boolean =
        ((body["prompt_cache_options"] as? JsonObject)?.get("mode") as? JsonPrimitive)?.contentOrNull == "explicit"

    /** Actual explicit markers, not hypothetical implicit endpoints. Keyed ordered content
     * fingerprints omit only the recognized marker metadata itself. No provider hit inferred. */
    private fun explicitEndpoints(body: JsonObject): List<EligibleEndpoint>? {
        if (body.keys.any { it in setOf("instructions", "previous_response_id", "conversation", "prompt_cache_breakpoint") }) return null
        val input = body["input"] as? JsonArray ?: return null
        if (input.size > 8192) return null
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        var digest = mac.doFinal("explicit-input-v1".toByteArray(Charsets.UTF_8))
        var bytes = 0L
        var units = 0
        val endpoints = mutableListOf<EligibleEndpoint>()
        fun step(tag: String, value: String): Boolean {
            val data = (tag + value).toByteArray(Charsets.UTF_8)
            bytes += data.size
            if (++units > 32768 || bytes > 16L * 1024 * 1024) return false
            mac.update(digest)
            digest = mac.doFinal(data)
            return true
        }
        for (item in input) {
            val row = item as? JsonObject ?: return null
            if ("prompt_cache_breakpoint" in row) return null
            val role = (row["role"] as? JsonPrimitive)?.contentOrNull
            val field = if ((row["type"] as? JsonPrimitive)?.contentOrNull == "function_call_output")
                "output" else "content".takeIf { role in setOf("user", "developer", "system") }
            val content = field?.let { row[it] as? JsonArray }
            if (content == null) {
                if (row.toString().contains("\"prompt_cache_breakpoint\":")) return null
                if (!step("item:", row.toString())) return null
                continue
            }
            if (!step("start:", JsonObject(row.filterKeys { it != field }).toString())) return null
            for (entry in content) {
                val part = entry as? JsonObject ?: return null
                val marker = part["prompt_cache_breakpoint"]
                if (marker != null && !validExplicitMarker(part)) return null
                val value = if (marker == null) part else JsonObject(part.filterKeys { it != "prompt_cache_breakpoint" })
                if (!step("part:", value.toString())) return null
                if (marker != null) endpoints += EligibleEndpoint(digest, false)
            }
            if (!step("end:", "")) return null
        }
        return endpoints
    }

    private fun validExplicitMarker(part: JsonObject): Boolean {
        val marker = part["prompt_cache_breakpoint"] as? JsonObject ?: return false
        return (part["type"] as? JsonPrimitive)?.contentOrNull == "input_text" &&
            (marker["mode"] as? JsonPrimitive)?.contentOrNull == "explicit" &&
            (marker["ttl"] as? JsonPrimitive)?.contentOrNull in setOf("12h", "30m") &&
            marker.keys.all { it in setOf("mode", "ttl") }
    }

    // Item diagnostics distinguish content changes from rolling marker metadata. The legacy
    // character/structural walk remains a literal sampled wire comparison.
    private fun normalizedMarkerItem(item: JsonObject): JsonObject {
        val field = if ((item["type"] as? JsonPrimitive)?.contentOrNull == "function_call_output") "output" else "content"
        val content = item[field] as? JsonArray ?: return item
        if (content.none { it is JsonObject && validExplicitMarker(it) }) return item
        return JsonObject(item.mapValues { (key, value) ->
            if (key != field) value else JsonArray(content.map { part ->
                if (part is JsonObject && validExplicitMarker(part)) JsonObject(part.filterKeys { it != "prompt_cache_breakpoint" })
                else part
            })
        })
    }

    private fun digestReasoningId(id: String): String =
        java.util.Base64.getEncoder().encodeToString(Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
            .doFinal(("reasoning-id:" + id).toByteArray(Charsets.UTF_8)))

    private fun exactInputItems(body: JsonObject, hash: (String) -> ByteArray): List<ExactInputItem>? {
        val input = (body["input"] ?: body["messages"]) as? JsonArray ?: return null
        if (input.size > 8192) return null
        var size = 0L
        return input.map { item ->
            if (item !is JsonObject) return null
            val rendered = item.toString()
            size += rendered.toByteArray(Charsets.UTF_8).size
            if (size > 16L * 1024 * 1024) return null
            val kind = when ((item["type"] as? JsonPrimitive)?.contentOrNull) {
                "reasoning" -> "REASONING"
                "function_call", "function_call_output" -> "TOOL_HISTORY"
                else -> when ((item["role"] as? JsonPrimitive)?.contentOrNull) {
                    "developer", "system" -> "SYSTEM"
                    "user" -> "USER_HISTORY"
                    "assistant" -> "ASSISTANT_HISTORY"
                    "tool" -> "TOOL_HISTORY"
                    else -> "OTHER"
                }
            }
            ExactInputItem(hash(if (isExplicit(body)) normalizedMarkerItem(item).toString() else rendered), kind, if (kind == "REASONING")
                (item["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.length in 1..180 }?.let(::digestReasoningId) else null)
        }
    }

    private fun snapshot(body: JsonObject, request: Request, provider: String, subscription: Boolean,
        segment: String?, turn: String?, isolatedMemorySessionId: String?): Snapshot? {
        // No reusable evidence for an unauthenticated/unknown account. Fingerprint ALL
        // final request headers (including org/project/custom auth) and exact endpoint.
        // Rotating tokens/headers are conservatively treated as route changes.
        if (request.headers.values("Authorization").none { it.isNotBlank() }) return null
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        fun hash(value: String): ByteArray = mac.doFinal(value.toByteArray(Charsets.UTF_8))
        val route = when {
            subscription && request.url.isHttps && request.url.port == 443 && request.url.host == "api.openai.com" && request.url.encodedPath == "/v1/responses" -> "CHATGPT_RESPONSES"
            !subscription && request.url.isHttps && request.url.port == 443 && request.url.host == "api.openai.com" && request.url.encodedPath == "/v1/responses" -> "OPENAI_RESPONSES"
            !subscription && request.url.isHttps && request.url.port == 443 && request.url.host == "api.deepseek.com" && request.url.encodedPath in setOf("/v1/chat/completions", "/chat/completions") -> "DEEPSEEK_CHAT"
            else -> "OTHER_GATEWAY"
        }
        val mode = when {
            body["prompt_cache_options"] is JsonObject -> {
                val options = body.getValue("prompt_cache_options").jsonObject
                val ttl = options["ttl"]?.let { it as? JsonPrimitive }?.contentOrNull
                val mode = options["mode"]?.let { it as? JsonPrimitive }?.contentOrNull
                val markers = (body["input"] as? JsonArray).orEmpty().flatMap { item ->
                    val row = item as? JsonObject
                    val field = if ((row?.get("type") as? JsonPrimitive)?.contentOrNull == "function_call_output")
                        "output" else "content"
                    (row?.get(field) as? JsonArray).orEmpty().mapNotNull {
                        (it as? JsonObject)?.get("prompt_cache_breakpoint")
                    }
                }
                val lifetimes = markers.map { item ->
                    val marker = item as? JsonObject
                    if ((marker?.get("mode") as? JsonPrimitive)?.contentOrNull != "explicit") null
                    else (marker?.get("ttl") as? JsonPrimitive)?.contentOrNull ?: ttl
                }.toSet()
                when {
                    route != "OPENAI_RESPONSES" || mode != "explicit" -> "OTHER_OPTIONS_SENT"
                    markers.isEmpty() -> "EXPLICIT_NO_BREAKPOINT_SENT"
                    lifetimes == setOf("12h") -> "EXPLICIT_12H_SENT"
                    lifetimes == setOf("30m") -> "EXPLICIT_30M_SENT"
                    lifetimes == setOf("12h", "30m") -> "EXPLICIT_MIXED_SENT"
                    else -> "OTHER_OPTIONS_SENT"
                }
            }
            "prompt_cache_retention" in body || "prompt_cache_breakpoint" in body -> "OTHER_OPTIONS_SENT"
            route == "DEEPSEEK_CHAT" -> "DEEPSEEK_AUTOMATIC"
            route == "OPENAI_RESPONSES" -> "API_DEFAULT"
            else -> "UNCONFIRMED_DEFAULT"
        }
        // Only the app-generated header of an independently dispatched, known
        // stateless memory request is ignored in the LOCAL comparison. It is
        // still transmitted. Never ignore arbitrary gateway session/account
        // headers or infer provider reuse from this comparison.
        val statelessMemory = isolatedMemorySessionId != null &&
            request.headers.values("X-Session-ID").singleOrNull() == isolatedMemorySessionId &&
            body.keys.none { it in setOf("conversation", "previous_response_id", "session_id", "previous_interaction_id") } &&
            ((route == "OPENAI_RESPONSES" && body["store"] == JsonPrimitive(false) && body["input"] is JsonArray) ||
                (route == "DEEPSEEK_CHAT" && body["messages"] is JsonArray))
        val routeHash = hash(buildString {
            append(provider.length).append(':').append(provider)
            append(request.url.toString().length).append(':').append(request.url)
            request.headers.names().filterNot {
                it.lowercase() in setOf("content-length", "content-type", "host", "accept", "accept-encoding", "connection", "user-agent", "transfer-encoding") ||
                    (statelessMemory && it.equals("X-Session-ID", ignoreCase = true))
            }.sorted().forEach { name ->
                // OkHttp's native header names are case-insensitive.
                append(name.lowercase()).append(':')
                request.headers.values(name).forEach { append(it.length).append(':').append(it) }
                append(';')
            }
        })
        val units = mutableListOf<UnitDigest>()
        var chars = 0
        var limited = false
        fun add(value: String, kind: String, n: Int = 0) {
            if (units.size >= 8192 || chars + n > 1_048_576) { limited = true; return }
            if (limited) return
            units += UnitDigest(hash(value), n, kind)
            chars += n
        }
        fun detect(text: String, fallback: String): String = when {
            text.startsWith("<runtime_state>") || text.startsWith("<time_reminder>") -> "RUNTIME_STATE"
            text.startsWith("<retrieved_archive_evidence>") || text.startsWith("<user_profile>") ||
                text.startsWith("<style_preferences>") || text.startsWith("<long_term_memory_summary>") ||
                text.startsWith("<memory_listing>") -> "SYNTHETIC_CONTEXT"
            text.startsWith("<core_bond_state>") -> "SYSTEM"
            else -> fallback
        }
        fun field(value: String, kind: String, count: Boolean) {
            val type = if (count) detect(value, kind) else kind
            add("start:" + type, type)
            var i = 0
            while (i < value.length && !limited) {
                val end = minOf(i + 128, value.length)
                add(value.substring(i, end), type, if (count) end-i else 0)
                i = end
            }
            add("end:" + type, type)
        }
        fun walk(el: JsonElement, type: String, fieldName: String?, level: Int) {
            if (limited) return
            if (level > 32) { limited = true; return }
            when (el) {
                is JsonObject -> {
                    val role = (el["role"] as? JsonPrimitive)?.contentOrNull
                    val wireType = (el["type"] as? JsonPrimitive)?.contentOrNull
                    val kind = when {
                        role == "developer" -> "DEVELOPER"
                        role == "system" -> "SYSTEM"
                        role == "assistant" -> "ASSISTANT_HISTORY"
                        role == "tool" || wireType in setOf("function_call", "function_call_output") -> "TOOL_HISTORY"
                        wireType == "reasoning" -> "REASONING"
                        wireType in setOf("input_image", "image_url", "input_audio", "input_file") -> "ATTACHMENT"
                        role == "user" -> "USER_HISTORY"
                        else -> type
                    }
                    add("object", kind)
                    for ((k,v) in el) {
                        field(k,kind,false)
                        walk(v,kind,k,level+1)
                    }
                    add("end-object", kind)
                }
                is JsonArray -> {
                    add("array",type)
                    el.forEach { walk(it,type,fieldName,level+1) }
                    add("end-array",type)
                }
                is JsonPrimitive -> {
                    val text = fieldName in setOf("instructions", "content", "text", "output", "arguments", "reasoning_content")
                    add("primitive:" + el.isString, type)
                    field(el.content, type, text && type != "ATTACHMENT")
                }
            }
        }
        body["instructions"]?.let { field("instructions","SYSTEM",false); walk(it,"SYSTEM","instructions",0) }
        val transcript = body["input"] ?: body["messages"]
        // No outer array end sentinel: appending new messages is an actual continuation.
        if (transcript is JsonArray) transcript.forEach { walk(it, "USER_HISTORY", null, 0) }
        else transcript?.let { walk(it, "USER_HISTORY", "content", 0) }
        // All non-dialogue/options fields, independent of their object order, are conservative
        // compatibility evidence. Stream/store don't change prompt content.
        val options = JsonObject(body.filterKeys { it !in setOf("input","messages","instructions","tools","stream","stream_options","store") }.toSortedMap())
        val tools = body["tools"]?.toString().orEmpty().takeIf { it.length <= 1_048_576 }?.let { hash(it) }
        val model = (body["model"] as? JsonPrimitive)?.contentOrNull ?: return null
        return Snapshot(routeHash, hash(model), "", segment, turn, units, chars = chars, tools = tools,
            options = hash(options.toString()), limited = limited || tools == null, route = route, mode = mode,
            eligibleEndpoints = eligibleEndpoints(body, route), exactInputs = exactInputItems(body, ::hash),
            explicitEndpoints = isExplicit(body))
    }
}
