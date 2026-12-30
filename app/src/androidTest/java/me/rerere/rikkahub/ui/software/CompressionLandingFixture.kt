package me.rerere.rikkahub.ui.software

import java.io.BufferedInputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting

/** Actual Chat and compression requests share a loopback server, with a separate
 * bound channel delaying the summary while a real second Chat turn completes. */
internal class CompressionLandingFixture : Closeable {
    private val server = ServerSocket(0, 6, InetAddress.getByName("127.0.0.1"))
    val model = Model(modelId = "checkpoint-flight-fixture")
    val provider = ProviderSetting.OpenAI(name = "Checkpoint local fixture", models = listOf(model),
        baseUrl = "http://127.0.0.1:${server.localPort}/v1", apiKey = "fixture")
    val compressions = AtomicInteger()
    val chats = AtomicInteger()
    val summaryRequested = CountDownLatch(1)
    val releaseSummary = CountDownLatch(1)
    @Volatile var failure: Throwable? = null
        private set
    val summary = buildString {
        append(me.rerere.rikkahub.data.ai.SUMMARY_MARKER)
        me.rerere.rikkahub.data.ai.summarySections.forEachIndexed { index, section ->
            append("\n## ").append(section).append("\n合成摘要：真实边界之前的消息已保留 ").append(index)
        }
    }
    val firstReply = "此前片段的末尾"
    val secondReply = "后一轮回复的开头\n" + (1..24).joinToString("\n") { "持续新消息 $it" }
    private val runner = thread(isDaemon = true, name = "checkpoint-fixture") {
        try {
            while (!server.isClosed) {
                val socket = server.accept()
                thread(isDaemon = true, name = "checkpoint-fixture-request") {
                    try {
                        socket.use {
                            it.soTimeout = 25_000
                            val input = it.getInputStream().buffered()
                            require(line(input).startsWith("POST /v1/chat/completions "))
                            val headers = generateSequence { line(input).takeIf { it.isNotEmpty() } }
                                .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                            val body = ByteArray(headers.getValue("content-length").toInt())
                            java.io.DataInputStream(input).readFully(body)
                            val payload = Json.parseToJsonElement(body.decodeToString()).jsonObject
                            val messages = payload.getValue("messages").jsonArray
                            val isSummary = messages.toString().contains("Configured summary length target")
                            val text: String
                            val tokens: Int
                            if (isSummary) {
                                require(compressions.incrementAndGet() == 1)
                                summaryRequested.countDown()
                                require(releaseSummary.await(35, TimeUnit.SECONDS))
                                text = summary
                                tokens = 200
                            } else {
                                val turn = chats.incrementAndGet()
                                require(turn in 1..2)
                                text = if (turn == 1) firstReply else secondReply
                                tokens = if (turn == 1) 12_000 else 50
                            }
                            val result = buildJsonObject {
                                put("id", "local-${compressions.get()}-${chats.get()}")
                                put("object", "chat.completion")
                                put("created", 1_738_368_000)
                                put("model", model.modelId)
                                putJsonArray("choices") {
                                    addJsonObject {
                                        put("index", 0)
                                        putJsonObject("message") { put("role", "assistant"); put("content", text) }
                                        put("finish_reason", "stop")
                                    }
                                }
                                putJsonObject("usage") {
                                    put("prompt_tokens", tokens)
                                    put("completion_tokens", 20)
                                    put("total_tokens", tokens + 20)
                                }
                            }.toString().toByteArray()
                            val output = it.getOutputStream()
                            output.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${result.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            output.write(result); output.flush()
                        }
                    } catch (e: Exception) {
                        if (!server.isClosed) failure = e
                    }
                }
            }
        } catch (e: Exception) {
            if (!server.isClosed) failure = e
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
    override fun close() { releaseSummary.countDown(); server.close() }
}
