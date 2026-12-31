package me.rerere.rikkahub.data.runtime

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.runtime.SolBridgeProtocol.*
import me.rerere.workspace.ssh.SshConnectionConfig

/**
 * One instance per recall. Call from a serial UI owner. Only blocking IO runs off that dispatcher.
 * Treat cancellation or failure as a stopped turn. Never forward that draft to a second provider.
 */
internal class SolBridgeSession(
    private val current: () -> Owner,
    private val connect: () -> SolBridgeLink,
) {
    constructor(current: () -> Owner, destination: SshConnectionConfig) :
        this(current, { SolBridgeLink.open(destination) })

    private val protocol = SolBridgeProtocol()
    private val owner = current()
    private var link: SolBridgeLink? = null
    private var scope: String? = null
    private var retired = false

    val state get() = protocol.state
    val failure get() = protocol.failure
    fun route(): Route = protocol.route(current())

    fun animationFinished() {
        scope?.let(protocol::animationFinished)
    }

    suspend fun open(instructions: String, tools: List<JsonObject> = emptyList()) {
        check(!retired && scope == null && current() == owner)
        val frame = protocol.start(owner, instructions, tools)
        scope = frame.getValue("scope").jsonPrimitive.content
        exchange(90_000) {
            var opened: SolBridgeLink? = null
            try {
                runInterruptible(Dispatchers.IO) { opened = connect() }
                ensureActive()
                link = checkNotNull(opened)
                opened = null
            } finally {
                opened?.let { release(it) }
            }
            write(frame)
            repeat(2) { index ->
                val input = read()
                val expected = if (index == 0) "starting" else "ready"
                val event = protocol.receive(current(), input)
                if (event != Event.Changed || state == State.ERROR ||
                    input["event"]?.jsonPrimitive?.content != expected) throw IOException("Sol unavailable")
            }
        }
    }

    suspend fun send(
        text: String,
        context: Map<String, String> = emptyMap(),
        authorizeAndExecute: suspend (Owner, Event.Tool) -> String? = { _, _ -> null },
    ): Answer {
        val command = protocol.send(current(), text, context)
        return exchange(180_000) {
            write(command)
            var answer: Answer? = null
            while (answer == null) {
                val input = read()
                when (val event = protocol.receive(current(), input)) {
                    is Event.Reply -> answer = event.answer
                    is Event.Tool -> {
                        val output = authorizeAndExecute(owner, event)
                        ensureActive()
                        val result = protocol.toolResult(current(), checkNotNull(scope), event.callId, output)
                        write(result)
                        if (output == null) throw IOException("Sol tool denied")
                    }
                    Event.Changed -> throw IOException("Sol turn stopped")
                    Event.Ignored -> Unit
                }
            }
            answer
        }
    }

    private suspend fun <T> exchange(timeout: Long, work: suspend () -> T): T {
        try {
            return withTimeout(timeout) { work() }
        } catch (failure: Throwable) {
            scope?.let(protocol::disconnected)
            val old = link
            link = null
            if (old != null) release(old)
            throw failure
        }
    }

    private fun ensureActive() {
        if (retired || current() != owner) throw IOException("Sol session changed")
    }

    private suspend fun write(frame: JsonObject) {
        ensureActive()
        val active = checkNotNull(link)
        runInterruptible(Dispatchers.IO) { active.write(frame) }
    }

    private suspend fun read(): JsonObject {
        ensureActive()
        val active = checkNotNull(link)
        return runInterruptible(Dispatchers.IO) { active.read() }.also { ensureActive() }
    }

    /** Detach before suspending. EOF closes the host even during a pending tool request. */
    suspend fun close() {
        retired = true
        protocol.close()
        scope = null
        val old = link
        link = null
        if (old != null) release(old)
    }

    private suspend fun release(old: SolBridgeLink) {
        withContext(NonCancellable + Dispatchers.IO) { old.close() }
    }
}
