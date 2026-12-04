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
    @Volatile private var projectBatchReceipt: String? = null
    @Volatile private var activityPolicyReceipt: String? = null
    @Volatile private var safeSettingsReceipt: String? = null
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
            require(
                setOf(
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
                ).all { it in offered }
            ) {
                "Narration did not offer the complete maintenance tool set: $offered"
            }
        }

        val call: Pair<String, JsonObject>? = when {
            !request -> null
            phase == 0 -> {
                phase = 1
                "infoset_context_workbench" to buildJsonObject { put("action", "list") }
            }
            phase == 1 -> {
                check(result?.get("status") == JsonPrimitive("listed"))
                check("version" in requireNotNull(result))
                phase = 2
                "model_routing" to buildJsonObject {
                    put("operation", "CHAT")
                    put("action", "read")
                }
            }
            phase == 2 -> {
                check("policyVersion" in requireNotNull(result))
                check(result["operation"] == JsonPrimitive("CHAT"))
                phase = 3
                "project_context" to buildJsonObject { put("action", "read") }
            }
            phase == 3 -> {
                check("project" in requireNotNull(result))
                phase = 4
                "task_runtime_profile" to buildJsonObject { put("action", "read") }
            }
            phase == 4 -> {
                check("taskId" in requireNotNull(result))
                check("modelPool" in result)
                phase = 5
                "activity_journal" to buildJsonObject {
                    put("action", "update_policy")
                    put("maxActivitiesPerDay", 7)
                }
            }
            phase == 5 -> {
                val updated = requireNotNull(result)
                activityPolicyReceipt = updated.getValue("receipt").jsonPrimitive.content
                check(updated.getValue("policy").jsonObject["maxActivitiesPerDay"] == JsonPrimitive(7))
                phase = 6
                "activity_journal" to buildJsonObject {
                    put("action", "rollback_policy")
                    put("receipt", requireNotNull(activityPolicyReceipt))
                }
            }
            phase == 6 -> {
                check(requireNotNull(result)["action"] == JsonPrimitive("rollback_policy"))
                phase = 7
                "infoset_settings" to buildJsonObject {
                    put("action", "update")
                    put("patch", buildJsonObject {
                        put("assistant.enableTimeReminder", true)
                        put("assistant.timeReminderIntervalMinutes", 37)
                    })
                }
            }
            phase == 7 -> {
                val updated = requireNotNull(result)
                safeSettingsReceipt = updated.getValue("receipt").jsonPrimitive.content
                val values = updated.getValue("document").jsonObject.getValue("values").jsonObject
                check(values["assistant.enableTimeReminder"] == JsonPrimitive(true))
                check(values["assistant.timeReminderIntervalMinutes"] == JsonPrimitive(37))
                phase = 8
                "infoset_settings" to buildJsonObject {
                    put("action", "rollback")
                    put("receipt", requireNotNull(safeSettingsReceipt))
                }
            }
            phase == 8 -> {
                check(requireNotNull(result)["receipt"] == JsonPrimitive(requireNotNull(safeSettingsReceipt)))
                phase = 9
                "window_timeline_visibility" to buildJsonObject {
                    put("action", "search")
                    put("query", "fixtureworklog")
                }
            }
            phase == 9 -> {
                val candidates = requireNotNull(result).getValue("windows").jsonArray.map { it.jsonObject }
                val match = candidates.single { it["title"] == JsonPrimitive("另一个测试窗口") }
                val id = match.getValue("id").jsonPrimitive.content
                targetWindowId = id
                phase = 10
                "project_context" to buildJsonObject {
                    put("action", "batch")
                    put("changes", buildJsonArray {
                        add(buildJsonObject {
                            put("conversationId", id)
                            put("action", "patch")
                            put("projectId", "fixture-project")
                            put("currentTask", "verify-batch")
                        })
                    })
                }
            }
            phase == 10 -> {
                check(requireNotNull(result)["changed"] == JsonPrimitive(1))
                projectBatchReceipt = result.getValue("receipt").jsonPrimitive.content
                phase = 11
                "project_context" to buildJsonObject {
                    put("action", "batch_rollback")
                    put("receipt", requireNotNull(projectBatchReceipt))
                }
            }
            phase == 11 -> {
                check(requireNotNull(result)["restored"] == JsonPrimitive(1))
                phase = 12
                "conversation_read" to buildJsonObject {
                    put("conversation_id", requireNotNull(targetWindowId))
                    put("offset", 0)
                    put("limit", 20)
                }
            }
            phase == 12 -> {
                val message = requireNotNull(result).getValue("messages").jsonArray
                    .map { it.jsonObject }
                    .single { "fixtureworklog" in it.toString() }
                val id = message.getValue("message_id").jsonPrimitive.content
                targetMessageId = id
                phase = 13
                "conversation_message_manage" to buildJsonObject {
                    put("action", "inspect")
                    put("conversation_id", requireNotNull(targetWindowId))
                    put("message_id", id)
                }
            }
            phase == 13 -> {
                val inspected = requireNotNull(result).getValue("messages").jsonArray.single().jsonObject
                check(inspected["message_id"] == JsonPrimitive(requireNotNull(targetMessageId)))
                check("fixtureworklog" in inspected.toString())
                phase = 14
                "window_timeline_visibility" to buildJsonObject {
                    put("action", "hide")
                    put("windowIds", JsonArray(listOf(JsonPrimitive(requireNotNull(targetWindowId)))))
                }
            }
            else -> {
                check(requireNotNull(result)["changed"] == JsonPrimitive(1) && result["timelineHidden"] == JsonPrimitive(true))
                phase = 15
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
                    val callId = "fixture-" + when (call.first) {
                        "infoset_context_workbench" -> "context"
                        "model_routing" -> "routing"
                        "project_context" -> "project"
                        "task_runtime_profile" -> "runtime"
                        "conversation_read" -> "read"
                        "conversation_message_manage" -> "inspect"
                        "window_timeline_visibility" -> if (phase <= 6) "search" else "hide"
                        else -> "tool"
                    }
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
