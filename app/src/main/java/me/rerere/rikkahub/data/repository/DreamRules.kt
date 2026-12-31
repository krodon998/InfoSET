package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

internal enum class DreamEdit(val label: String) {
    RETAG("更新标签"), REWRITE("依据原话改写"), COMPACT("精简"), CORRECT("校正原话"), RETIRE("移除碎片"), MERGE("合并"), MOVE("调整归属"),
}

internal data class DreamDecision(val edit: DreamEdit, val text: String = "")

private val transient = Regex("""^(?:戳+|继续|好的?|收到|嗯+|噢+|哦+|测试(?:一下)?|再试一次|看一下|可以了)[呀啊啦哦吧了！?？。…～~\s]*$""")
private val residue = Regex("""^(?:[.。…·！？!?~～，,\s]+|(?:嗯嗯|哦哦|噢噢|啊啊|呃呃|哈哈哈|\[图片\]|\[语音\]|\[附件\]|\[空消息\]|<image>|<audio>)[。…！？!?~～，,\s]*)$""")
private val critical = Regex("""\d+|不|没|从未|未|否|拒绝|讨厌|喜欢|改变|不要|已经|取消|曾经|现在|无|不能|不是|no\b|never|not\b|好像|可能|也许|如果|假设|你|我|他|她|它|隐|aire|年|月|今天|明天|昨|周|前|后|[一二三四五六七八九十百千万]|[?？]""")
private val boundary = Regex("""(?<=[。！？!?；;\n])""")
private fun cues(text: String) = critical.findAll(text.lowercase()).map { it.value }.toList()

internal fun dreamEligible(a: MemoryAtom) = a.sourceKind == "CHAT" && !a.sourceRef.isNullOrBlank() &&
    a.state == MemoryAtomState.ACTIVE && !a.pinned && (a.importance ?: 0.0) < 0.8 &&
    a.positiveFeedbackCount == 0 && a.statement.length in 1..2400 &&
    a.change.isNullOrBlank() && a.reflection.isNullOrBlank() && extractableMemory(a.statement)

/** Two substitutions require a long, complete source match. Shorter fragments permit one typo. */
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
    val limit = if (proposal.length >= 20 && source.trim() == proposal) 2 else 1
    if (changes.size !in 1..limit) return null
    if (changes.any { !before[it].isLetter() || !proposal[it].isLetter() }) return null
    if ((a.people + listOfNotNull(a.place, a.event)).any { it in before && it !in proposal }) return null
    if (source.substringBefore(proposal).takeLast(1).let { it in listOf("不", "没", "未", "无", "别") }) return null
    return DreamDecision(DreamEdit.CORRECT, proposal)
}

/** Automatic corrections use an entire original line. The model can select a quote inside a longer line. */
internal fun localDreamEdit(a: MemoryAtom, source: String): DreamDecision? =
    decideDreamEdit(a, source) ?: reviewDreamEdit(a, source, null, retire = true)
        ?: source.lineSequence().take(32).map(String::trim)
        .filter { it.length == a.statement.trim().length }.distinct()
        .mapNotNull { decideDreamEdit(a, source, it) }.singleOrNull()

internal fun worthLocalCheck(a: MemoryAtom): Boolean {
    val s = a.statement.trim()
    if (s.length <= 22 && (residue.matches(s) || transient.matches(s))) return true
    if (s.length in 6..420 && '#' in a.sourceRef.orEmpty()) return true
    val parts = s.split(boundary)
    return parts.zipWithNext().any { (x, y) -> x == y && x.length >= 5 }
}

/** Require the complete original quote for automatic review. Ambiguous edits remain suggestions. */
internal fun reviewDreamEdit(
    atom: MemoryAtom, source: String, replacement: String?, retire: Boolean,
): DreamDecision? {
    if (!dreamEligible(atom) || !extractableMemory(source) || source.isBlank()) return null
    val prior = atom.statement.trim()
    if (retire) {
        if (replacement != null) return null
        decideDreamEdit(atom, source)?.takeIf { it.edit == DreamEdit.RETIRE }?.let { return it }
        if (prior == source.trim() && transient.matches(prior) &&
            atom.tags.all { it == "聊天上下文" || it == "日常" } && atom.relations.isEmpty() &&
            atom.recallCount == 0 && atom.people.isEmpty() && atom.place == null && atom.event == null &&
            atom.topic !in setOf("计划", "偏好", "约定", "共同经历", "个人资料")) {
            return DreamDecision(DreamEdit.RETIRE)
        }
        return null
    }
    val quote = replacement?.trim()?.takeIf { it.length in 4..2000 && it in source && it != prior } ?: return null
    // For longer stored/proposed text only a complete source match can support
    // literal repair. Never use a short excerpt to drop the long atom's tail.
    if ((prior.length > 800 || quote.length > 800) && quote != source.trim()) return null
    decideDreamEdit(atom, source, quote)?.takeIf { it.text == quote }?.let { return it }
    // Remove an accidental duplicated span only when the corrected text exactly matches the full source.
    if (quote != source.trim() || prior.length <= quote.length || prior.length > quote.length * 2) return null
    val width = prior.length - quote.length
    if (width < 2) return null
    val end = prior.commonPrefixWith(quote).length
    if (end < width || end + width > prior.length) return null
    if (prior.substring(end - width, end) != prior.substring(end, end + width)) return null
    return if (prior.removeRange(end, end + width) == quote) DreamDecision(DreamEdit.COMPACT, quote) else null
}


/** Model changes use the live source set. Local sweeps remain deliberately literal. */
internal fun evidenceEdit(
    atom: MemoryAtom, primary: String, other: List<String>, replacement: String?, reason: String?, author: String? = null,
): DreamDecision? {
    if (!dreamEligible(atom) || primary.isBlank() || (other + primary).any { !extractableMemory(it) }) return null
    val original = atom.statement.trim()
    if (reason != null) {
        if (reason.trim().length !in 2..180 || replacement != null || atom.relations.isNotEmpty()) return null
        val orphan = needsAntecedent(original) && other.isEmpty() && primary.trim() == original
        val ungrounded = original.length >= 4 && (other + primary).none { line ->
            original.filter(Char::isLetterOrDigit).windowed(2).any { it in line }
        }
        if (atom.negativeFeedbackCount > 0 || orphan || ungrounded)
            return DreamDecision(DreamEdit.RETIRE)
        return null
    }
    val text = supportedInterpretation(replacement, primary, other, author) ?: return null
    // Writing a replacement is stricter than extracting a supported subset.
    // Re-prove both the source and the already stored meaning, so dropping a
    // second preference is not accepted as a harmless abbreviated rewrite.
    if (!predicateGrounded(text, primary, other, author, complete = true) ||
        !predicateGrounded(text, original, other, author, complete = true)) return null
    if (text == original || storyMaterial.containsMatchIn(original) != storyMaterial.containsMatchIn(text)) return null
    if ((atom.people + listOfNotNull(atom.place, atom.event)).any { it in original && it !in text }) return null
    val dates = Regex("""\d+(?:[:./-]\d+)*|今天|明天|昨天|以前|后来|曾经|现在""")
    if (dates.findAll(original).any { it.value !in text && it.value in primary }) return null
    return DreamDecision(DreamEdit.REWRITE, text)
}

/** Do not reinterpret first-person statements across speakers. Related open
 * questions provide referents, not affirmative facts. Ambiguous multi-source
 * prose remains available for explicit inspection instead of auto-overwrite. */
internal fun verifiedEvidenceRewrite(atom: MemoryAtom, primary: EvidenceLine, related: List<EvidenceLine>,
    replacement: String?): DreamDecision? {
    val author = primary.speaker ?: "隐"
    val (questions, assertions) = related.partition { it.text.trimEnd().endsWith("?") || it.text.trimEnd().endsWith("？") }
    if (assertions.any { (it.speaker ?: "隐") != author }) return null
    val text = (listOf(primary.text) + assertions.map { it.text }).distinct()
        .joinToString("；") { it.trim().trimEnd('。','；',';') }
    return evidenceEdit(atom, text, questions.map { it.text }, replacement, null, author)
}
