package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.ai.tools.findForbiddenMemoryContent
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import java.security.MessageDigest

@Serializable
internal data class AtomCandidate(
    val action: String,
    val statement: String,
    val source: String,
    val target: String? = null,
    val version: Long? = null,
    val confidence: Double = .0,
    val conflict: Boolean = false,
    val speaker: String? = null,
    val tags: List<String> = emptyList(),
) {
    val fact: String get() = if (speaker == null) statement.trim() else "$speaker 说「$statement」"
}

internal fun atomDigest(value: String) = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

internal fun resumePosition(keys: List<String>, cursor: Int, anchor: String?): Int {
    if (cursor <= 0 || anchor == null) return 0
    if (keys.getOrNull(cursor - 1) == anchor) return cursor
    return keys.indexOf(anchor) + 1
}

private val spaces = Regex("""[\s，。！,.!、]+""")
private val evidence =
    Regex(
        """^(?:请记住|记住|以后请|我(?:的|叫|是|在|爱吃|不爱吃|居住在|目前住在|现在住在|偏爱|住在|来自|喜欢|不喜欢|讨厌|偏好|想要|决定|计划|希望|打算|习惯|最爱|更喜欢)|我们(?:决定|约定|以后|计划)|I (?:prefer|live in|like|love|hate|am|decided)|my \w+ is )""",
        RegexOption.IGNORE_CASE
    )
private val shared = Regex("咱们|我们|约定|答应|说好|一起|纪念日|最喜欢|以后都|习惯|决定|偏好|记得|打算|希望|喜欢|不爱|讨厌|坚持|偏爱|Aire", RegexOption.IGNORE_CASE)
internal fun extractableMemory(text: String) = !secret.containsMatchIn(text) &&
    findForbiddenMemoryContent(text) == null

private val secret =
    Regex("""密码|令牌|密钥|验证码|不要记|别记|不准记|password|api[ _-]?key|token[=:]|sk-|https?://""", RegexOption.IGNORE_CASE)
private fun meaning(s: String) = s.lowercase().replace(spaces, "").removePrefix("请记住").removePrefix("记住")
    .replace("我更喜欢", "我喜欢").replace("偏爱", "喜欢").replace("最爱", "喜欢").replace("偏好", "喜欢")
    .replace("讨厌", "不喜欢").replace("家乡是", "来自")
    .replace("我的名字是", "我叫").replace("我的来自", "我来自").replace("我居住在", "我住在")
    .replace("我目前住在", "我住在").replace("我现在住在", "我住在")
    .replace("iprefer", "ilike").replace("ilove", "ilike")
    .replace("我爱吃", "我喜欢吃").replace("我不爱吃", "我不喜欢吃")
private val exclusive = listOf("我叫", "我来自", "我住在", "我的生日是", "我的专业是", "我的生日在", "ilivein", "mynameis")
private fun polarity(s: String) = s.replace("不喜欢", "喜欢").replace("ihate", "ilike")

internal fun identifyConflicts(rows: List<AtomCandidate>): List<AtomCandidate> {
    fun family(key: String) = exclusive.firstOrNull { key.startsWith(it) } ?: polarity(key)
    val conflicts = rows.filter { it.action != "skip" }.groupBy { family(meaning(it.fact)) }
        .filterValues { group -> group.map { meaning(it.fact) }.distinct().size > 1 }.keys
    return rows.map {
        if (family(meaning(it.fact)) in conflicts) it.copy(conflict = true, confidence = .35) else it
    }
}

/** Local, conservative extraction. No provider calls, quoted tool output or cross-library matches. */
internal class AtomizationPlan(atoms: List<MemoryAtom>) {
    private val indexed = atoms.filter { it.state != MemoryAtomState.TOMBSTONED }.map { meaning(it.statement) to it }
    private val seen = mutableSetOf<String>()
    private val claimed = mutableSetOf<String>()
    private val features = indexed.map { (key, _) -> key.windowed(2).toSet() }

    // Keep fuzzy matches in review. Similar word pairs alone never authorize an edit.
    private fun closestPhrase(key: String): Pair<String, MemoryAtom>? {
        if (key.length < 8) return null
        val query = key.windowed(2).toSet()
        var score = .75
        var best: Int? = null
        for ((i, row) in features.withIndex()) {
            if (row.size !in (query.size * .6).toInt()..(query.size * 1.6).toInt()) continue
            val match = 2.0 * query.count { it in row } / (row.size + query.size)
            if (match > score) {
                best = i
                score = match
            }
        }
        return best?.let(indexed::get)
    }

    fun candidates(source: String, text: String, speaker: String? = null, selected: Boolean = false): List<AtomCandidate> {
        val tags = buildList {
            if (speaker != null) add("助手")
            if (Regex("约定|答应|说好|以后").containsMatchIn(text)) add("约定")
            if (Regex("偏好|习惯|爱吃|讨厌|喜欢|偏爱").containsMatchIn(text)) add("偏好")
            if (Regex("咱们|我们|一起|纪念").containsMatchIn(text)) add("共同经历")
            if (Regex("打算|计划|决定").containsMatchIn(text)) add("计划")
            if (isEmpty()) add("日常")
        }
        if (secret.containsMatchIn(text)) return emptyList()
        return text.split('。', '\n', '！', '；').mapNotNull { raw ->
            val value = raw.trim()
            if (value.length !in 4..240 || (!selected && !evidence.containsMatchIn(value) && !shared.containsMatchIn(value)) || '?' in value || '？' in value ||
                findForbiddenMemoryContent(value) != null) {
                return@mapNotNull null
            }
            val key = meaning(if (speaker == null) value else "$speaker 说「$value」")
            if (key.isBlank()) return@mapNotNull null
            if (key.length < 3 || !seen.add(key)) return@mapNotNull AtomCandidate("skip", value, source)
            val slot = exclusive.firstOrNull { key.startsWith(it) }
            val match = (if (speaker == null) indexed else indexed.filter { it.second.statement.startsWith("$speaker 说「") }).firstOrNull { it.first == key } ?: indexed.firstOrNull {
                polarity(it.first) == polarity(key) || (slot != null && it.first.startsWith(slot))
            } ?: indexed.firstOrNull {
                it.first.length >= 6 && (it.first.startsWith(key) || key.startsWith(it.first)) && key.length >= 6
            }
                ?: closestPhrase(key)?.takeIf { (speaker != null) == it.second.statement.contains(" 说「") }
            if (match == null) {
                val direct = value.startsWith("记住") || value.startsWith("请记住") || slot != null
                return@mapNotNull AtomCandidate("create", value, source, confidence = if (direct && speaker == null && !selected) .96 else .78, speaker = speaker, tags = tags)
            }
            val (existing, atom) = match
            val action = when {
                existing == key && (atom.sourceRef == source || atom.sourceKind == "MARKDOWN") -> "skip"
                atom.sourceKind == "MARKDOWN" -> "create"
                existing == key -> "merge"
                else -> "update"
            }
            val conflict = existing != key || !claimed.add(atom.id) || atom.pinned
            AtomCandidate(
                action,
                value,
                source,
                atom.id.takeUnless { action == "create" },
                atom.updatedAt.takeUnless { action == "create" },
                if (conflict) .45 else .93,
                conflict, speaker, tags
            )
        }
    }
}
