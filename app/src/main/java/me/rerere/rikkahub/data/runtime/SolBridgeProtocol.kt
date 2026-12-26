package me.rerere.rikkahub.data.runtime

import java.util.UUID
import kotlinx.serialization.json.*

/** Single-owner state machine. The transport must be authenticated before passing it any frames. */
internal class SolBridgeProtocol {
    enum class State { OFF, STARTING, ACTIVE, ERROR }
    enum class Failure { CONNECTION, ACCOUNT, LIMIT, MODEL, TOOL, TIMEOUT, INVALID, UNAVAILABLE }
    enum class Route { DEFAULT, BLOCKED, SOL }

    data class Owner(val account: String, val assistant: String, val conversation: String, val branch: String)
    data class Answer(
        val text: String,
        val threadId: String,
        val turnId: String,
        val provider: String,
        val threadModel: String,
        val receivedAtMs: Long,
        val toolCallIds: List<String>,
    )

    sealed interface Event {
        data object Ignored : Event
        data object Changed : Event
        data class Reply(val answer: Answer) : Event
        // Dispatch through the existing permission checks only. Never run arguments as local commands.
        data class Tool(val name: String, val arguments: JsonObject, val callId: String) : Event
    }

    var state = State.OFF
        private set
    var failure: Failure? = null
        private set
    private var owner: Owner? = null
    private var scope: String? = null
    private var thread: String? = null
    private var animated = false
    private var request: String? = null
    private var pending: String? = null
    private var tools = emptySet<String>()
    private val calls = linkedSetOf<String>()
    private val turns = mutableSetOf<String>()

    fun route(current: Owner): Route = when {
        state == State.OFF -> Route.DEFAULT
        current == owner && state == State.ACTIVE && request == null -> Route.SOL
        else -> Route.BLOCKED
    }

    fun start(current: Owner, instructions: String, permitted: List<JsonObject> = emptyList()): JsonObject {
        check(state == State.OFF)
        require(instructions.toByteArray().size <= 65536)
        val names = permitted.map { it.string("name") }
        require(names.distinct().size == names.size && names.all { it.startsWith("infoset_") })
        tools = names.toSet()
        owner = current
        scope = UUID.randomUUID().toString()
        state = State.STARTING
        return frame("open") {
            put("instructions", instructions)
            put("tools", JsonArray(permitted))
        }
    }

    /** Both callbacks are scoped, including when reduced motion completes immediately. */
    fun animationFinished(session: String) {
        if (scope != session || state != State.STARTING) return
        animated = true
        activate()
    }

    private fun activate() {
        if (animated && thread != null && state == State.STARTING) state = State.ACTIVE
    }

    fun send(current: Owner, text: String, context: Map<String, String> = emptyMap()): JsonObject {
        check(route(current) == Route.SOL)
        require(text.isNotBlank())
        require(context.keys.all { it == "retrievedMemory" || it == "runtimeState" ||
            (turns.isEmpty() && (it == "memorySummary" || it == "recentRaw")) })
        val id = UUID.randomUUID().toString()
        val command = frame("send") {
            put("requestId", id)
            put("text", text)
            put("context", JsonObject(context.mapValues { JsonPrimitive(it.value) }))
        }
        require(command.toString().toByteArray().size < 524288)
        calls.clear()
        request = id
        return command
    }

    fun receive(current: Owner, input: JsonObject): Event {
        if (state == State.OFF || state == State.ERROR) return Event.Ignored
        return try {
            if (scope != input.string("scope")) return Event.Ignored
            if (owner != current) return fail(Failure.ACCOUNT)
            when (input.string("event")) {
                "error" -> return fail(when (input.string("reason")) {
                    "ACCOUNT_CHANGED", "ACCOUNT_UNKNOWN", "SUBSCRIPTION_REQUIRED" -> Failure.ACCOUNT
                    "CREDIT_POLICY_UNKNOWN", "LIMIT_OR_UNKNOWN", "LIMIT_REACHED" -> Failure.LIMIT
                    "MODEL_CHANGED", "MODEL_UNAVAILABLE", "SESSION_CHANGED" -> Failure.MODEL
                    "TOOL_TIMEOUT", "TIMEOUT" -> Failure.TIMEOUT
                    "TOOL_FAILED", "TOOL_NOT_ALLOWED", "TOOL_DENIED", "NO_TOOL_ISOLATION" -> Failure.TOOL
                    "DISCONNECTED" -> Failure.CONNECTION
                    else -> Failure.UNAVAILABLE
                })
                "starting" -> check(state == State.STARTING)
                "ready" -> {
                    check(state == State.STARTING && thread == null)
                    if (input.string("model") != MODEL) return fail(Failure.MODEL)
                    thread = input.string("threadId")
                    activate()
                }
                "tool", "final" -> {
                    check(state == State.ACTIVE)
                    if (request != input.string("requestId")) return Event.Ignored
                    check(pending == null)
                    if (input.string("event") == "tool") {
                        val name = input.string("name")
                        val call = input.string("callId")
                        check(name in tools && calls.size < 8 && calls.add(call))
                        pending = call
                        return Event.Tool(name, input.getValue("arguments").jsonObject, call)
                    }
                    check(thread == input.string("threadId"))
                    if (input.string("threadModel") != MODEL || input.string("provider") != "openai") {
                        return fail(Failure.MODEL)
                    }
                    val turn = input.string("turnId")
                    check(turns.add(turn))
                    val traces = input.getValue("toolCallIds").jsonArray.map { it.jsonPrimitive.content }
                    check(traces == calls.toList())
                    val stamp = input.getValue("receivedAtMs").jsonPrimitive.long
                    check(stamp > 0)
                    val answer = Answer(input.string("text"), checkNotNull(thread), turn, "openai", MODEL, stamp, traces)
                    request = null
                    return Event.Reply(answer)
                }
                else -> return fail()
            }
            Event.Changed
        } catch (_: Exception) {
            fail()
        }
    }

    /** Null means denied. Only return output the app already authorized for this exact call. */
    fun toolResult(current: Owner, session: String, callId: String, output: String?): JsonObject {
        check(owner == current && session == scope && state == State.ACTIVE && pending == callId)
        require(output == null || output.toByteArray().size <= 65536)
        pending = null
        return frame("toolResult") {
            put("requestId", checkNotNull(request))
            put("callId", callId)
            put("approved", output != null)
            if (output != null) put("text", output)
        }.also { if (output == null) fail(Failure.TOOL) }
    }

    fun disconnected(session: String) {
        if (session == scope && state != State.ERROR) fail(Failure.CONNECTION)
    }

    private fun fail(reason: Failure = Failure.INVALID): Event {
        failure = reason
        state = State.ERROR
        request = null
        pending = null
        return Event.Changed
    }

    /** Detach immediately. A late response from the old pipe cannot become a default-Brain bubble. */
    fun close(): JsonObject? {
        if (scope == null) return null
        val command = frame("close") {}
        state = State.OFF
        failure = null
        scope = null
        owner = null
        thread = null
        animated = false
        request = null
        pending = null
        tools = emptySet()
        calls.clear()
        turns.clear()
        return command
    }

    private fun frame(action: String, block: JsonObjectBuilder.() -> Unit) = buildJsonObject {
        put("action", action)
        put("scope", checkNotNull(scope))
        block()
    }

    private fun JsonObject.string(key: String): String =
        getValue(key).jsonPrimitive.let { check(it.isString && it.content.isNotBlank()); it.content }

    private companion object {
        const val MODEL = "gpt-5.6-sol"
    }
}
