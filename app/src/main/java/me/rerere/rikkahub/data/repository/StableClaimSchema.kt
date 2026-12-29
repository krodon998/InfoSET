package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom

/** A closed, deliberately small grammar for provable paraphrases, not a
 * similarity score. Every conditional/temporal/polarity slot is retained. */
private data class StableClaim(val phase: String, val condition: String, val predicate: String, val target: String)
private data class StableFrame(val phase: String, val condition: String, val predicate: String, val objects: String)

private val verbs = linkedMapOf(
    "不喜欢吃" to "不喜欢吃", "不爱吃" to "不喜欢吃", "喜欢吃" to "喜欢吃", "爱吃" to "喜欢吃",
    "习惯使用" to "习惯使用", "习惯用" to "习惯使用", "习惯阅读" to "习惯阅读", "习惯读" to "习惯阅读",
    "最喜欢" to "最喜欢", "最偏爱" to "最喜欢", "更喜欢" to "更喜欢", "更偏爱" to "更喜欢",
    "不喜欢" to "不喜欢", "喜欢" to "喜欢", "偏好" to "喜欢", "偏爱" to "喜欢",
    "使用" to "使用", "用" to "使用",
)
private val verb = Regex(verbs.keys.sortedByDescending(String::length).joinToString("|") { Regex.escape(it) })
private val contextActivities = mapOf(
    "阅读" to "阅读", "读书" to "阅读", "学习" to "学习", "工作" to "工作", "写代码" to "写代码",
    "听音乐" to "听音乐", "吃饭" to "吃饭", "做饭" to "做饭", "运动" to "运动", "通勤" to "通勤",
)
private val simpleConditions = mapOf("晚上" to "晚上", "夜晚" to "晚上", "早晨" to "早晨", "早上" to "早晨",
    "白天" to "白天", "周末" to "周末", "雨天" to "雨天")
private val phaseWords = mapOf("以前" to "过去", "过去" to "过去", "曾经" to "过去", "从前" to "过去",
    "现在" to "现在", "如今" to "现在", "目前" to "现在")
private val clauseBoundary = Regex("[；;，,。！!\\n]")
private val forbidden = Regex("[?？「」『』“”‘’\"]|(?:假设|如果|除非|否则|或者|或是|也许|可能|据说|听说|表示|认为|询问|问我|告诉|转述|不过|但是|然而|因为|所以|只有|仅仅|无论|仍然|仍旧|不再|改为|变成|相比|优先|首选)")
private val wrapper = Regex("""^([^：:\r\n]{1,40})[：:][「“](.*)[」”]$""")
private val separators = listOf("、", "与", "和", "及")

private fun frames(text: String, author: String): List<StableFrame>? {
    if (text.isBlank() || forbidden.containsMatchIn(text)) return null
    return text.trim().split(clauseBoundary).filter { it.isNotBlank() }.map { raw ->
        val clause = raw.trim()
        val action = verb.find(clause) ?: return null
        var prefix = clause.substring(0, action.range.first).trim()
        val objects = clause.substring(action.range.last + 1).trim()
        if (objects.isBlank() || verb.containsMatchIn(objects) || objects.any { !it.isLetterOrDigit() && it !in " 、与和及-" }) return null
        var subjectSeen = false
        var phase = ""; var condition = ""
        // Grammar allows the actual subject and a single phase/condition in
        // either order. Any leftover words are an unknown subject, qualifier
        // or subordinate sentence; none can silently vanish.
        while (prefix.isNotBlank()) {
            val subject = listOf("我", author).filter(String::isNotBlank).distinct().sortedByDescending(String::length)
                .firstOrNull { prefix.startsWith(it) }
            if (!subjectSeen && subject != null) { subjectSeen = true; prefix = prefix.removePrefix(subject).trim(); continue }
            val time = phaseWords.keys.firstOrNull { prefix.startsWith(it) }
            if (phase.isEmpty() && time != null) { phase = phaseWords.getValue(time); prefix = prefix.removePrefix(time).trim(); continue }
            if (condition.isEmpty()) {
                val period = simpleConditions.keys.firstOrNull { prefix.startsWith(it) }
                if (period != null) { condition = simpleConditions.getValue(period); prefix = prefix.removePrefix(period).trim(); continue }
                val activity = contextActivities.keys.asSequence().flatMap { name ->
                    sequenceOf("在${name}的时候", "${name}的时候", "在${name}时", "${name}时").map { it to contextActivities.getValue(name) }
                }.sortedByDescending { it.first.length }.firstOrNull { prefix.startsWith(it.first) }
                if (activity != null) { condition = activity.second; prefix = prefix.removePrefix(activity.first).trim(); continue }
            }
            return null
        }
        StableFrame(phase, condition, verbs.getValue(action.value), objects)
    }.takeIf { it.isNotEmpty() }
}

private fun sourceFacts(text: String, author: String): Set<StableClaim>? {
    val result = linkedSetOf<StableClaim>()
    for (frame in frames(text, author) ?: return null) {
        // A Chinese enumeration comma is explicit. Other conjunctions can be
        // part of a proper object name and are retained as one literal target.
        val objects = frame.objects.split('、').map(String::trim)
        if (objects.any(String::isBlank)) return null
        for (item in objects) if (!result.add(StableClaim(frame.phase, frame.condition, frame.predicate, item))) return null
    }
    return result.takeIf { it.isNotEmpty() }
}

private fun proposedFacts(text: String, author: String, available: Set<StableClaim>): Set<StableClaim>? {
    val result = linkedSetOf<StableClaim>()
    for (frame in frames(text, author) ?: return null) {
        val possible = available.filter { it.phase == frame.phase && it.condition == frame.condition && it.predicate == frame.predicate }
        var rest = frame.objects
        while (rest.isNotEmpty()) {
            val matches = possible.filter { f -> rest.startsWith(f.target) &&
                (rest.length == f.target.length || separators.any { rest.removePrefix(f.target).startsWith(it) }) }
            if (matches.size != 1 || !result.add(matches.single())) return null
            rest = rest.removePrefix(matches.single().target)
            if (rest.isEmpty()) break
            val separator = separators.firstOrNull { rest.startsWith(it) } ?: return null
            rest = rest.removePrefix(separator)
            if (rest.isEmpty()) return null
        }
    }
    return result
}

private fun grounded(atom: MemoryAtom, author: String, originals: List<String>): Set<StableClaim>? {
    if (originals.isEmpty() || atom.statement.length > 800 || atom.event != null || atom.place != null ||
        atom.change != null || atom.reflection != null || atom.people.isNotEmpty()) return null
    val evidence = originals.flatMap { sourceFacts(it, author) ?: return null }.toSet()
    return evidence.takeIf { proposedFacts(atom.statement, author, evidence) == evidence }
}

/** Called only from the real source resolver, after the source author and scope
 * were checked. This deliberately fails for clipped/unparsed auxiliary content. */
internal fun stableFactProof(atom: MemoryAtom, originals: List<EvidenceLine>): String? {
    val author = originals.map { it.speaker ?: "隐" }.distinct().singleOrNull() ?: return null
    val claims = grounded(atom, author, originals.map { it.text }) ?: return null
    if (claims.isEmpty()) return null
    val parts = claims.map { dispositionStamp(it.phase,it.condition,it.predicate,it.target) }.sorted()
    return dispositionStamp("v1-complete-live-facts", author, *parts.toTypedArray())
}

internal fun schemaGroundedFromSources(atom: MemoryAtom, originals: List<EvidenceLine>): Boolean =
    stableFactProof(atom, originals) != null

/** Different observation times are interchangeable only for fully grounded
 * timeless preferences/habits. Historical states and event facts are not. */
internal fun timelessStableFact(atom: MemoryAtom, originals: List<EvidenceLine>): Boolean {
    val author = originals.map { it.speaker ?: "隐" }.distinct().singleOrNull() ?: return false
    val facts = grounded(atom, author, originals.map { it.text }) ?: return false
    return facts.isNotEmpty() && facts.all {
        it.phase.isEmpty() && it.predicate in setOf("喜欢", "喜欢吃", "不喜欢", "不喜欢吃", "习惯使用", "习惯阅读")
    }
}

internal fun stableSchemaSynthesis(members: List<MemoryAtom>, summary: String, kind: String?): Boolean {
    if (members.size < 2 || kind !in setOf("theme", "evolution") || summary.length !in 1..1200 ||
        !extractableMemory(summary) || members.any { it.sourceKind != "CHAT" || it.sourceRef.isNullOrBlank() ||
            !extractableMemory(it.statement + it.sourceExcerpt.orEmpty()) }) return false
    val quoted = members.map { member -> member.sourceExcerpt.orEmpty().lines().map { line ->
        val match = wrapper.matchEntire(line.trim()) ?: return false
        match.groupValues[1] to match.groupValues[2]
    }.toList() }
    val author = quoted.flatten().map { it.first }.distinct().singleOrNull() ?: return false
    val byMember = members.indices.map { i -> grounded(members[i], author, quoted[i].map { it.second }) ?: return false }
    val all = byMember.flatten().toSet()
    if (kind == "evolution" && (all.any { it.phase.isBlank() } || all.map { it.phase }.toSet() != setOf("过去", "现在"))) return false
    if (kind == "theme" && all.map { it.phase }.distinct().size > 1) return false
    if (all.any { fact -> fact.predicate.startsWith("不") && all.any { other ->
            other.phase == fact.phase && other.condition == fact.condition && other.target == fact.target &&
                other.predicate in setOf(fact.predicate.removePrefix("不"), "最${fact.predicate.removePrefix("不")}", "更${fact.predicate.removePrefix("不")}")
        } }) return false
    if (proposedFacts(summary, author, all) != all) return false
    // Repeating all original sentences intact isn't synthesis. A true duplicate
    // with a genuinely equal claim set may instead retain one existing wording.
    fun normalize(value: String) = value.filter(Char::isLetterOrDigit)
    val parts = members.map { normalize(it.statement) }.distinct()
    val normalized = normalize(summary)
    if (parts.size > 1 && normalized.length == parts.sumOf { it.length }) {
        fun concatenates(rest: String, remaining: List<String>): Boolean = if (remaining.isEmpty()) rest.isEmpty()
        else remaining.any { rest.startsWith(it) && concatenates(rest.removePrefix(it), remaining - it) }
        if (concatenates(normalized, parts)) return false
    }
    return true
}
