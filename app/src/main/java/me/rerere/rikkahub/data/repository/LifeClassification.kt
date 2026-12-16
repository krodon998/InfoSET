package me.rerere.rikkahub.data.repository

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
)

private val chapter = Regex("""^第\s*([0-9一二三四五六七八九十百零〇两]+)\s*[章节回卷]""")
private val day = Regex("""\d{4}-\d{2}-\d{2}""")
private fun String.dayMillis(): Long? = day.find(this)?.value?.let {
    runCatching { LocalDate.parse(it).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli() }.getOrNull()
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
internal fun classifyLife(path: String, raw: String, kind: String?): LifeDescription {
    val lines = raw.removePrefix("\uFEFF").lineSequence().take(100).map { it.trim() }.toList()
    val header = lines.takeWhileIndexedHeader()
    val fields = header.mapNotNull { line ->
        val pair = line.trimStart('>', ' ', '-').split(':', '：', limit = 2)
        if (pair.size == 2) pair[0].trim().lowercase() to pair[1].trim().trim('"', '\'') else null
    }.toMap()
    fun field(vararg keys: String) = keys.firstNotNullOfOrNull { fields[it]?.takeIf(String::isNotBlank) }
    val title = field("title", "标题") ?: lines.firstOrNull { it.startsWith("# ") }?.drop(2)?.trim()
    val author = field("author", "作者", "寄件人", "from", "署名")
    val written = field("writtenat", "写于", "写作日期", "日期", "publishedat", "date")
    val open = field("unlockat", "开启时间", "开启日", "开启日期", "打开时间", "拆封时间", "开启", "解锁时间")
    val series = field("series", "seriestitle", "系列")
    val stem = path.substringAfterLast('/').substringBeforeLast('.')
    val number = chapter.find(stem) ?: title?.let { chapter.find(it) }
    val order = field("chapterorder", "seriesorder", "order", "章序")?.toIntOrNull()
        ?: number?.groupValues?.get(1)?.let(::chapterNumber)
    val explicit = kind ?: field("kind", "type", "类型")
    val declared = suggestLifeTarget(explicit, "")
    val hint = suggestLifeTarget(null, path)
    val target = when {
        stem.equals("readme", true) || stem.equals("manifest", true) -> UNCLASSIFIED
        explicit in setOf("delayed_box", "一年延时盒") -> DELAYED
        declared != LifeMigrationTargets.DOCUMENT -> declared
        explicit != null -> UNCLASSIFIED
        series != null || number != null || lines.any { chapter.containsMatchIn(it.trimStart('#', ' ')) } -> LifeMigrationTargets.READING
        hint == LifeMigrationTargets.READING -> hint
        "延时盒" in path || header.any { "延时盒" in it } -> DELAYED
        open != null && (author != null || written != null) -> LifeMigrationTargets.MAILBOX
        hint != LifeMigrationTargets.DOCUMENT -> hint
        else -> UNCLASSIFIED
    }
    val group = series ?: if (number != null) path.substringBeforeLast('/', "").substringAfterLast('/').ifBlank { null } else null
    return LifeDescription(target, title, author, written?.toLongOrNull() ?: written?.dayMillis(),
        open?.toLongOrNull() ?: open?.dayMillis(), group, order)
}

private fun List<String>.takeWhileIndexedHeader(): List<String> {
    val end = if (firstOrNull() == "---") drop(1).indexOf("---").let { if (it < 0) 0 else it + 2 } else 0
    return take(end) + drop(end).takeWhile { it.isBlank() || it.startsWith('>') || it.startsWith('#') }
}
