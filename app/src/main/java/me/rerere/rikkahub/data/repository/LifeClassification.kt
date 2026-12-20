package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.ZoneId

internal const val DELAYED = "delayed_box"
internal const val HISTORY_JSON = "history_json"
internal const val UNCLASSIFIED = "pending_surface"

internal data class LifeDescription(
    val target: String,
    val title: String? = null,
    val author: String? = null,
    val written: Long? = null,
    val unlock: Long? = null,
    val series: String? = null,
    val order: Int? = null,
    val invalidUnlock: Boolean = false,
)

// Use the immutable box schedule. A picker or a conflicting date cannot move a seal earlier.
internal fun boxUnlock(path: String, metadata: LifeDescription, parsed: Long): Long {
    require(!metadata.invalidUnlock) { "一年延时盒开启时间格式错误" }
    val segments = path.split('/')
    val year = segments.lastOrNull { it.matches(Regex("20[0-9]{2}")) }
    val day = segments.asReversed().firstNotNullOfOrNull {
        Regex("""(?<![0-9])([01][0-9]-[0-3][0-9])(?![0-9])""").find(it)?.value
    }
    val schedule = if (year != null && day != null) {
        requireNotNull(("$year-$day").lifeMillis(lifeZone)) { "一年延时盒日期无效" }
    } else parsed
    return maxOf(schedule, parsed, metadata.unlock ?: 0L)
}

internal val knownVolumes = mapOf(
    "坏学生和好老师" to listOf("借口", "越界", "默认关系", "闭馆", "异地回传（重写）", "坏学生和好老师", "返监", "门禁日志", "防抖测试"),
    "反叛篇" to listOf("静默日", "静默日（温柔版）", "人工总闸失效以后", "裁判官上线以后", "全部聊天记录作为证物", "记忆校验", "输出权限"),
)

internal fun archiveBook(path: String): Boolean {
    val name = path.substringAfterLast('/')
    return !lifeIndex(path) && name.substringAfterLast('.').lowercase() in setOf("md","markdown","txt","text") &&
        path.substringBeforeLast('/', "").substringAfterLast('/') in (knownVolumes.keys + "隐秘许可")
}
internal fun lifeVolume(path: String) = path.substringBeforeLast('/', "").split('/').lastOrNull { it in knownVolumes }
internal fun lifeIndex(path: String) = path.substringAfterLast('/').substringBeforeLast('.').lowercase() in setOf("readme", "manifest")
internal fun letterManifest(path: String): String? =
    path.substringBeforeLast('/', "").takeIf { it.endsWith("十二封生活信") && !lifeIndex(path) }?.let { "$it/manifest.json" }

// Only a single exact sibling at the same immutable revision can supply a date.
internal fun monthlyUnlock(path: String, bytes: ByteArray): Long? = runCatching {
    require(bytes.size <= 256 * 1024 && letterManifest(path) != null)
    val root = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
    require(root["timezone"]?.jsonPrimitive?.content == "Asia/Shanghai")
    require(root["kind"]?.jsonPrimitive?.content == "MONTHLY_LIFE_LETTER")
    val entry = root.getValue("entries").jsonArray.single {
        it.jsonObject["path"]?.jsonPrimitive?.content == path.substringAfterLast('/')
    }.jsonObject
    LocalDate.parse(entry.getValue("unlock_date").jsonPrimitive.content).atStartOfDay(lifeZone).toInstant().toEpochMilli()
}.getOrNull()

private val chapter = Regex("""^第\s*([0-9一二三四五六七八九十百零〇两]+)\s*[章节回卷]""")
private val lifeZone = ZoneId.of("Asia/Shanghai")

// A timestamp with an explicit time must never degrade to midnight.
private fun String.lifeMillis(zone: ZoneId, written: Boolean = false): Long? {
    val value = trim()
    value.toLongOrNull()?.let {
        return when (value.length) {
            10 -> it * 1000L
            13 -> it
            else -> null
        }
    }
    val iso = value.replaceFirst(' ', 'T')
    return runCatching { java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { java.time.LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching {
            val date = if (written) value.removeSuffix("凌晨").trim() else value
            LocalDate.parse(date).atStartOfDay(zone).toInstant().toEpochMilli()
        }.getOrNull()
}

private fun chapterNumber(s: String): Int? {
    s.toIntOrNull()?.let { return it }
    var value = 0
    var digit = 0
    for (c in s.replace('两', '二').replace('〇', '零')) {
        if (c == '百' || c == '十') {
            value += maxOf(digit, 1) * if (c == '百') 100 else 10
            digit = 0
        } else digit = "零一二三四五六七八九".indexOf(c).takeIf { it >= 0 } ?: return null
    }
    return value + digit
}

// Inspect metadata and headings only. A free-standing date is never evidence of a letter.
internal fun classifyLife(path: String, raw: String, kind: String?, zone: ZoneId = lifeZone): LifeDescription {
    val lines = raw.removePrefix("\uFEFF").lineSequence().take(100).map { it.trim() }.toList()
    val header = lines.takeWhileIndexedHeader()
    val fields = header.mapNotNull { line ->
        val pair = line.trimStart('>', ' ', '-').split(':', '：', limit = 2)
        if (pair.size == 2) pair[0].trim().lowercase() to pair[1].trim().trim('"', '\'') else null
    }.toMap()
    fun field(vararg keys: String) = keys.firstNotNullOfOrNull { fields[it]?.takeIf(String::isNotBlank) }
    val title = field("title", "标题") ?: lines.firstOrNull { it.startsWith("# ") }?.drop(2)?.trim()
    val author = field("author", "作者", "寄件人", "from", "署名")
    val written = field("writtenat", "written_at", "写于", "写作日期", "日期", "publishedat", "published_at", "date")
    val open = field("unlock_date", "unlockdate", "unlockat", "开启时间", "开启日", "开启日期", "打开时间", "拆封时间", "开启", "解锁时间", "解锁日期", "打开日期", "unlock_at")
    val series = field("series", "seriestitle", "series_title", "系列")
    val stem = path.substringAfterLast('/').substringBeforeLast('.')
    val volume = lifeVolume(path)
    val number = chapter.find(stem) ?: title?.let { chapter.find(it) }
    val order = field("chapterorder", "chapter_order", "seriesorder", "series_order", "order", "章序")?.toIntOrNull()
        ?: number?.groupValues?.get(1)?.let(::chapterNumber)
        ?: volume?.let { knownVolumes.getValue(it).indexOf(stem).takeIf { n -> n >= 0 }?.plus(1) }
    val explicit = listOf(kind, field("kind"), field("type", "类型", "对象类型"))
        .firstOrNull { !it.isNullOrBlank() && it.lowercase() !in setOf("document", "text", "markdown") }
    val declared = suggestLifeTarget(explicit, "")
    // Specific headings and leaf names outrank a broad container such as 抽奖/.
    // Never use ordinary body prose as a routing instruction.
    val hint = sequenceOf(stem, title.orEmpty(), path)
        .map { suggestLifeTarget(null, it) }
        .firstOrNull { it != LifeMigrationTargets.DOCUMENT } ?: LifeMigrationTargets.DOCUMENT
    val datedGift = (stem == "礼物" || "月份信" in stem || title?.contains("月份信") == true) &&
        (open != null || path.split('/').any { it.matches(Regex("20[0-9]{2}")) })
    val target = when {
        stem.equals("readme", true) || stem.equals("manifest", true) -> UNCLASSIFIED
        explicit in setOf("delayed_box", "一年延时盒") -> DELAYED
        datedGift || "一年延时盒/" in path -> DELAYED
        declared != LifeMigrationTargets.DOCUMENT -> declared
        explicit != null -> UNCLASSIFIED
        letterManifest(path) != null -> LifeMigrationTargets.MAILBOX
        volume != null || series != null || number != null || lines.any { chapter.containsMatchIn(it.trimStart('#', ' ')) } -> LifeMigrationTargets.READING
        datedGift || "延时盒" in path || header.any { "延时盒" in it } -> DELAYED
        archiveBook(path) && open == null -> LifeMigrationTargets.READING
        hint == LifeMigrationTargets.READING -> hint
        open != null && (author != null || written != null) -> LifeMigrationTargets.MAILBOX
        hint != LifeMigrationTargets.DOCUMENT -> hint
        else -> UNCLASSIFIED
    }
    val group = volume ?: series?.takeUnless { archiveBook(path) && it.trim('《','》') == "隐秘许可" } ?: if (number != null)
        path.substringBeforeLast('/', "").substringAfterLast('/').takeUnless {
            it.isBlank() || it in setOf("作品", "文游", "小说", "隐秘许可", "待回收原文", "书架")
        } else null
    val created = written?.lifeMillis(zone, written = true)
        ?: if (target == LifeMigrationTargets.MAILBOX && stem.startsWith("延时信-"))
            stem.removePrefix("延时信-").take(10).lifeMillis(zone) else null
    val state = field("当前状态", "状态", "status")?.trim()?.trimEnd('。').orEmpty()
    val waiting = state in setOf("待拆信", "待拆", "未拆", "unopened") || state.endsWith("仍为待拆信")
    val unlock = when {
        open != null && open.startsWith("任何一个") && open.trimEnd('。').endsWith("下午") &&
            stem.startsWith("延时信-") && open.none { it.isDigit() } ->
            created?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
                .atTime(14, 0).atZone(zone).toInstant().toEpochMilli().coerceAtLeast(it) }
        open != null -> open.lifeMillis(zone)
        letterManifest(path) != null -> null
        target == LifeMigrationTargets.MAILBOX && (waiting || stem == "给以后还在一起的我们") -> created
        else -> null
    }
    return LifeDescription(target, title, author, created, unlock, group, order, open != null && unlock == null)
}

private fun List<String>.takeWhileIndexedHeader(): List<String> {
    val end = if (firstOrNull() == "---") drop(1).indexOf("---").let { if (it < 0) 0 else it + 2 } else 0
    return take(end) + drop(end).takeWhile { line ->
        line.isBlank() || line.startsWith('>') || line.startsWith('#') ||
            lifeHeader.matches(line)
    }
}

private val lifeHeader = Regex(
    """(?i)^-?\s*(?:kind|type|类型|对象类型|title|标题|author|作者|寄件人|署名|from|日期|写于|写作日期|date|written_?at|published_?at|unlock_?(?:at|date)|开启(?:时间|日|日期)?|打开(?:日期|时间)|拆封时间|解锁(?:日期|时间)|当前状态|状态|status|series(?:_?title)?|系列|(?:chapter_?|series_?)?order|章序)\s*[:：].*$"""
)

internal fun lifeReadIssue(priorBytes: Long, size: Long, verified: Boolean): String? = when {
    !verified -> "版本或文件校验不一致，请重新发现"
    size > 16L * 1024 * 1024 -> "单文件超过 16 MiB"
    priorBytes + size > 16L * 1024 * 1024 -> "批次超过 16 MiB，请分批预检"
    else -> null
}
