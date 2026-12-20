package me.rerere.rikkahub.data.repository

import java.time.LocalDate
import java.time.ZoneId
import me.rerere.rikkahub.data.ai.tools.findForbiddenMemoryContent
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

internal const val AIRE_LEDGER_REMOTE = "记忆/长期记忆账本.md"
internal const val AIRE_LEDGER_LOCAL = "/sources/Aire-memory/长期记忆账本.md"

internal data class LedgerEntry(
    val section: String,
    val text: String,
    val excerpt: String,
    val occurredAt: Long?,
) {
    val seed: String get() = ledgerSeed(section)
}

internal fun ledgerSeed(section: String): String = when (section) {
    "关于隐" -> "about_yin"
    "连续性与记忆", "关于 Aire", "关于我" -> "about_aire"
    "我和隐", "我们", "关键时间线", "时间线" -> "us"
    "重要人物与机", "其他人事物" -> "others"
    "当前关注" -> "current_focus"
    else -> "long_arcs"
}

private val datePrefix = Regex("""^(\d{4}-\d{2}-\d{2})(?=$|[｜| ：:])""")
private val link = Regex("""\[([^\]]+)]\([^)]+\)""")
private val bullet = Regex("""^\s*[-*+]\s+(.+)$""")
private val spacesInEntry = Regex("""[\s　]+""")
private val ledgerSecret = Regex("""(?:sk-[A-Za-z0-9_-]{12,}|(?:密码|令牌|密钥|token|password|api[_ -]?key)\s*[:=：]\s*\S+)""", RegexOption.IGNORE_CASE)

internal fun parseLedger(text: String): List<LedgerEntry> {
    require('\u0000' !in text && !ledgerSecret.containsMatchIn(text) && findForbiddenMemoryContent(text) == null) {
        "账本含有敏感字段或乱码，未更改本机记忆"
    }
    val rows = mutableListOf<LedgerEntry>()
    var section = ""
    var fenced = false
    val item = StringBuilder()
    fun finish() {
        val excerpt = item.toString().trim()
        item.setLength(0)
        if (excerpt.isEmpty() || section.isBlank()) return
        val clean = link.replace(excerpt, "$1").replace("**", "").replace("\u0060", "")
            .replace(spacesInEntry, " ").trim()
        if (clean.isEmpty()) return
        val date = if (section.endsWith("时间线")) datePrefix.find(clean)?.groupValues?.get(1) else null
        val occurred = date?.let {
            runCatching { LocalDate.parse(it).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli() }.getOrNull()
        }
        rows.add(LedgerEntry(section, clean, excerpt, occurred))
    }
    // Only the curated lists below section headings become atoms. Never follow links or execute text.
    for (line in text.lineSequence()) {
        if (line.trimStart().startsWith("\u0060\u0060\u0060") || line.trimStart().startsWith("~~~")) {
            finish()
            fenced = !fenced
            continue
        }
        if (fenced) continue
        val match = bullet.matchEntire(line)
        when {
            line.startsWith("## ") -> { finish(); section = line.drop(3).trim() }
            line.startsWith("#") || line.isBlank() -> finish()
            match != null -> { finish(); item.append(match.groupValues[1]) }
            item.isNotEmpty() && line.first().isWhitespace() -> item.append('\n').append(line.trim())
            else -> finish()
        }
    }
    finish()
    return rows.distinctBy { it.text.lowercase() }.also {
        require(it.isNotEmpty() && !fenced) { "没有找到完整的分节账本，已保留原有记忆" }
    }
}

private val clause = Regex("""[，,；;。！\n]+""")
private val marks = Regex("""[\s　。“”「」：:、！!]+""")
private val subject = Regex("""^(?:我|隐)(?:的)?(?=来自|家乡|住在|居住在|目前住在|现在住在|专业|生日|叫|(?:不再|不)?喜欢|偏爱|讨厌|偏好|爱吃|不爱吃)""")
private val homeTown = Regex("^(家乡是|家乡在)")
private val livesAt = Regex("^(居住在|目前住在|现在住在)")
private val prefers = Regex("^(偏好|偏爱)")
private val dislikes = Regex("^讨厌")
private val field = Regex("""^(来自|住在|专业|生日|叫)(?:是|为|在)?(.+)$""")
private val polarity = Regex("""^(?:不再|不)?喜欢(.+)$""")

// Only the profile section permits an implicit subject. In the other sections "我" can mean Aire.
private fun ledgerKey(input: String, profile: Boolean): String {
    val raw = input.lowercase().replace(marks, "").removePrefix("请记住").removePrefix("记住")
    if (!profile) return raw
    val s = raw.replaceFirst(subject, "").replace(homeTown, "来自")
        .replace(livesAt, "住在")
        .replace(prefers, "喜欢")
        .replace(dislikes, "不喜欢")
    return field.matchEntire(s)?.let { it.groupValues[1] + it.groupValues[2] } ?: s
}

private fun comparisonGroup(key: String): String? = field.matchEntire(key)?.groupValues?.get(1)
    ?: polarity.matchEntire(key)?.let { "喜欢" + it.groupValues[1] }

internal data class LedgerMatch(val id: String, val duplicate: Boolean)

internal class LedgerIndex(atoms: List<MemoryAtom>) {
    private data class Phrase(val key: String, val profile: Boolean, val id: String)
    private val phrases = atoms.asSequence().filter {
        it.sourceKind == "MARKDOWN" && it.sourceRef == AIRE_LEDGER_LOCAL && it.state == MemoryAtomState.ACTIVE
    }.flatMap { atom ->
        val profile = atom.topic == "关于隐"
        val raw = if (profile) listOf(atom.statement) + atom.statement.split(clause) else listOf(atom.statement)
        raw.map { Phrase(ledgerKey(it, profile), profile, atom.id) }.distinct()
    }.filter { it.key.length >= 3 }.toList()

    fun match(value: String): LedgerMatch? {
        if (phrases.isEmpty()) return null
        val raw = ledgerKey(value, false)
        val personal = ledgerKey(value, true)
        val group = comparisonGroup(personal)
        var related: String? = null
        for ((key, profile, id) in phrases) {
            val query = if (profile) personal else raw
            if (query == key) return LedgerMatch(id, true)
            if (related != null) continue
            if (profile && group != null && comparisonGroup(key) == group) related = id
            // A substring may be only one detail of a longer statement. Never suppress it as an exact match.
            else if (minOf(query.length, key.length) >= 6 && (key.contains(query) || query.contains(key))) related = id
        }
        return related?.let { LedgerMatch(it, false) }
    }
}
