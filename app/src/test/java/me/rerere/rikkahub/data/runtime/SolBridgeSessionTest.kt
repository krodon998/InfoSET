package me.rerere.rikkahub.data.runtime

import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.runtime.SolBridgeProtocol.*
import org.junit.Assert.*
import org.junit.Test

class SolBridgeSessionTest {
    private var owner = Owner("a","b","c","d")
    private val input = PipedInputStream()
    private val peer = PipedOutputStream(input)
    private val sent = ByteArrayOutputStream()
    private val session = SolBridgeSession({ owner }) { SolBridgeLink(input, sent, peer) }
    private suspend fun command(index: Int): JsonObject = withTimeout(3000) {
        while (sent.toString("UTF-8").count { it == '\n' } <= index) delay(1)
        Json.parseToJsonElement(sent.toString("UTF-8").lines()[index]).jsonObject
    }

    private suspend fun emit(event: String, index: Int = 0) {
        val cmd = command(index)
        val message = buildJsonObject {
            put("scope", cmd.getValue("scope"))
            put("event", event)
            put("threadId", "thread")
            put("model", "gpt-5.6-sol")
            if (index > 0) put("requestId", cmd.getValue("requestId"))
            if (event == "tool") {
                put("name", "infoset_test")
                put("arguments", buildJsonObject {})
                put("callId", "call")
            }
        }
        peer.write((message.toString() + "\n").toByteArray())
        peer.flush()
    }

    private suspend fun start() = coroutineScope {
        val task = launch { session.open("", listOf(buildJsonObject {
            put("name", "infoset_test")
            put("type", "function")
        })) }
        emit("starting")
        emit("ready")
        task.join()
        assertEquals(Route.BLOCKED, session.route())
        session.animationFinished()
        assertEquals(Route.SOL, session.route())
    }

    @Test(timeout = 8000) fun detachInterruptsReadWithoutAnotherTurn() = runBlocking {
        start()
        val turn = async { runCatching { session.send("hello") } }
        command(1)
        session.close()
        assertTrue(turn.await().isFailure)
        assertEquals(Route.DEFAULT, session.route())
        assertEquals(2, sent.toString("UTF-8").count { it == '\n' })
    }

    @Test(timeout = 8000) fun changedOwnerNeverReturnsToolOutput() = runBlocking {
        start()
        val turn = async {
            runCatching {
                session.send("hello") { _, _ ->
                    owner = owner.copy(account = "changed")
                    "private output"
                }
            }
        }
        emit("tool", 1)
        assertTrue(turn.await().isFailure)
        assertEquals(Route.BLOCKED, session.route())
        assertFalse(sent.toString("UTF-8").contains("private output"))
        assertEquals(2, sent.toString("UTF-8").count { it == '\n' })
        session.close()
    }
}
