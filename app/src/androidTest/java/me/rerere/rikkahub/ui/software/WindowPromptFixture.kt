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
    @Volatile private var targetWindowId: String? = null
    @Volatile private var targetMessageId: String? = null
    @Volatile private var phase = 0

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
        val request = messages.any { it["role"] == JsonPrimitive("user") && prompt in it.toString() }
        val offered = body["tools"]?.jsonArray.orEmpty().mapNotNull {
            it.jsonObject["function"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
        }.toSet()
        if (request && phase == 0) {
            require("infoset_tool_directory" in offered) {
                "Narration did not offer Tool Directory: $offered"
            }
            val hidden = setOf(
                "infoset_context_workbench",
                "model_routing",
                "project_context",
                "task_runtime_profile",
                "activity_journal",
                "infoset_settings",
                "window_timeline_visibility",
                "conversation_search",
                "conversation_read",
                "conversation_message_manage",
                "mailbox_write_letter",
                "mailbox_open_letter",
                "mailbox_query",
                "mailbox_export_opened",
                "mailbox_draft",
            )
            require(hidden.none { it in offered }) {
                "Hidden InfoSET tools leaked into Provider schema: ${offered.intersect(hidden)}"
            }
        }

        fun directory(
            action: String,
            toolName: String? = null,
            arguments: JsonObject? = null,
            query: String? = null,
            category: String? = null,
        ) = "infoset_tool_directory" to buildJsonObject {
            put("action", action)
            toolName?.let { put("tool_name", it) }
            arguments?.let { put("arguments", it) }
            query?.let { put("query", it) }
            category?.let { put("category", it) }
        }

        val call: Pair<String, JsonObject>? = when {
            !request -> null
            phase == 0 -> {
                phase = 1
                directory("catalog")
            }
            phase == 1 -> {
                val categories = requireNotNull(result).getValue("categories").jsonArray
                    .map { it.jsonObject.getValue("category").jsonPrimitive.content }
                    .toSet()
                check("settings_runtime" in categories)
                check("conversation_archive" in categories)
                phase = 2
                directory("search", query = "上下文插槽 context workbench")
            }
            phase == 2 -> {
                val matches = requireNotNull(result).getValue("matches").jsonArray.map { it.jsonObject }
                check(matches.any { it["tool_name"] == JsonPrimitive("infoset_context_workbench") })
                phase = 3
                directory("describe", toolName = "infoset_context_workbench")
            }
            phase == 3 -> {
                val described = requireNotNull(result)
                check(described["tool_name"] == JsonPrimitive("infoset_context_workbench"))
                check(described["parameters"] is JsonObject)
                phase = 4
                directory(
                    "execute",
                    "infoset_context_workbench",
                    buildJsonObject { put("action", "list") },
                )
            }
            phase == 4 -> {
                check(result?.get("status") == JsonPrimitive("listed"))
                check("version" in requireNotNull(result))
                phase = 5
                directory(
                    "execute",
                    "model_routing",
                    buildJsonObject {
                        put("operation", "CHAT")
                        put("action", "read")
                    },
                )
            }
            phase == 5 -> {
                check("policyVersion" in requireNotNull(result))
                check(result["operation"] == JsonPrimitive("CHAT"))
                phase = 6
                directory(
                    "execute",
                    "project_context",
                    buildJsonObject { put("action", "read") },
                )
            }
            phase == 6 -> {
                check("project" in requireNotNull(result))
                phase = 7
                directory(
                    "execute",
                    "task_runtime_profile",
                    buildJsonObject { put("action", "read") },
                )
            }
            phase == 7 -> {
                check("taskId" in requireNotNull(result))
                check("modelPool" in result)
                phase = 8
                directory("search", query = "搜索历史窗口 时间线 隐藏 fixtureworklog")
            }
            phase == 8 -> {
                val matches = requireNotNull(result).getValue("matches").jsonArray.map { it.jsonObject }
                check(matches.any { it["tool_name"] == JsonPrimitive("window_timeline_visibility") })
                phase = 9
                directory("describe", toolName = "window_timeline_visibility")
            }
            phase == 9 -> {
                check(requireNotNull(result)["tool_name"] == JsonPrimitive("window_timeline_visibility"))
                phase = 10
                directory(
                    "execute",
                    "window_timeline_visibility",
                    buildJsonObject {
                        put("action", "search")
                        put("query", "fixtureworklog")
                    },
                )
            }
            phase == 10 -> {
                val candidates = requireNotNull(result).getValue("windows").jsonArray.map { it.jsonObject }
                val match = candidates.single { it["title"] == JsonPrimitive("另一个测试窗口") }
                val id = match.getValue("id").jsonPrimitive.content
                targetWindowId = id
                phase = 11
                directory(
                    "execute",
                    "conversation_read",
                    buildJsonObject {
                        put("conversation_id", id)
                        put("offset", 0)
                        put("limit", 20)
                    },
                )
            }
            phase == 11 -> {
                val message = requireNotNull(result).getValue("messages").jsonArray
                    .map { it.jsonObject }
                    .single { "fixtureworklog" in it.toString() }
                val id = message.getValue("message_id").jsonPrimitive.content
                targetMessageId = id
                phase = 12
                directory(
                    "execute",
                    "conversation_message_manage",
                    buildJsonObject {
                        put("action", "inspect")
                        put("conversation_id", requireNotNull(targetWindowId))
                        put("message_id", id)
                    },
                )
            }
            phase == 12 -> {
                val inspected = requireNotNull(result).getValue("messages").jsonArray.single().jsonObject
                check(inspected["message_id"] == JsonPrimitive(requireNotNull(targetMessageId)))
                check("fixtureworklog" in inspected.toString())
                phase = 13
                directory(
                    "execute",
                    "window_timeline_visibility",
                    buildJsonObject {
                        put("action", "hide")
                        put("windowIds", JsonArray(listOf(JsonPrimitive(requireNotNull(targetWindowId)))))
                    },
                )
            }
            else -> {
                check(requireNotNull(result)["changed"] == JsonPrimitive(1) && result["timelineHidden"] == JsonPrimitive(true))
                phase = 14
                null
            }
        }
        if (call != null) require(call.first in offered) {
            "Narration did not offer required tool ${call.first}"
        }
        val message = buildJsonObject {
            put("role", "assistant")
            if (call == null) {
                put("content", if (request) finalText else "测试窗口")
            } else {
                put("tool_calls", buildJsonArray { add(buildJsonObject {
                    val callId = "fixture-directory-" + phase
                    put("id", callId)
                    put("type", "function")
                    put("function", buildJsonObject {
                        put("name", call.first)
                        put("arguments", call.second.toString())
                    })
                }) })
            }
        }
        return buildJsonObject {
            put("id", "fixture-completion"); put("object", "chat.completion"); put("created", 1); put("model", model.modelId)
            put("choices", buildJsonArray { add(buildJsonObject {
                put("index", 0); put("message", message); put("finish_reason", if (call == null) "stop" else "tool_calls")
            }) })
        }.toString()
    }

    override fun close() {
        listener.close()
        worker.join(1000)
    }
}
