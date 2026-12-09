package me.rerere.rikkahub.data.memory.universe.analyzer

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.ai.backgroundTextGenerationParams
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.enabledModelCandidates
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.ln
import kotlin.uuid.Uuid

data class GalaxyNameSuggestion(
    val name: String,
    val description: String?,
    val usedModel: Boolean,
)

data class GalaxyNamingFact(
    val id: String,
    val statement: String,
    val tags: List<String> = emptyList(),
    val topic: String? = null,
    val people: List<String> = emptyList(),
)

class GalaxyNamer(
    private val runtime: RuntimeModelExecutor?,
    private val settingsStore: SettingsStore?,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    suspend fun name(
        memoryId: String,
        proposalId: String,
        members: List<GalaxyNamingFact>,
        now: Long,
    ): GalaxyNameSuggestion {
        val settings = settingsStore?.awaitLoaded()
        val executor = runtime
        if (
            executor != null &&
                settings != null &&
                settings.enabledModelCandidates(ModelOperation.MEMORY_ORGANIZE).isNotEmpty()
        ) {
            try {
                val checkpoint = "memory-galaxy-name:$proposalId"
                val generated =
                    executor.executeSingleStep(
                        taskId = checkpoint,
                        operation = ModelOperation.MEMORY_ORGANIZE,
                        checkpointRef = checkpoint,
                        usageTag = UsageTag(UsageSource.MEMORY),
                        request = { prepared ->
                            val params =
                                backgroundTextGenerationParams(
                                    prepared.model,
                                    Uuid.random(),
                                    settings.memoryModelReasoningLevel,
                                )
                            executor.annotateAttempt(prepared.attempt.id, params)
                            val prompt =
                                buildString {
                                    appendLine("为下面这些长期记忆命名一个记忆星系。")
                                    appendLine("只输出 JSON：{\"name\":\"简短名称\",\"description\":\"一句说明\"}。")
                                    appendLine("不要输出 id、坐标、Markdown 或额外解释。")
                                    appendLine()
                                    members.sortedBy { it.id }.forEach { atom ->
                                        append("- ")
                                        appendLine(atom.statement.take(1200))
                                    }
                                }
                            prepared.provider.generateText(
                                providerSetting = prepared.providerSetting,
                                messages = listOf(UIMessage.user(prompt)),
                                params = params,
                            ).message.toText()
                        },
                    )
                parse(generated)?.let { return it.copy(usedModel = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Model naming is optional. Deterministic fallback below keeps BIRTH acceptable.
            }
        }
        return fallback(members, now)
    }

    private fun parse(raw: String): GalaxyNameSuggestion? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj = runCatching { json.parseToJsonElement(raw.substring(start, end + 1)).jsonObject }.getOrNull()
            ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val description =
            obj["description"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        return GalaxyNameSuggestion(name.take(80), description?.take(240), usedModel = false)
    }

    companion object {
        fun fallback(
            members: List<GalaxyNamingFact>,
            now: Long,
        ): GalaxyNameSuggestion {
            val tag = highestIdf(members.map { it.tags })
            val topic = highestIdf(members.map { listOfNotNull(it.topic) })
            val person = highestIdf(members.map { it.people })
            val subject = tag ?: topic ?: person
            val date =
                Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate().toString()
            val name = subject?.take(80) ?: "未命名星系 · $date"
            val description = subject?.let { "围绕「$it」形成的长期记忆主题。" }
            return GalaxyNameSuggestion(name, description, usedModel = false)
        }

        private fun highestIdf(documents: List<List<String>>): String? {
            if (documents.isEmpty()) return null
            val normalized =
                documents.map { values ->
                    values.asSequence()
                        .map(String::trim)
                        .filter(String::isNotEmpty)
                        .distinct()
                        .toList()
                }
            val total = normalized.size
            val counts = mutableMapOf<String, Int>()
            normalized.forEach { values -> values.forEach { counts[it] = (counts[it] ?: 0) + 1 } }
            return counts.entries
                .map { (value, count) ->
                    val idf = ln((total + 1.0) / (count + 1.0))
                    value to idf
                }
                .filter { it.second > 0.0 }
                .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
                .firstOrNull()
                ?.first
        }
    }
}
