package me.rerere.rikkahub.ui.pages.software.universe.events

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class PhenomenaSourceKind {
    CHANGE,
    TRACE,
    AUDIT,
    ATOM,
    UNKNOWN,
}

data class PhenomenaInspectorRoute(
    val sourceKind: PhenomenaSourceKind,
    val sourceId: String,
)

data class PhenomenaPresentation(
    val eventId: String,
    val kind: UniverseEventKind?,
    val kindLabel: String,
    val occurredAt: Long,
    val subjectLabel: String,
    val seen: Boolean,
    val summary: String,
    val facts: List<String>,
    val route: PhenomenaInspectorRoute,
    val technicalFacts: List<String>,
)

object PhenomenaReadModel {
    fun presentAll(
        events: List<UniverseEvent>,
        atomLabels: Map<String, String> = emptyMap(),
        galaxyLabels: Map<String, String> = emptyMap(),
    ): List<PhenomenaPresentation> =
        events
            .distinctBy { it.id }
            .sortedWith(compareByDescending<UniverseEvent> { it.occurredAt }.thenByDescending { it.id })
            .map { present(it, atomLabels, galaxyLabels) }

    fun present(
        event: UniverseEvent,
        atomLabels: Map<String, String> = emptyMap(),
        galaxyLabels: Map<String, String> = emptyMap(),
    ): PhenomenaPresentation {
        val kind = runCatching { UniverseEventKind.valueOf(event.kind) }.getOrNull()
        val payload = parsePayload(event.payloadJson)
        val subject = subjectLabel(event, payload, atomLabels, galaxyLabels)
        val facts = facts(kind, event, payload, atomLabels, galaxyLabels)
        return PhenomenaPresentation(
            eventId = event.id,
            kind = kind,
            kindLabel = kind.label(),
            occurredAt = event.occurredAt,
            subjectLabel = subject,
            seen = event.seenAt != null,
            summary = summary(kind, payload, subject, atomLabels, galaxyLabels),
            facts = facts,
            route = PhenomenaInspectorRoute(event.sourceKind.toSourceKind(), event.sourceId),
            technicalFacts = listOf("source id · ${event.sourceId}", "event id · ${event.id}"),
        )
    }

    private fun summary(
        kind: UniverseEventKind?,
        payload: JsonObject?,
        subject: String,
        atomLabels: Map<String, String>,
        galaxyLabels: Map<String, String>,
    ): String =
        when (kind) {
            UniverseEventKind.IGNITE -> "$subject 刚刚形成。"
            UniverseEventKind.STARBURST -> "同一来源新增 ${payload.int("count") ?: payload.array("atomIds").size} 条记忆。"
            UniverseEventKind.GALAXY_BORN -> "$subject 凝聚成了新的 Galaxy。"
            UniverseEventKind.CAPTURE -> "${payload.int("count") ?: payload.array("atomIds").size} 条漂流记忆进入了 $subject。"
            UniverseEventKind.COMET -> {
                val query = payload.string("query")?.takeIf(String::isNotBlank)
                if (query == null) "$subject 从沉睡中重新被想起。" else "$subject 因为“${query.take(60)}”重新被想起。"
            }
            UniverseEventKind.FLARE -> "$subject 最近被想起得更频繁。"
            UniverseEventKind.LENS -> {
                val a = payload.string("atomA")?.let(atomLabels::get) ?: subject
                val b = payload.string("atomB")?.let(atomLabels::get) ?: "另一条相关记忆"
                "因为 $b，于是想起 $a。"
            }
            UniverseEventKind.GALAXY_MERGE -> {
                val target = payload.string("targetGalaxyId")?.let(galaxyLabels::get) ?: subject
                "多个主题汇入了 $target。"
            }
            UniverseEventKind.GALAXY_SPLIT -> "$subject 分离出了新的主题。"
            UniverseEventKind.GALAXY_UNMERGE -> "一次 Galaxy 合并被撤回。"
            UniverseEventKind.GALAXY_UNSPLIT -> "一次 Galaxy 分离被撤回。"
            UniverseEventKind.ATOM_SPLIT -> "$subject 被拆成了几条更清晰的记忆。"
            UniverseEventKind.ATOM_MERGE -> "几条相关记忆合并成了 $subject。"
            UniverseEventKind.ANNIVERSARY -> {
                val years = payload.int("years") ?: 1
                "$years 年前的今天 · $subject"
            }
            null -> "发生了一次可回看的记忆天象。"
        }

    private fun facts(
        kind: UniverseEventKind?,
        event: UniverseEvent,
        payload: JsonObject?,
        atomLabels: Map<String, String>,
        galaxyLabels: Map<String, String>,
    ): List<String> = buildList {
        when (kind) {
            UniverseEventKind.IGNITE -> {
                payload.string("creatorType")?.takeIf(String::isNotBlank)?.let { add("形成来源：${creatorLabel(it)}") }
                payload.string("sourceKind")?.takeIf(String::isNotBlank)?.let { add("来源类型：$it") }
                payload.long("createdAt")?.let { add("创建时间：${formatTime(it)}") }
                payload.string("sourceRef")?.takeIf(String::isNotBlank)?.let { add("来源：${sourceLabel(it)}") }
            }
            UniverseEventKind.STARBURST -> {
                add("新增数量：${payload.int("count") ?: payload.array("atomIds").size}")
                payload.string("source")?.takeIf(String::isNotBlank)?.let { add("共同来源：${sourceLabel(it)}") }
            }
            UniverseEventKind.GALAXY_BORN -> {
                payload.string("actorKind")?.takeIf(String::isNotBlank)?.let { add("发起者：${actorLabel(it)}") }
                payload.string("reason")?.takeIf(String::isNotBlank)?.let { add("原因：$it") }
            }
            UniverseEventKind.CAPTURE -> {
                add("进入数量：${payload.int("count") ?: payload.array("atomIds").size}")
                val galaxies = payload.array("galaxyIds").map { galaxyLabels[it] ?: "Galaxy" }.distinct()
                if (galaxies.isNotEmpty()) add("进入：${galaxies.joinToString("、")}")
            }
            UniverseEventKind.COMET -> {
                payload.string("query")?.takeIf(String::isNotBlank)?.let { add("触发问题：${it.take(120)}") }
                payload.string("mode")?.takeIf(String::isNotBlank)?.let { add("Recall：${recallModeLabel(it)}") }
                payload.long("sourceTime")?.let { add("触发时间：${formatTime(it)}") }
            }
            UniverseEventKind.FLARE -> {
                payload.int("recentCount")?.let { add("最近 72 小时被想起 $it 次") }
                payload.double("baselineWeeklyAverage")?.let { add("此前周均：${"%.1f".format(it)} 次") }
            }
            UniverseEventKind.LENS -> {
                payload.string("atomA")?.let { add("被联想到：${atomLabels[it] ?: "相关记忆"}") }
                payload.string("atomB")?.let { add("直接线索：${atomLabels[it] ?: "相关记忆"}") }
                payload.double("relationScore")?.let { add("关系强度：${"%.2f".format(it)}") }
                payload.string("query")?.takeIf(String::isNotBlank)?.let { add("触发问题：${it.take(120)}") }
            }
            UniverseEventKind.GALAXY_MERGE -> {
                val sources = payload.array("sourceGalaxyIds").map { galaxyLabels[it] ?: "Galaxy" }
                if (sources.isNotEmpty()) add("来源：${sources.joinToString("、")}")
                payload.string("targetGalaxyId")?.let { add("汇入：${galaxyLabels[it] ?: "Galaxy"}") }
                payload.int("affectedCount")?.let { add("影响 $it 颗记忆星") }
            }
            UniverseEventKind.GALAXY_SPLIT -> {
                payload.string("sourceGalaxyId")?.let { add("来源：${galaxyLabels[it] ?: "Galaxy"}") }
                val children = payload.array("childGalaxyIds").map { galaxyLabels[it] ?: "Galaxy" }
                if (children.isNotEmpty()) add("形成：${children.joinToString("、")}")
                payload.int("affectedCount")?.let { add("影响 $it 颗记忆星") }
            }
            UniverseEventKind.GALAXY_UNMERGE,
            UniverseEventKind.GALAXY_UNSPLIT -> {
                payload.string("undoOfKind")?.takeIf(String::isNotBlank)?.let { add("撤回：${it.replace('_', ' ')}") }
                payload.string("reason")?.takeIf(String::isNotBlank)?.let { add("原因：$it") }
            }
            UniverseEventKind.ATOM_SPLIT -> {
                add("拆分结果：${payload.array("relatedAtomIds").size.coerceAtLeast(event.relatedIds().size)} 条")
                payload.string("actorId")?.takeIf(String::isNotBlank)?.let { add("执行者：$it") }
                payload.string("executionSource")?.takeIf(String::isNotBlank)?.let { add("执行来源：$it") }
            }
            UniverseEventKind.ATOM_MERGE -> {
                add("参与合并：${payload.array("relatedAtomIds").size.coerceAtLeast(event.relatedIds().size)} 条")
                payload.string("actorId")?.takeIf(String::isNotBlank)?.let { add("执行者：$it") }
                payload.string("executionSource")?.takeIf(String::isNotBlank)?.let { add("执行来源：$it") }
            }
            UniverseEventKind.ANNIVERSARY -> {
                payload.int("years")?.let { add("$it 年前的今天") }
                payload.long("occurredAt")?.let { add("原始发生时间：${formatTime(it)}") }
            }
            null -> add("事件详情仍可从来源记录查看。")
        }
    }

    private fun subjectLabel(
        event: UniverseEvent,
        payload: JsonObject?,
        atomLabels: Map<String, String>,
        galaxyLabels: Map<String, String>,
    ): String =
        when (event.subjectKind.uppercase()) {
            "ATOM" -> atomLabels[event.subjectId] ?: "记忆星"
            "GALAXY" -> galaxyLabels[event.subjectId] ?: "Galaxy"
            "SOURCE" -> payload.string("source")?.let(::sourceLabel) ?: "一组新记忆"
            else -> "记忆之宇"
        }

    private fun parsePayload(raw: String): JsonObject? =
        runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()

    private fun JsonObject?.string(key: String): String? =
        (this?.get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject?.int(key: String): Int? =
        (this?.get(key) as? JsonPrimitive)?.intOrNull

    private fun JsonObject?.long(key: String): Long? =
        (this?.get(key) as? JsonPrimitive)?.longOrNull

    private fun JsonObject?.double(key: String): Double? =
        (this?.get(key) as? JsonPrimitive)?.doubleOrNull

    private fun JsonObject?.array(key: String): List<String> =
        ((this?.get(key) as? JsonArray).orEmpty())
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    private fun UniverseEvent.relatedIds(): List<String> =
        runCatching {
            (Json.parseToJsonElement(relatedIdsJson) as? JsonArray)
                .orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }.getOrDefault(emptyList())

    private fun formatTime(value: Long): String =
        Instant.ofEpochMilli(value)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

    private fun String.toSourceKind(): PhenomenaSourceKind =
        when (uppercase()) {
            "CHANGE" -> PhenomenaSourceKind.CHANGE
            "TRACE" -> PhenomenaSourceKind.TRACE
            "AUDIT" -> PhenomenaSourceKind.AUDIT
            "ATOM" -> PhenomenaSourceKind.ATOM
            else -> PhenomenaSourceKind.UNKNOWN
        }

    private fun UniverseEventKind?.label(): String =
        when (this) {
            UniverseEventKind.IGNITE -> "点燃"
            UniverseEventKind.STARBURST -> "星暴"
            UniverseEventKind.GALAXY_BORN -> "Galaxy 凝聚"
            UniverseEventKind.CAPTURE -> "捕获"
            UniverseEventKind.COMET -> "彗星回归"
            UniverseEventKind.FLARE -> "恒星耀斑"
            UniverseEventKind.LENS -> "引力透镜"
            UniverseEventKind.GALAXY_MERGE -> "Galaxy 并合"
            UniverseEventKind.GALAXY_SPLIT -> "潮汐分离"
            UniverseEventKind.GALAXY_UNMERGE -> "Galaxy 分开"
            UniverseEventKind.GALAXY_UNSPLIT -> "Galaxy 重新合拢"
            UniverseEventKind.ATOM_SPLIT -> "潮汐瓦解"
            UniverseEventKind.ATOM_MERGE -> "恒星并合"
            UniverseEventKind.ANNIVERSARY -> "周年"
            null -> "记忆天象"
        }

    private fun recallModeLabel(raw: String): String =
        when (raw.uppercase()) {
            "PASSIVE_SURFACE" -> "浮现"
            "ACTIVE_RECALL" -> "Aire 主动回想"
            else -> raw.replace('_', ' ')
        }

    private fun creatorLabel(raw: String): String =
        when (raw.uppercase()) {
            "BACKGROUND_CONSOLIDATION" -> "后台整理"
            "MARKDOWN" -> "Markdown 导入"
            "CHAT_SOURCE" -> "聊天来源"
            else -> raw.replace('_', ' ')
        }

    private fun actorLabel(raw: String): String =
        when (raw.uppercase()) {
            "USER" -> "隐"
            "AIRE" -> "Aire"
            "AUTO" -> "后台整理"
            else -> raw
        }

    private fun sourceLabel(raw: String): String =
        when {
            raw.startsWith("chat:") -> "一次聊天"
            raw.startsWith("markdown:") -> "Markdown"
            else -> raw
        }
}
