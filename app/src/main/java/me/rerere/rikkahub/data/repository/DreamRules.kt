package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

internal enum class DreamEdit(val label: String) {
    COMPACT("精简"), CORRECT("校正原话"), RETIRE("移除碎片"), MERGE("合并"), MOVE("调整归属"),
}

internal data class DreamDecision(val edit: DreamEdit, val text: String = "")

private val residue = Regex("""^(?:[.。…·！？!?~～，,\s]+|(?:嗯嗯|哦哦|噢噢|啊啊|呃呃|哈哈哈|\[图片\]|\[语音\]|\[附件\]|\[空消息\]|<image>|<audio>)[。…！？!?~～，,\s]*)$""")
private val critical = Regex("""\d+|不|没|从未|未|否|拒绝|讨厌|喜欢|改变|不要|已经|取消|曾经|现在|无|不能|不是|no\b|never|not\b|好像|可能|也许|如果|假设|你|我|他|她|它|隐|aire|年|月|今天|明天|昨|周|前|后|[一二三四五六七八九十百千万]|[?？]""")
private val boundary = Regex("""(?<=[。！？!?；;\n])""")
private fun cues(text: String) = critical.findAll(text.lowercase()).map { it.value }.toList()

internal fun dreamEligible(a: MemoryAtom) = a.sourceKind == "CHAT" && !a.sourceRef.isNullOrBlank() &&
    a.state == MemoryAtomState.ACTIVE && !a.pinned && (a.importance ?: 0.0) < 0.8 &&
    a.positiveFeedbackCount == 0 && a.statement.length in 1..2400 &&
    a.change.isNullOrBlank() && a.reflection.isNullOrBlank() && extractableMemory(a.statement)

/** Lossless compaction, very short capture artifacts and source-verified one-character corrections only. */
internal fun decideDreamEdit(a: MemoryAtom, source: String, requested: String? = null): DreamDecision? {
    if (!dreamEligible(a) || source.isBlank() || !extractableMemory(source)) return null
    val before = a.statement.trim()
    val proposal = requested?.trim()
    if (before.length <= 22 && residue.matches(before) && before in source &&
        source.trim() == before && a.tags.none { it in setOf("偏好", "约定", "个人资料", "重要") } &&
        a.people.isEmpty() && a.topic.isNullOrBlank() && a.place.isNullOrBlank() &&
        a.event.isNullOrBlank() && a.relations.isEmpty() && a.recallCount == 0) {
        return DreamDecision(DreamEdit.RETIRE)
    }
    val parts = before.split(boundary).filter { it.isNotBlank() }
    if (parts.size > 1 && parts.joinToString("") == before) {
        val kept = mutableListOf<String>()
        for (part in parts) if (part.length < 5 || part != kept.lastOrNull()) kept += part
        val compact = kept.joinToString("")
        if (compact.length < before.length && compact in source && before !in source &&
            (proposal == null || proposal == compact)) return DreamDecision(DreamEdit.COMPACT, compact)
    }
    if (proposal.isNullOrBlank() || proposal == before || proposal !in source ||
        before in source || proposal.length != before.length || proposal.length !in 6..420 ||
        !extractableMemory(proposal) || cues(before) != cues(proposal) ||
        storyMaterial.containsMatchIn(before) != storyMaterial.containsMatchIn(proposal)) return null
    val changes = before.indices.filter { before[it] != proposal[it] }
    if (changes.size != 1) return null
    val i = changes.single()
    if (!before[i].isLetter() || !proposal[i].isLetter()) return null
    if (before[i].isDigit() || proposal[i].isDigit() || before[i].isSurrogate() || proposal[i].isSurrogate()) return null
    if ((a.people + listOfNotNull(a.place, a.event)).any { it in before && it !in proposal }) return null
    if (source.substringBefore(proposal).takeLast(1).let { it in listOf("不", "没", "未", "无", "别") }) return null
    return DreamDecision(DreamEdit.CORRECT, proposal)
}

/** Automatic corrections use an entire original line. The model can select a quote inside a longer line. */
internal fun localDreamEdit(a: MemoryAtom, source: String): DreamDecision? =
    decideDreamEdit(a, source) ?: source.lineSequence().take(32).map(String::trim)
        .filter { it.length == a.statement.trim().length }.distinct()
        .mapNotNull { decideDreamEdit(a, source, it) }.singleOrNull()

internal fun worthLocalCheck(a: MemoryAtom): Boolean {
    val s = a.statement.trim()
    if (s.length <= 22 && residue.matches(s)) return true
    if (s.length in 6..420 && '#' in a.sourceRef.orEmpty()) return true
    val parts = s.split(boundary)
    return parts.zipWithNext().any { (x, y) -> x == y && x.length >= 5 }
}
