package me.rerere.rikkahub.data.runtime

import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.runtime.SolBridgeProtocol.*

/** Offline JVM executable. Compile in the same module as SolBridgeProtocol. */
fun main(args: Array<String>) {
    val host = ProcessBuilder(args.single(), "-B", "-u", "fixture.py")
        .redirectError(ProcessBuilder.Redirect.INHERIT).start()
    val watchdog = Thread {
        if (!host.waitFor(20, TimeUnit.SECONDS)) host.destroyForcibly()
    }
    watchdog.isDaemon = true
    watchdog.start()
    try {
        val reader = host.inputStream.bufferedReader(Charsets.UTF_8)
        val writer = host.outputStream.bufferedWriter(Charsets.UTF_8)
        fun send(frame: JsonObject) {
            writer.write(frame.toString() + "\n")
            writer.flush()
        }
        val owner = Owner("subscription", "a", "c", "b")
        val protocol = SolBridgeProtocol()
        fun next(): Event {
            val line = checkNotNull(reader.readLine()) { "Unexpected end of bridge stream" }
            return protocol.receive(owner, Json.parseToJsonElement(line).jsonObject)
        }
        val spec = buildJsonObject {
            put("type", "function")
            put("name", "infoset_fixture")
        }
        val start = protocol.start(owner, "Synthetic profile", listOf(spec))
        val scope = start.getValue("scope").jsonPrimitive.content
        send(start)
        check(next() == Event.Changed && next() == Event.Changed)
        check(protocol.route(owner) == Route.BLOCKED)
        protocol.animationFinished(scope)
        val first = protocol.send(owner, "第一句", mapOf("recentRaw" to "首轮原文"))
        send(first)
        val tool = next() as Event.Tool
        check(tool.name == "infoset_fixture" && tool.arguments["topic"] == JsonPrimitive("测试"))
        val exact = "  词 🌊\n**保留格式**\n"
        send(protocol.toolResult(owner, scope, tool.callId, exact))
        val answer = (next() as Event.Reply).answer
        check(answer.text == exact && answer.toolCallIds == listOf(tool.callId))
        send(first)
        check(next() == Event.Ignored)
        send(protocol.send(owner, "第二句", mapOf("retrievedMemory" to "本轮召回")))
        val second = (next() as Event.Reply).answer
        check(second.text == exact && second.toolCallIds.isEmpty())
        check(answer.threadId == second.threadId && answer.turnId != second.turnId)
        send(checkNotNull(protocol.close()))
        check(protocol.route(owner) == Route.DEFAULT)
        check(next() == Event.Ignored)
        check(reader.readLine() == null && host.waitFor() == 0)
        println("PASS Kotlin <-> Python JSONL, two turns, scoped tool, exact reply, replay and close")
    } finally {
        host.destroyForcibly()
    }
}
