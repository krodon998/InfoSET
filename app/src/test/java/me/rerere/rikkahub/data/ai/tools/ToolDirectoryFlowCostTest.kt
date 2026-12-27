package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.*
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.ContextComposer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Run this same fixture on both checkouts to isolate directory overhead. A scripted consumer
 * follows the advertised monthly route or falls back to one search and one describe. The three
 * target results are fixed. No model, network, user waiting, database or UI time is included.
 */
class ToolDirectoryFlowCostTest {
    private val model = Model(modelId = "fixture")
    private val user = listOf(UIMessage.user("从 GitHub 迁入十二封生活信"))
    private val pin = buildJsonObject {
        put("bindingId", "fixture")
        put("repository", "example/mail")
        put("branch", "test")
        put("revision", "a".repeat(40))
        put("path", "letters/manifest.json")
        put("blob", "b".repeat(40))
    }
    private val scan = JsonObject(pin + ("scanHash" to JsonPrimitive("f".repeat(64))))
    private val receipt =
        """{"status":"committed","total":12,"inserted":12,"existing":0,"verified":12,"failed":0,"operationId":"example","rollbackAvailable":true}"""
    private var builds = 0
    private val target =
        Tool(
            "historical_import_github",
            "批量迁入已绑定 GitHub 的生活信、未来信、旧动态。十二封生活信用 source=monthly_life_letters，discover 定位，scan 预检，import 自动核验。勿逐封读写。",
            parameters = {
                builds++
                InputSchema.Obj(
                    buildJsonObject {
                        put(
                            "action",
                            buildJsonObject {
                                put("type", "string")
                                put(
                                    "enum",
                                    JsonArray(
                                        listOf("discover", "scan", "import", "verify", "rollback")
                                            .map(::JsonPrimitive)
                                    ),
                                )
                            },
                        )
                        for (key in
                            listOf(
                                "source",
                                "bindingId",
                                "repository",
                                "query",
                                "revision",
                                "branch",
                                "path",
                                "blob",
                                "after",
                                "scanHash",
                                "operationId",
                            )) put(key, buildJsonObject { put("type", "string") })
                    },
                    listOf("action"),
                )
            },
            needsApproval = { it.jsonObject["action"] == JsonPrimitive("import") },
            execute = { args ->
                listOf(
                    UIMessagePart.Text(
                        when (args.jsonObject["action"]?.jsonPrimitive?.content) {
                            "discover" -> pin.toString()
                            "scan" -> scan.toString()
                            "import" -> receipt
                            else -> error("unplanned")
                        }
                    )
                )
            },
        )
    private val registry = listOf(target)

    private data class Measurement(
        val nanos: Long,
        val calls: Int,
        val bytes: Int,
        val estimated: Int,
        val schemas: Int,
    )

    private suspend fun sample(): Measurement {
        val chunks = mutableListOf<String>()
        builds = 0
        val start = System.nanoTime()
        val directory = toolDirectoryTool(registry, model)
        // Count both components of the real request: stable discovery contract and
        // the current-request workflow guidance, now emitted after raw history.
        val stableContract = directory.systemPrompt(model, user)
        val hint = directory.requestWorkflowPrompt(user)
        chunks += stableContract
        chunks += hint
        chunks += directory.description
        chunks +=
            Json.encodeToJsonElement(InputSchema.serializer(), directory.parameters()!!).toString()
        var calls = 0
        suspend fun issue(action: String, args: JsonObject? = null) {
            val req = buildJsonObject {
                put("action", action)
                if (action == "search") put("query", "GitHub 生活信")
                else put("tool_name", target.name)
                if (args != null) put("arguments", args)
            }
            check(directory.needsApproval(req) == (args?.get("action") == JsonPrimitive("import")))
            directory.executionPolicyFor(req)
            val result = (directory.execute(req).single() as UIMessagePart.Text).text
            chunks += req.toString()
            chunks += result
            calls++
        }
        if (!hint.contains("monthly_life_letters")) {
            issue("search")
            issue("describe")
        }
        issue(
            "execute",
            buildJsonObject {
                put("action", "discover")
                put("source", "monthly_life_letters")
                put("bindingId", "fixture")
            },
        )
        issue("execute", JsonObject(pin + ("action" to JsonPrimitive("scan"))))
        issue("execute", JsonObject(scan + ("action" to JsonPrimitive("import"))))
        check(chunks.last() == receipt)
        val elapsed = System.nanoTime() - start
        return Measurement(
            elapsed,
            calls,
            chunks.sumOf { it.toByteArray().size },
            chunks.sumOf { ContextComposer.estimateTextTokens(it) },
            builds,
        )
    }

    @Test
    fun monthlyDirectoryRequestBudget() = runBlocking {
        val first = sample()
        if (System.getProperty("infoset.profileDirectory") == "true") {
            repeat(500) { sample() }
            val times = List(3000) { sample().nanos }.sorted()
            println("InfoSET directory p50.ns=${times[1500]} p95.ns=${times[2850]}")
        }
        println("Directory fixture $first")
        assertEquals(3, first.calls)
        assertTrue(first.bytes < 3400)
        assertTrue(first.estimated < 900)
        assertEquals(1, first.schemas)
    }
}
