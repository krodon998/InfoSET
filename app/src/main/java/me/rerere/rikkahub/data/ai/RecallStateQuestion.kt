package me.rerere.rikkahub.data.ai

/** A question about what is true now is not just a bag of search words.
 * This small, local Chinese-language tie breaker is only used in passive ranking,
 * after permission/sensitivity checks. It sees statement text, not evidence snippets.
 * It neither creates a newer fact nor marks an older one superseded. */
internal class RecallStateQuestion private constructor(
    private val subjects: List<String>, private val condition: String?, private val outcome: Boolean,
    private val returnQuestion: Boolean,
) {
    data class Match(val grounded: Boolean = false, val answer: Double = 0.0)
    private fun matches(term: String, line: String): Boolean {
        if (term in line) return true
        if (term.length < 3 || !line.contains(term.takeLast(2))) return false
        val grams = term.windowed(2).toSet()
        return grams.count { it in line } * 3 >= grams.size
    }

    fun match(raw: String): Match {
        val line = raw.take(1200)
        if (subjects.any { !matches(it, line) }) return Match()
        // Do not promote a conflicting explicit number/colour through a match on the noun alone.
        val queryModifiers = modifier.findAll(subjects.joinToString()).map { it.value }.toSet()
        val statedModifiers = modifier.findAll(line).map { it.value }.toSet()
        if (queryModifiers.isNotEmpty() && statedModifiers.isNotEmpty() &&
            !statedModifiers.containsAll(queryModifiers)) return Match()
        // An unqualified "formerly ..." sentence does not describe the current state.
        if (history.containsMatchIn(line) && !currentClaim.containsMatchIn(line)) return Match()
        val clauses = line.split(boundary)
        val conditionMatch = condition?.let { matches(it, line) } ?: false
        val hasResult = clauses.any { c ->
            val binding = if (returnQuestion) returnAction.containsMatchIn(c)
                else subjects.any { matches(it, c) }
            binding && !future.containsMatchIn(c) && resolved.containsMatchIn(c)
        }
        val changed = clauses.any { currentClaim.containsMatchIn(it) && subjects.any { s -> matches(s,it) } }
        val answer = when {
            condition != null -> if (conditionMatch) 1.0 else 0.0
            outcome -> if (hasResult) 1.0 else 0.0
            changed -> .90
            else -> 0.0
        }
        return Match(grounded = true, answer = answer)
    }

    companion object {
        private val now = Regex("现在|如今|目前|现行|最新|后来|最终|最后|到头来")
        private val returnQuery = Regex("还了[吗没么]|还没还|归还[了没]|退还[了没]")
        private val outcomeQuery = Regex("后来|最终|最后|到底.+[了没]|弄完|完成了吗|好了没|有结果|了没有|了吗|了么")
        private val history = Regex("以前|曾经|原先|过去|一度|从前|最初|当时")
        private val historyQuestion = Regex("最初|最早|原先|以前|曾经|当初|当时|过去|一开始|变化过程")
        private val currentClaim = Regex("目前|如今|现在|现改|改(?:用|为|成|寄|到|在|走|选)|更换为|换(?:成|用)|不再|转为|已改|仍然|仍是|平时")
        private val resolved = Regex("已经|已(?:经|被|经由|归还|收到|还|完成|办|改|到|送|退|寄|交|找|取消)|尚未|仍未|还没|没有.{0,8}[还完到]|了[。！；，,]?$|妥了|完毕|办妥")
        private val future = Regex("打算|计划|可能|预计|准备|约好|约定|答应|承诺|将于|预定|下周|明天|届时|前归还|之前还|约在|还会|将会|将要|到时")
        private val returnAction = Regex("归还|交回|送回|还回|已还|退还|返还|还给|送还|没还|未还")
        private val modifier = Regex("""(?:红|蓝|绿|黄|紫|白|灰|黑|橙|棕)色|\d+(?:号|型|版)""")
        private val boundary = Regex("[，,。；;！!?？\\n]")
        private val compare = Regex("有什么不同|有什么区别|有何不同|有何区别|怎么办|有例外|怎么处理|怎么样")
        private val prefix = Regex("^(?:如果|假如|若是|碰到|遇到|只有|要是|如果是|当)")
        private val stop = Regex("现在|如今|目前|现行|最新|后来|最终|最后|到头来|(?:寄|送|交|搬|运|放|带|住)[往到在向]?(?:哪儿|哪里)|是什么|用什么|怎么|什么|哪儿|哪里|一般|通常|是不是|到底|有没有|不一样|归还了吗|还了吗|还了没|还了么|还没还|有结果|是否|时候|是不是|了没有|了吗|了么|[的了吧呀吗呢嘛哦我你他她它还也在和把是都]")
        private val word = Regex("""[\u3400-\u9fff]{2,}|[a-z0-9_]{2,}""")
        private val broad = Regex("^(?:(?:事情|东西|那个|这个|这些|那些|问题|情况|结果|状态|进展|历史|时间|后来|以前|归还|创建|添加|喜欢|发生|告诉|一起|一下|一点|之前|有人|大家|朋友|我的|记忆|查询|记得|测试|老公|宝宝|笑死|哈哈)+)$")
        fun parse(query: String): RecallStateQuestion? {
            if (historyQuestion.containsMatchIn(query) || query.length > 240) return null
            val sections = query.trim().split(boundary).filter(String::isNotBlank)
            val conditional = sections.lastOrNull()?.let { part ->
                compare.find(part)?.let { marker ->
                    part.substring(0,marker.range.first).trim().replace(prefix,"").trimEnd('时','候')
                        .takeIf { it.length in 2..12 && !broad.matches(it) }
                }
            }?.takeIf { sections.size > 1 }
            val out = outcomeQuery.containsMatchIn(query)
            if (!now.containsMatchIn(query) && !out && conditional == null) return null
            val subject = if (conditional != null) sections.dropLast(1).joinToString(" ") else query
            val terms = word.findAll(stop.replace(subject.lowercase()," ")).map { it.value }
                .filterNot { broad.matches(it) }.distinct().toList()
            if (terms.isEmpty() || terms.size > 5 || terms.any { it.length > 20 }) return null
            return RecallStateQuestion(terms,conditional,out,returnQuery.containsMatchIn(query))
        }
    }
}
