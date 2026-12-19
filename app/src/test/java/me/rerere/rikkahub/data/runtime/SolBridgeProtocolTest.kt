package me.rerere.rikkahub.data.runtime

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import me.rerere.rikkahub.data.runtime.SolBridgeProtocol.*

class SolBridgeProtocolTest {
    private val owner = Owner("account", "assistant", "thread", "branch")
    private val bridge = SolBridgeProtocol()
    private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content
    private fun ready(scope: String) = buildJsonObject {
        put("scope", scope)
        put("event", "ready")
        put("model", "gpt-5.6-sol")
        put("threadId", "session")
    }

    private fun activate(): String {
        val scope = bridge.start(owner, "").value("scope")
        bridge.animationFinished(scope)
        assertEquals(Route.BLOCKED, bridge.route(owner))
        bridge.receive(owner, ready(scope))
        return scope
    }

    private fun reply(command: JsonObject, model: String = "gpt-5.6-sol") = buildJsonObject {
        put("event", "final")
        put("scope", command.value("scope"))
        put("requestId", command.value("requestId"))
        put("threadId", "session")
        put("turnId", command.value("requestId"))
        put("threadModel", model)
        put("provider", "openai")
        put("receivedAtMs", 10L)
        put("toolCallIds", JsonArray(emptyList()))
        put("text", "  原文\n")
    }

    @Test fun animationAndSessionCanFinishInEitherOrder() {
        assertEquals(Route.DEFAULT, bridge.route(owner))
        val start = bridge.start(owner, "identity")
        assertFalse("text" in start)
        val scope = start.value("scope")
        bridge.receive(owner, ready(scope))
        assertEquals(Route.BLOCKED, bridge.route(owner))
        bridge.animationFinished(scope)
        assertEquals(Route.SOL, bridge.route(owner))
        val first = bridge.send(owner, "第一句", mapOf("recentRaw" to "上下文"))
        assertEquals("第一句", first.value("text"))
        assertEquals(Route.BLOCKED, bridge.route(owner))
        val answer = bridge.receive(owner, reply(first)) as Event.Reply
        assertEquals("  原文\n", answer.answer.text)
        assertEquals(Event.Ignored, bridge.receive(owner, reply(first)))
        assertTrue(runCatching { bridge.send(owner, "第二句", mapOf("recentRaw" to "重复")) }.isFailure)
        val close = requireNotNull(bridge.close())
        assertEquals(setOf("action", "scope"), close.keys)
        assertEquals(Route.DEFAULT, bridge.route(owner))
    }

    @Test fun staleCallbacksCannotReopenOrPublish() {
        val old = activate()
        val request = bridge.send(owner, "question")
        bridge.close()
        val fresh = bridge.start(owner, "").value("scope")
        assertNotEquals(old, fresh)
        bridge.animationFinished(old)
        bridge.receive(owner, ready(fresh))
        bridge.disconnected(old)
        assertEquals(Event.Ignored, bridge.receive(owner, reply(request)))
        assertEquals(Route.BLOCKED, bridge.route(owner))
        bridge.animationFinished(fresh)
        assertEquals(Route.SOL, bridge.route(owner))
    }

    @Test fun mismatchedModelAndAccountNeverFallBack() {
        activate()
        assertEquals(Route.BLOCKED, bridge.route(owner.copy(branch = "other")))
        assertEquals(Route.BLOCKED, bridge.route(owner.copy(account = "other")))
        val question = bridge.send(owner, "q")
        bridge.receive(owner, reply(question, "other"))
        assertEquals(State.ERROR, bridge.state)
        assertEquals(Route.BLOCKED, bridge.route(owner))
        bridge.close()
        activate()
        val another = bridge.send(owner, "q")
        bridge.receive(owner.copy(assistant = "other"), reply(another))
        assertEquals(State.ERROR, bridge.state)
    }

    @Test fun toolsRequireAnExplicitScopedResult() {
        val spec = buildJsonObject { put("name", "infoset_fixture"); put("type", "function") }
        val scope = bridge.start(owner, "", listOf(spec)).value("scope")
        bridge.animationFinished(scope)
        bridge.receive(owner, ready(scope))
        val request = bridge.send(owner, "q")
        val call = buildJsonObject {
            put("scope", scope)
            put("requestId", request.value("requestId"))
            put("event", "tool")
            put("callId", "c")
            put("name", "infoset_fixture")
            put("arguments", buildJsonObject {})
        }
        assertTrue(bridge.receive(owner, call) is Event.Tool)
        assertTrue(runCatching { bridge.toolResult(owner, "foreign", "c", "sensitive") }.isFailure)
        assertFalse(bridge.toolResult(owner, scope, "c", null).getValue("approved").jsonPrimitive.boolean)
        assertEquals(State.ERROR, bridge.state)
        assertEquals(Route.BLOCKED, bridge.route(owner))
    }

    @Test fun reportsOnlyKnownReasonsAndRetainsThemAfterDisconnect() {
        for ((raw, expected) in mapOf(
            "LIMIT_OR_UNKNOWN" to Failure.LIMIT,
            "MODEL_UNAVAILABLE" to Failure.MODEL,
            "ACCOUNT_CHANGED" to Failure.ACCOUNT,
            "TOOL_TIMEOUT" to Failure.TIMEOUT,
            "arbitrary provider text" to Failure.UNAVAILABLE,
        )) {
            val id = activate()
            val frame = buildJsonObject {
                put("event", "error")
                put("scope", id)
                put("reason", raw)
            }
            bridge.receive(owner, frame)
            bridge.disconnected(id)
            assertEquals(expected, bridge.failure)
            assertEquals(Route.BLOCKED, bridge.route(owner))
            bridge.close()
            assertNull(bridge.failure)
        }
    }

    @Test fun aRetiredOwnerCannotInvalidateANewSession() {
        val old = activate()
        bridge.close()
        val nextOwner = owner.copy(account = "new")
        val fresh = bridge.start(nextOwner, "").value("scope")
        assertEquals(Event.Ignored, bridge.receive(owner, ready(old)))
        bridge.animationFinished(fresh)
        bridge.receive(nextOwner, ready(fresh))
        assertEquals(Route.SOL, bridge.route(nextOwner))
        bridge.disconnected(fresh)
        assertEquals(Failure.CONNECTION, bridge.failure)
        assertEquals(Route.BLOCKED, bridge.route(nextOwner))
    }
}
