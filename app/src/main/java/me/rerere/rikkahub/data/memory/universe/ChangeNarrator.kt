package me.rerere.rikkahub.data.memory.universe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity

internal data class ChangeNarration(
    val headline: String,
    val actorLabel: String,
    val executionSource: String,
    val basisLines: List<String>,
)

internal object ChangeNarrator {
    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

    fun narrate(
        change: MemoryGalaxyChangeEntity,
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
    ): ChangeNarration {
        val actor = actorLabel(change.actorKind)
        val tail =
            when (change.kind.uppercase()) {
                "CREATE" -> "建立了${quoted(createdNames(before, after).firstOrNull() ?: primaryName(before, after))}"
                "RENAME" -> {
                    val pair = renamed(before, after)
                    if (pair != null) {
                        "把${quoted(pair.first)}改名为${quoted(pair.second)}"
                    } else {
                        "修改了${quoted(primaryName(before, after))}的名字"
                    }
                }
                "DESCRIBE" -> "修改了${quoted(primaryName(before, after))}的说明"
                "VISUAL" -> "调整了${quoted(primaryName(before, after))}的外观"
                "LOCK" -> {
                    val galaxy = changedGalaxy(before, after)
                    "把${quoted(galaxy?.name)}设为${lockLabel(galaxy?.lockLevel)}"
                }
                "UNLOCK" -> "解除了${quoted(primaryName(before, after))}的结构锁定"
                "ARCHIVE" -> "归档了${quoted(statusChangedName(before, after, "ARCHIVED"))}"
                "RESTORE" -> "恢复了${quoted(statusChangedName(before, after, "ACTIVE"))}"
                "REVIEW_KEEP" -> "保留了待整理 Galaxy ${quoted(statusChangedName(before, after, "ACTIVE"))}"
                "ASSIGN" -> {
                    val added = membershipDiff(before, after).first
                    "给${quoted(
                        membershipTargetName(before, after, added.firstOrNull()?.galaxyId)
                    )}加入了 ${added.map { it.atomId }.distinct().size} 颗星"
                }
                "UNASSIGN" -> {
                    val removed = membershipDiff(before, after).second
                    "从${quoted(
                        membershipTargetName(before, after, removed.firstOrNull()?.galaxyId)
                    )}移出了 ${removed.map { it.atomId }.distinct().size} 颗星"
                }
                "SET_ANCHOR" -> {
                    val target =
                        after.memberships.firstOrNull { current ->
                            current.role == "ANCHOR" &&
                                before.memberships.none {
                                    it.atomId == current.atomId &&
                                        it.galaxyId == current.galaxyId &&
                                        it.role == "ANCHOR"
                                }
                        }
                    "把 1 颗星的主归属设为${quoted(membershipTargetName(before, after, target?.galaxyId))}"
                }
                "MERGE" -> mergeTail(before, after)
                "SPLIT" -> splitTail(before, after, retired = true)
                "SPIN_OFF" -> splitTail(before, after, retired = false)
                "FOLLOW_ATOM_ID" -> {
                    val diff = membershipDiff(before, after)
                    val count = (diff.first.map { it.atomId } + diff.second.map { it.atomId }).distinct().size
                    "把 ${count.coerceAtLeast(change.affectedAtomCount)} 颗星的 Galaxy 归属跟到了新的记忆记录"
                }
                "ACCEPT_PROPOSAL" -> "接受了一条整理提议"
                "REJECT_PROPOSAL" -> "拒绝了一条整理提议"
                "SYNC_CONFLICT" -> "发现了一处同步待核对"
                "SYNC_RESOLVE" -> "解决了一处同步差异"
                "UNDO" -> "撤销了一次 Galaxy 变化"
                "MIGRATION" -> "完成了一次记忆之宇结构升级"
                else -> "完成了一次 Galaxy 调整"
            }
        return ChangeNarration(
            headline = actor + tail,
            actorLabel = actor,
            executionSource = executionSource(change.actorKind, change.basisJson),
            basisLines = basisLines(change.basisJson),
        )
    }

    private fun actorLabel(kind: String): String =
        when (kind.uppercase()) {
            "USER" -> "隐"
            "AIRE" -> "Aire"
            "AUTO" -> "后台整理"
            "MIGRATION" -> "系统升级"
            "SYNC" -> "另一台设备 / 同步"
            "SYSTEM" -> "系统"
            else -> "记忆之宇"
        }

    private fun executionSource(
        actorKind: String,
        basisJson: String?,
    ): String =
        when (actorKind.uppercase()) {
            "USER" -> "在记忆之宇中"
            "AIRE" -> "在聊天中"
            "AUTO" -> {
                val via = basisObject(basisJson)?.get("via").stringValue()
                when (via?.lowercase()) {
                    "consolidation" -> "后台整理"
                    "analyzer" -> "分析器"
                    else -> "后台任务"
                }
            }
            "MIGRATION" -> "系统升级"
            "SYNC" -> "同步"
            "SYSTEM" -> "系统任务"
            else -> "记忆之宇"
        }

    private fun mergeTail(
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
    ): String {
        val sources =
            after.galaxies
                .filter {
                    it.status == "MERGED" &&
                        before.galaxies.any { old -> old.id == it.id && old.status != "MERGED" }
                }
        val targetId = sources.firstOrNull()?.redirectToId
        val target =
            after.galaxies.firstOrNull { it.id == targetId } ?: before.galaxies.firstOrNull { it.id == targetId }
        val sourceText =
            sources.map { it.name }.distinct().joinToString("、").takeIf { it.isNotBlank() }
                ?: primaryName(before, after)
        return "把${quoted(sourceText)}并入了${quoted(target?.name ?: primaryName(before, after))}"
    }

    private fun splitTail(
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
        retired: Boolean,
    ): String {
        val beforeIds = before.galaxies.mapTo(hashSetOf()) { it.id }
        val children = after.galaxies.filter { it.id !in beforeIds }
        val source =
            if (retired) {
                after.galaxies.firstOrNull { it.status == "SPLIT" }?.name
            } else {
                before.galaxies.firstOrNull()?.name
            } ?: primaryName(before, after)
        return if (retired) {
            "把${quoted(source)}拆成了 ${children.size.coerceAtLeast(2)} 个 Galaxy"
        } else {
            "从${quoted(source)}分出了 ${children.size.coerceAtLeast(1)} 个新 Galaxy"
        }
    }

    private fun createdNames(
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
    ): List<String> {
        val oldIds = before.galaxies.mapTo(hashSetOf()) { it.id }
        return after.galaxies.filter { it.id !in oldIds }.map { it.name }
    }

    private fun renamed(
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
    ): Pair<String, String>? {
        val old = before.galaxies.associateBy { it.id }
        return after.galaxies.firstNotNullOfOrNull { current ->
            old[current.id]
                ?.takeIf { it.name != current.name }
                ?.let { it.name to current.name }
        }
    }

    private fun changedGalaxy(
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
    ): MemoryGalaxyEntity? {
        val old = before.galaxies.associateBy { it.id }
        return after.galaxies.firstOrNull { current -> old[current.id] != current }
            ?: after.galaxies.firstOrNull()
            ?: before.galaxies.firstOrNull()
    }

    private fun statusChangedName(
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
        newStatus: String,
    ): String? {
        val old = before.galaxies.associateBy { it.id }
        return after.galaxies.firstOrNull { current ->
            current.status == newStatus && old[current.id]?.status != newStatus
        }?.name ?: primaryName(before, after)
    }

    private fun primaryName(
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
    ): String? = changedGalaxy(before, after)?.name

    private fun membershipTargetName(
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
        galaxyId: String?,
    ): String? =
        (after.galaxies + before.galaxies)
            .firstOrNull { it.id == galaxyId }
            ?.name ?: primaryName(before, after)

    private fun membershipDiff(
        before: GalaxyChangeSnapshot,
        after: GalaxyChangeSnapshot,
    ): Pair<List<MemoryGalaxyMembershipEntity>, List<MemoryGalaxyMembershipEntity>> {
        val old = before.memberships.associateBy { it.galaxyId to it.atomId }
        val current = after.memberships.associateBy { it.galaxyId to it.atomId }
        val added = current.filter { (key, value) -> old[key] != value }.values.toList()
        val removed = old.filter { (key, value) -> current[key] != value }.values.toList()
        return added to removed
    }

    private fun lockLabel(level: String?): String =
        when (level) {
            "FIXED" -> "固定结构"
            "CONFIRM" -> "需要确认"
            else -> "开放整理"
        }

    private fun quoted(value: String?): String =
        value?.takeIf { it.isNotBlank() }?.let { "「$it」" } ?: "这个 Galaxy"

    private fun basisLines(raw: String?): List<String> {
        val root = basisObject(raw) ?: return emptyList()
        val nested =
            root["analysis_basis"]?.let { value ->
                when (value) {
                    is JsonObject -> value
                    is JsonPrimitive -> parseObject(value.content)
                    else -> null
                }
            }
        val source = nested ?: root
        return buildList {
            source.intValue("substantiveSize", "substantive_size")?.let { add("有效记忆 $it 条") }
            source.intValue("distinctSources", "distinct_sources")?.let { add("来自 $it 个来源") }
            source.intValue("distinctDays", "distinct_days")?.let { add("分布在 $it 个日期") }
            source.intValue("spanDays", "span_days")?.let { add("时间跨度 $it 天") }
            source.intValue("observedSpanDays", "observed_span_days")?.let { add("已持续观察 $it 天") }
            source.doubleValue("cohesion")?.let { add("内部关联度 ${percent(it)}") }
            source.doubleValue("affinity")?.let { add("归属亲和度 ${percent(it)}") }
            source.doubleValue("affinityRatio", "affinity_ratio")?.let { add("亲和优势 ${percent(it)}") }
            source.doubleValue("overlap")?.let { add("成员重叠 ${percent(it)}") }
            source.doubleValue("crossAffinity", "cross_affinity")?.let { add("跨 Galaxy 关联度 ${percent(it)}") }
            source.doubleValue("similarity")?.let { add("内容相似度 ${percent(it)}") }
            source.intValue("runsObserved", "runs_observed")?.let { add("连续观察 $it 次") }
        }
    }

    private fun percent(value: Double): String =
        "${(value.coerceIn(0.0, 1.0) * 100.0).toInt()}%"

    private fun basisObject(raw: String?): JsonObject? =
        raw?.takeIf { it.isNotBlank() }?.let(::parseObject)

    private fun parseObject(raw: String): JsonObject? =
        runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

    private fun JsonElement?.stringValue(): String? =
        (this as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

    private fun JsonObject.intValue(vararg keys: String): Int? =
        keys.firstNotNullOfOrNull { key -> (get(key) as? JsonPrimitive)?.content?.toIntOrNull() }

    private fun JsonObject.doubleValue(vararg keys: String): Double? =
        keys.firstNotNullOfOrNull { key -> (get(key) as? JsonPrimitive)?.content?.toDoubleOrNull() }
}
