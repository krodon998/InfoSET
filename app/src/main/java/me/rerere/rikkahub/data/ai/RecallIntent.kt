package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom

/** Local eligibility precedes scoring. Neither a high weight nor a graph neighbour buys eligibility. */
internal fun contextualRecallQuery(current: String, previousUser: String?): String =
    RecallIntent.resolveReferent(current, previousUser)

class RecallIntent internal constructor(query: String, val excludedWindows: Set<String> = emptySet()) {
    private val prompt = query.takeLast(2400).lowercase()
    private val phrases = tokens(prompt)
    private val keys = grams(phrases)
    private val topics = concepts(phrases)
    val explicit = lookup.containsMatchIn(prompt) && !refusal.containsMatchIn(prompt)
    val declinesMemory = refusal.containsMatchIn(prompt)
    // A two-character place/name in a direct follow-up is still a concrete
    // search key, unlike a bare affectionate/distress cue. This exception only
    // enables an exact local match with the ordinary short-query budget.
    private val shortEntity = entityFollowup.matchEntire(prompt.trim())?.groupValues?.get(1)
        ?.takeIf { entity -> phrases.singleOrNull() == entity && !genericKey.matches(entity) &&
            !socialCue.matches(entity) && sensitivity(prompt) == 0 && !restricted(prompt) }
    internal val localEntityOnly: Boolean get() = shortEntity != null
    val quiet = declinesMemory || keys.isEmpty() ||
        (topics.isEmpty() && keys.size < 2 && !explicit && shortEntity == null && phrases.none { it.length >= 4 })
    val short = prompt.count { it.isLetterOrDigit() } <= 10
    val limit = when { quiet -> 0; short -> 1; explicit -> 6; else -> 3 }
    val budget = when { quiet -> 0; short -> 192; explicit -> 1152; else -> 640 }
    val sourceLimit = if (explicit && !short) 2 else 1
    val archiveAllowed = explicit && !quiet && !short
    val searchTerms = phrases.filter { it.length >= 2 }.sortedByDescending { it.length }.distinct().take(3)
    private val oldFirst = Regex("最初|最早|一开始|最先|当初|earliest").containsMatchIn(prompt)
    private val asking = sensitivity(prompt)

    private fun restricted(text: String) =
        secret.containsMatchIn(text) || archivedSummary.containsMatchIn(text) ||
            (excludedWindows.isNotEmpty() && windowId.findAll(text).any { it.value.lowercase() in excludedWindows }) ||
            me.rerere.rikkahub.data.ai.tools.findForbiddenMemoryContent(text) != null

    fun visible(text: String, meta: String = ""): Boolean {
        if (restricted(meta) || restricted(text)) return false
        val risk = sensitivity(text) or sensitivity(meta)
        return risk == 0 || (explicit && !short && (asking and risk) == risk && text.length <= 160)
    }

    fun sensitive(text: String) = sensitivity(text) != 0 || restricted(text)

    // A native CHAT source is exactly two opaque UUIDs. Some valid UUIDs
    // happen to contain a Luhn-valid digit run; the locator is not a card
    // quoted in the conversation. Free-form/imported references remain text.
    // Actual archived-window and source permissions are separate checks.
    private fun sourceText(atom: MemoryAtom): String? {
        val ref = atom.sourceRef ?: return null
        return if (atom.sourceKind == "CHAT" && nativeChatLocator.matches(ref)) null else ref
    }

    private fun blockedWindow(atom: MemoryAtom): Boolean =
        atom.sourceRef?.substringBefore('#')?.lowercase() in excludedWindows

    fun accepts(atom: MemoryAtom): Boolean {
        if (quiet || blockedWindow(atom)) return false
        val meta = listOfNotNull(atom.sourceKind, sourceText(atom), atom.topic, atom.event, atom.reflection,
            atom.change, atom.tags.joinToString(" "), atom.sourceExcerpt, atom.place, atom.people.joinToString(" ")).joinToString(" ")
        return visible(atom.statement, meta) && (explicit || atom.negativeFeedbackCount <= atom.positiveFeedbackCount)
    }

    fun maintenanceRestricted(text: String) = restricted(text)
    fun maintenanceRestricted(atom: MemoryAtom) = blockedWindow(atom) ||
        listOfNotNull(atom.statement, atom.sourceKind, sourceText(atom), atom.place, atom.people.joinToString(" "),
            atom.sourceExcerpt, atom.topic, atom.reflection, atom.change, atom.event, atom.tags.joinToString(" ")).any(::restricted)

    fun personal(atom: MemoryAtom) = blockedWindow(atom) ||
        listOfNotNull(atom.statement, atom.sourceKind, sourceText(atom), atom.place, atom.people.joinToString(" "),
        atom.sourceExcerpt, atom.topic, atom.reflection, atom.change, atom.event, atom.tags.joinToString(" ")).any(::sensitive)

    fun relevance(text: String): Double {
        if (quiet) return 0.0
        val parts = tokens(text.take(3200).lowercase())
        if (shortEntity != null) return if (parts.any { part ->
                if (shortEntity.first().code < 128) part == shortEntity else shortEntity in part
            }) 1.0 else 0.0
        val evidence = grams(parts)
        if (evidence.isEmpty()) return 0.0
        val shared = keys.count { it in evidence }
        val overlap = shared.toDouble() / keys.size
        val same = concepts(parts).intersect(topics)
        // Shared verbs (添加/报错/喜欢) alone cannot stand in for the object being asked about.
        val distinctive = keys.any { it in evidence && !genericKey.matches(it) }
        if (!distinctive && same.isNotEmpty() && same.all { it in genericTopics }) return 0.0
        val conceptScore = if (topics.isEmpty()) 0.0 else same.size.toDouble() / topics.size
        val phrase = phrases.any { p -> p.length >= 3 && parts.any { it.contains(p) } }
        if (topics.isNotEmpty() && same.isEmpty() && !phrase) return 0.0
        if (!phrase && same.isEmpty() && (shared < 2 || overlap < .4)) return 0.0
        if (!phrase && topics.size >= 2 && same.size < 2 && overlap < .5) return 0.0
        val value = maxOf(overlap * .82, conceptScore * .68 + overlap * .24,
            if (phrase && (topics.isEmpty() || same.isNotEmpty())) .76 else 0.0)
        return if (value >= (if (short) .66 else .43)) value.coerceAtMost(1.0) else 0.0
    }

    /** Match structured subject metadata even when a short summary omits a person's name or topic.
     * Do not use source snippets, source identifiers or invisible evidence as surrogate query matches.
     */
    fun relevance(atom: MemoryAtom): Double {
        val statement = relevance(atom.statement)
        val metadata = listOfNotNull(
            atom.topic, atom.event, atom.place,
            atom.people.joinToString(" ").takeIf { it.isNotBlank() },
            atom.tags.joinToString(" ").takeIf { it.isNotBlank() },
        ).joinToString(" ")
        val structured = relevance(metadata)
        return maxOf(statement, structured * (if (localEntityOnly) .85 else .72))
    }

    fun recency(time: Long?, now: Long): Double {
        // Unknown event time must not be interpreted as recent insertion time (or as ancient history).
        if (time == null || time <= 0) return 0.0
        val weight = 90.0 / (90.0 + ((now.toDouble() - time) / 86400000).coerceAtLeast(0.0))
        return if (oldFirst) 1 - weight else weight
    }

    companion object {
        private val lookup = Regex("记得|回忆|还记|查找|查一查|查一下|以前|上次|之前|当初|原话|历史|当时|那次|曾经|哪天|上个窗|最早|recall|remember|previous")
        private val entityFollowup = Regex("""^([\u3400-\u9fff]{2,7}?|[a-z0-9_]{2,7}?)(?:(?:呢|怎么样|如何)[？?。！!…\s]*|[？?]+)$""")
        private val socialCue = Regex("抱抱|亲亲|啵啵|戳戳|谢谢|晚安|早安|你好|再见|哈哈|好呀|好吗|好吧")
        // Only explicit anaphoric follow-ups can borrow a nearby topic. Affection,
        // acknowledgments and bare distress cues must not inherit old topics.
        private val referent = Regex("^(?:那|这个|那个|这件事|那件事|这件|那件|它|那项|这项)(?:呢|怎么办|怎么样|是什么|如何|还有吗|怎么处理)?[？?。！!…\\s]*$")
        internal fun resolveReferent(current: String, previousUser: String?): String {
            val recent = previousUser?.trim()?.takeIf { it.length <= 180 } ?: return current
            if (!referent.matches(current.trim())) return current
            val prior = RecallIntent(recent)
            if (prior.quiet || prior.sensitive(recent) || prior.declinesMemory) return current
            // Do not inherit a request to search archives, or treat prior words as
            // new instructions. Use only the immediately preceding topic terms.
            // Keep the follow-up within the short-query budget. Never broaden it
            // into the full long-term overview merely because the prior turn was long.
            val room = 10 - current.count { it.isLetterOrDigit() }
            val term = prior.searchTerms.firstOrNull { it.length <= room } ?: return current
            return "$current $term"
        }
        private val refusal = Regex("不要.{0,4}(回忆|提起|召回|引用)|别.{0,3}(提起|回忆|召回)|只看(这条|当前)|不引用")
        private val archivedSummary = Regex("""(?i)已归档旁支|归档旁支摘要|旁支归档摘要|<archived_branch|<branch_join|archived_branch_summary""")
        private val windowId = Regex("""(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}""")
        private val nativeChatLocator = Regex("""(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}#[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}""")
        private val secret = Regex("""(?i)private|vault|secret|password|api[_ -]?key|sk-[\w-]{10,}|私密|隐私|私藏|密钥|密码|身份证|验证码|仅自己|私有日记|隐藏日记""")
        private val intimate = Regex("(?i)成人|性欲|性行为|性事|做爱|性交|色情|性爱|亲热|调教|情趣|高潮|亲密行为|口交|自慰|阴茎|阴道|乳房|插入身体|操你|操我|湿了|裸照|床事|情欲|情色|色情|口交|做了爱|性癖|性幻想|性器官|私处|情趣玩具|调情记录|\\bsex\\b|nsfw|erotic|18\\+|r18")
        private val fragile = Regex("(?i)脆弱|崩溃|情绪低落|伤心|难过|痛苦|不安|绝望|抑郁|哭|委屈|自卑|自残|伤害自己|自杀|创伤|焦虑|吃醋|嫉妒|被抛弃|害怕失去|不爱我|反复确认爱|自我厌恶|嫌弃我|失去你|受伤经历|噩梦|失恋|想离开|安全感|呜呜|trauma|depress|grief")
        private val technicalCrash = Regex("(?i)(?:应用程序|应用|软件|程序|客户端|进程|服务端|服务器|浏览器|操作系统|安卓|Android|App)(?:突然|意外|发生|频繁|反复)?崩溃")
        private fun sensitivity(s: String) = (if (intimate.containsMatchIn(s)) 1 else 0) or
            (if (fragile.containsMatchIn(technicalCrash.replace(s, " "))) 2 else 0)
        private val filler = Regex("""这个|那个|这些|那些|这么|那么|现在|什么|怎么|为什么|如何|就是|还是|可以|是不是|真的|已经|一个|一下|一点|一些|有没有|我们|你们|他们|今天|昨天|觉得|知道|需要|想要|很差|好差|糟糕|东西|事情|有点|问题|老公|老婆|宝宝|亲爱|测试|哈哈+|呜+|嗯+|啊+|[的了吧呀吗呢嘛哦唔我你他她它还很又就也在和把是都]|(?:\b(?:the|and|this|that|test|you|your|what|have|with|about|please|from|are|our|was|how|for)\b)""")
        private val word = Regex("""[\u3400-\u9fff]{2,}|[a-z0-9_]{2,}""")
        private val genericKey = Regex("创建|新建|新增|添加|失败|报错|错误|异常|喜欢|偏好|爱好|喜爱|讨厌|合并|重复|去重|更新|修改|create|error|exception|merge")
        private val subjects = listOf(
            Regex("待办|待处理|任务清单|todo|tasks?\\b"), Regex("日程|日历|提醒|闹钟|agenda|calendar"),
            Regex("日记|日志本|diary|journal"), Regex("信箱|邮箱|信件|寄信|mailbox"),
            Regex("记忆|召回|检索|recall|memory"), Regex("旁支|分支|支线|branch"),
            Regex("星系|星星|原子|galaxy"), Regex("搬家|搬迁|迁移|导入|import|migration"),
            Regex("热点|局域网|联网|网络|wifi|wlan"), Regex("缓存|cache"), Regex("书架|读书|阅读|小说"),
            Regex("合并|去重|查重|重复|重复项|merge"), Regex("归档|封存|存档|archive"),
            Regex("创建|新建|新增|添加|create"), Regex("错误|报错|失败|异常|崩溃|error|exception"),
            Regex("生日|出生日期"), Regex("爱好|偏好|喜欢|喜爱"), Regex("价格|费用|计费|花费|成本|省钱"),
        )
        private val genericTopics = subjects.indices.filterTo(hashSetOf()) {
            subjects[it].containsMatchIn("合并 新增 报错 喜欢")
        }
        private fun tokens(text: String) = word.findAll(filler.replace(lookup.replace(text, " "), " ")).map { it.value }.toList()
        private fun grams(parts: List<String>) = parts.flatMap { part ->
            if (part.first().code < 128) listOf(part) else part.windowed(2)
        }.toSet()
        private fun concepts(parts: List<String>): Set<Int> {
            val text = parts.joinToString(" ")
            return subjects.indices.filterTo(hashSetOf()) { subjects[it].containsMatchIn(text) }
        }
    }
}

internal fun MemoryAtom.recallSource() = sourceKind.orEmpty() + ":" + sourceRef.orEmpty().substringBefore('#')

internal fun recallAuthority(source: String?) = when (source?.substringBefore(':')) {
    "CHAT" -> "聊天提取"
    "MARKDOWN" -> "记忆文件"
    "USER", "MANUAL" -> "手动记录"
    else -> "历史记录"
}

internal fun MemoryAtom.authorityScore(): Double = authorityWeight(sourceKind)

internal fun authorityWeight(source: String?): Double = when (source?.substringBefore(':')) {
    "MANUAL", "USER" -> 1.0
    "CHAT" -> .82
    "MARKDOWN" -> .6
    else -> .35
}

private val distinctions = Regex("""\d+|不|没|无|曾|否|取消|拒绝|从未|never|not\b|no\b""")
internal fun sameRecallEvidence(a: String, b: String): Boolean {
    val x = a.lowercase().filter(Char::isLetterOrDigit)
    val y = b.lowercase().filter(Char::isLetterOrDigit)
    if (x == y) return true
    if (minOf(x.length, y.length) < 8 || maxOf(x.length, y.length) > 1500) return false
    if (distinctions.findAll(x).map { it.value }.toList() != distinctions.findAll(y).map { it.value }.toList()) return false
    val left = x.windowed(2).toSet()
    val right = y.windowed(2).toSet()
    return (left intersect right).size * 100 >= (left union right).size * 82
}

/** Bound cold-cache embedding work. Send no duplicate or private payloads to an embedding provider. */
internal fun vectorCandidates(
    query: String, rows: List<MemoryAtom>, excludedWindows: Set<String> = emptySet(),
): List<MemoryAtom> {
    val focus = RecallIntent(query, excludedWindows)
    if (focus.quiet || focus.localEntityOnly || focus.sensitive(query)) return emptyList()
    val candidates = rows.asSequence().filter {
        it.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED &&
            it.statement.isNotBlank() && focus.accepts(it) && !focus.personal(it)
    }.map { it to focus.relevance(it) }
        .filter { it.second > 0.0 }
        .sortedWith(compareByDescending<Pair<MemoryAtom, Double>> { it.second }
            .thenByDescending { it.first.authorityScore() }
            .thenByDescending { it.first.occurredAt ?: Long.MIN_VALUE }
            .thenBy { it.first.id })
        .map { it.first }
        .distinctBy { it.statement.trim() }
    // Avoid sending a whole archive or repeatedly embedding a single source.
    val perSource = mutableMapOf<String, Int>()
    return candidates.filter { atom ->
        val source = atom.recallSource()
        val count = perSource[source] ?: 0
        if (count >= 4) false else {
            perSource[source] = count + 1
            true
        }
    }.take(if (focus.short) 8 else 48).toList()
}
