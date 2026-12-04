package me.rerere.rikkahub.ui.software

import java.io.BufferedInputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting

/** A loopback-only provider. The hide call must use the ID returned by the app's own search. */
internal class WindowPromptFixture : Closeable {
    val prompt = "把含有 fixtureworklog 的工作窗口从时间线隐藏"
    val finalText = "验收样本已从时间线隐藏"
    private val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    val model = Model(modelId = "fixture-chat", abilities = listOf(ModelAbility.TOOL))
    val provider = ProviderSetting.OpenAI(name = "Loopback fixture", models = listOf(model),
        baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
    @Volatile var failure: Throwable? = null
        private set

    private val worker = thread(isDaemon = true, name = "window-prompt-fixture") {
        try {
            while (!listener.isClosed) listener.accept().use { socket ->
                socket.soTimeout = 15_000
                val input = socket.getInputStream().buffered()
                require(line(input).startsWith("POST /v1/chat/completions "))
                val headers = generateSequence { line(input).takeIf { it.isNotEmpty() } }
                    .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                val size = headers.getValue("content-length").toInt()
                require(size in 1..8_388_608)
                val bytes = ByteArray(size)
                java.io.DataInputStream(input).readFully(bytes)
                val payload = respond(Json.parseToJsonElement(bytes.decodeToString()).jsonObject).toByteArray()
                val output = socket.getOutputStream()
                output.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                output.write(payload)
                output.flush()
            }
        } catch (error: Exception) {
            if (!listener.isClosed) failure = error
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

    private fun respond(body: JsonObject): String {
        val messages = body.getValue("messages").jsonArray.map { it.jsonObject }
        val receipt = messages.lastOrNull { it["role"] == JsonPrimitive("tool") }
        val last = receipt?.get("content")?.let {
            if (it is JsonPrimitive) it.content else it.jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content
        }
        val result = last?.let { Json.parseToJsonElement(it).jsonObject }
        val name = "window_timeline_visibility"
        val request = messages.any { it["role"] == JsonPrimitive("user") && prompt in it.toString() }
        val command = when {
            !request -> null
            result == null -> buildJsonObject { put("action", "search"); put("query", "fixtureworklog") }
            "windows" in result -> buildJsonObject {
                val candidates = result.getValue("windows").jsonArray.map { it.jsonObject }
                // The current chat also mentions the query, so select the imported work window by its verified title.
                val match = candidates.single { it["title"] == JsonPrimitive("另一个测试窗口") }
                put("action", "hide"); put("windowIds", JsonArray(listOf(match.getValue("id"))))
            }
            else -> {
                check(result["changed"] == JsonPrimitive(1) && result["timelineHidden"] == JsonPrimitive(true))
                null
            }
        }
        if (command != null) require(body["tools"]?.jsonArray?.any {
            it.jsonObject["function"]?.jsonObject?.get("name") == JsonPrimitive(name)
        } == true) { "Narration did not offer the window tool" }
        val message = buildJsonObject {
            put("role", "assistant")
            if (command == null) put("content", if (request) finalText else "测试窗口")
            else put("tool_calls", buildJsonArray { add(buildJsonObject {
                put("id", if (result == null) "fixture-search" else "fixture-hide"); put("type", "function")
                put("function", buildJsonObject { put("name", name); put("arguments", command.toString()) })
            }) })
        }
        return buildJsonObject {
            put("id", "fixture-completion"); put("object", "chat.completion"); put("created", 1); put("model", model.modelId)
            put("choices", buildJsonArray { add(buildJsonObject {
                put("index", 0); put("message", message); put("finish_reason", if (command == null) "stop" else "tool_calls")
            }) })
        }.toString()
    }

    override fun close() {
        listener.close()
        worker.join(1000)
    }
}
