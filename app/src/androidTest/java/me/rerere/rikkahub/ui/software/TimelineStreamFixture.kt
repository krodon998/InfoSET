package me.rerere.rikkahub.ui.software

import java.io.BufferedInputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting

/** Real streaming HTTP provider confined to loopback; no credential or outside request. */
internal class TimelineStreamFixture : Closeable {
    private val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    val model = Model(modelId = "timeline-stream-fixture")
    val provider = ProviderSetting.OpenAI(name = "Timeline loopback", models = listOf(model),
        baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "fixture")
    val requests = AtomicInteger()
    @Volatile var failure: Throwable? = null
        private set
    private val worker = thread(isDaemon = true, name = "timeline-stream-fixture") {
        try {
            while (!listener.isClosed) listener.accept().use { socket ->
                socket.soTimeout = 15_000
                val input = socket.getInputStream().buffered()
                require(line(input).startsWith("POST /v1/chat/completions "))
                val headers = generateSequence { line(input).takeIf { it.isNotEmpty() } }
                    .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                val bytes = ByteArray(headers.getValue("content-length").toInt())
                java.io.DataInputStream(input).readFully(bytes)
                val body = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
                require(body["stream"]?.jsonPrimitive?.boolean == true)
                val turn = requests.incrementAndGet()
                require(turn <= 2)
                val out = socket.getOutputStream()
                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".toByteArray())
                fun emit(content: String, stop: Boolean = false) {
                    val json = buildJsonObject {
                        put("id", "timeline-$turn")
                        put("object", "chat.completion.chunk")
                        put("created", 1738368000)
                        put("model", model.modelId)
                        putJsonArray("choices") {
                            addJsonObject {
                                put("index", 0)
                                putJsonObject("delta") { put("role", "assistant"); put("content", content) }
                                put("finish_reason", if (stop) JsonPrimitive("stop") else JsonNull)
                            }
                        }
                    }
                    out.write("data: $json\n\n".toByteArray()); out.flush()
                }
                repeat(8) { n ->
                    emit("第 $turn 轮，真实流片 $n。 " + "延展正文。".repeat(n % 3) + "\n")
                    Thread.sleep(190)
                }
                emit("结束-$turn", stop = true)
                out.write("data: [DONE]\n\n".toByteArray()); out.flush()
            }
        } catch (e: Exception) {
            if (!listener.isClosed) failure = e
        }
    }
    private fun line(input: BufferedInputStream): String = buildString {
        while (true) {
            val ch = input.read()
            require(ch >= 0 && length < 8192)
            if (ch == 10) break
            if (ch != 13) append(ch.toChar())
        }
    }
    override fun close() { listener.close() }
}
