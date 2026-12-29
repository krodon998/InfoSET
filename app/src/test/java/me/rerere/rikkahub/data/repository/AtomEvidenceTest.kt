package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class AtomEvidenceTest {
    @Test fun independentSemanticApprovalCannotReplaceAnExplicitThirdPersonWithTheAuthor() {
        val source = "阿葵收工就绕到河边喝姜茶。"
        assertNull(semanticInterpretationSafe("隐下班会去河边喝姜茶", source, emptyList(), "隐"))
        assertEquals("阿葵下班会去河边喝姜茶", semanticInterpretationSafe("阿葵下班会去河边喝姜茶", source, emptyList(), "隐"))
        assertNull(semanticInterpretationSafe("隐下班会去河边喝姜茶", "林岚下班会去河边喝姜茶", emptyList(), "隐"))
        assertNull(semanticInterpretationSafe("隐喜欢蓝莓", "我室友喜欢蓝莓", emptyList(), "隐"))
        assertEquals("隐下班会去河边喝姜茶", semanticInterpretationSafe("隐下班会去河边喝姜茶", "我收工就绕到河边喝姜茶", emptyList(), "隐"))
    }
    @Test fun topicalizedObjectsAndImplicitActorsDoNotBecomeInventedNames() {
        val good = listOf(
            "下次补纸我还买棉纸" to "隐补木刻用纸会继续买棉纸",
            "版画封套我喜欢粗纹纸" to "隐做版画封套偏爱粗纹纸",
            "内页我喜欢薄棉纸" to "隐偏爱用薄棉纸做内页",
            "之前说有雨去工作坊拿版子，还算数。平时南门书店代收，不用每回问我。" to
                "给隐寄版子，平时由南门书店代收，下雨由隐去工作坊自取",
            "木刻以后改用竹纸，棉纸太吃墨" to "隐做木刻改用竹纸，因为棉纸太吃墨",
        )
        for ((original, proposal) in good) {
            assertEquals(original, proposal, semanticInterpretationSafe(proposal, original, emptyList(), "隐"))
        }
        assertEquals(AtomStoryScope.REAL, atomStoryScope(
            "昨晚看她排剧本看到凌晨。版画封套我喜欢粗纹纸。", "版画封套我喜欢粗纹纸"))
        assertNull(semanticInterpretationSafe("隐下班会去河边喝姜茶", "阿葵收工就绕到河边喝姜茶", emptyList(), "隐"))
        assertNull(semanticInterpretationSafe("隐买棉纸", "林岚买棉纸", emptyList(), "隐"))
        assertNull(semanticInterpretationSafe("Aire偏爱用薄棉纸做内页", "内页我喜欢薄棉纸", emptyList(), "隐"))
    }
    @Test fun realAndFictionalFactsInOneTurnKeepTheirOwnScope() {
        val real = "我喜欢长篇小说"
        val workshop = "工作坊以后用粗纹纸"
        val fiction = "剧本里我住在海底城"
        val mixed = "刚才讨论了剧本。$workshop。$fiction。"
        val lines = mapOf(0 to line("mixed", mixed), 1 to line("books", real))
        val raw = """{"summary":"","quotes":[{"n":0,"quote":"$workshop","interpretation":"工作坊以后用粗纹纸","topic":"计划","confidence":0.99},{"n":0,"quote":"$fiction","interpretation":"隐住在海底城","topic":"个人资料","confidence":0.99},{"n":1,"quote":"$real","interpretation":"隐喜欢长篇小说","topic":"偏好","confidence":0.99}]}"""
        val digest = parseWindowDigest(raw, lines.mapValues { it.value.text })
        assertTrue(digest.quotes.getValue(0).contains(workshop))
        assertEquals(AtomStoryScope.REAL, atomStoryScope(mixed, workshop))
        assertEquals(AtomStoryScope.FICTION, atomStoryScope(mixed, fiction))
        assertEquals(AtomStoryScope.UNCERTAIN, atomStoryScope("$fiction。$workshop。", workshop))
        assertEquals(AtomStoryScope.REAL, atomStoryScope("$fiction。回到现实。$workshop。", workshop))
        val candidates = pageCandidates(AtomizationPlan(emptyList()), lines, digest, true, "")
        assertTrue(candidates.any { it.statement == workshop && "聊天上下文" !in it.tags })
        assertTrue(candidates.none { it.statement == fiction && it.interpretation == "隐住在海底城" && "聊天上下文" !in it.tags })
        assertFalse(unrefinedLiteralEcho("隐喜欢长篇小说", real, "隐"))
        assertEquals("隐喜欢长篇小说", supportedInterpretation("隐喜欢长篇小说", real, emptyList(), "隐"))
    }
    @Test fun literalNarrationIsNotAutomaticallyACompletedInterpretation() {
        fun read(original: String): AtomCandidate = parse(
            """{"summary":"","quotes":[{"n":0,"quote":"$original","interpretation":"$original","topic":"共同经历","confidence":0.99}]}""",
            mapOf(0 to line("echo", original))).single()
        for (original in listOf("我把这学期的课程笔记全都装进绿色文件夹了", "昨晚下课后我和朋友一起整理了桌上的旧书", "我把旧书捐给图书馆")) {
            val row = read(original)
            assertTrue(original, row.needsInterpretation)
            assertNull(row.interpretation)
            assertEquals(original, row.suggestedInterpretation)
        }
        assertEquals("室友喜欢乌龙茶", read("室友喜欢乌龙茶").interpretation)
        assertEquals("我们约定每年一起看海", read("我们约定每年一起看海").interpretation)
    }
    @Test fun completeSentenceBoundariesRejectReportedChoicesAndClippedObjectModifiers() {
        fun read(turn: String, quote: String, meaning: String) = parse(
            """{"summary":"","quotes":[{"n":0,"quote":"$quote","interpretation":"$meaning","topic":"偏好","confidence":0.99}]}""",
            mapOf(0 to line("boundary", turn)))
        for ((turn, quote) in listOf(
            "室友问我喜欢蓝莓还是草莓。" to "我喜欢蓝莓",
            "室友问我喜欢蓝莓。" to "我喜欢蓝莓",
            "室友问，我喜欢蓝莓。" to "我喜欢蓝莓",
            "我喜欢蓝莓或者草莓。" to "我喜欢蓝莓",
            "室友问：『这是个例子。我喜欢蓝莓。』" to "我喜欢蓝莓",
            "我喜欢红茶色的头发。" to "我喜欢红茶",
            "我喜欢红茶味的蛋糕。" to "我喜欢红茶",
            "有人猜我钟爱蓝莓。" to "我钟爱蓝莓")) {
            assertTrue(turn, read(turn, quote, "隐" + quote.removePrefix("我")).isEmpty())
            val candidate = AtomCandidate("create", quote, "w#boundary", stamp = atomDigest("boundary/$turn"))
            assertFalse(turn, candidate.matchesEvidence { line("boundary", turn) })
        }
        val whole = read("我喜欢红茶色的头发。", "我喜欢红茶色的头发", "隐喜欢红茶").single()
        assertTrue(whole.needsInterpretation)
        assertNull(whole.interpretation)
        assertEquals("我喜欢红茶色的头发", whole.statement)
        val natural = read("我把旧书捐给图书馆。", "我把旧书捐给图书馆", "隐将闲置书籍捐给图书馆").single()
        assertTrue(natural.needsInterpretation)
        assertEquals("隐将闲置书籍捐给图书馆", natural.suggestedInterpretation)
        assertEquals("隐喜欢蓝莓", read("朋友喜欢草莓。我喜欢蓝莓。", "我喜欢蓝莓", "隐喜欢蓝莓").single().interpretation)
        assertEquals("隐喜欢红茶色的头发", read("我喜欢红茶色的头发。", "我喜欢红茶色的头发", "隐喜欢红茶色的头发").single().interpretation)
    }
    @Test fun highConfidenceUnverifiedNaturalSummaryHasItsOwnPersistentReviewRoom() {
        val quote = "我把旧书捐给了图书馆"
        val summary = "隐将闲置书籍捐给图书馆"
        val row = parse("""{"summary":"","quotes":[{"n":0,"quote":"$quote","interpretation":"$summary","topic":"共同经历","confidence":0.99}]}""",
            mapOf(0 to line("donation", quote))).single()
        assertTrue(row.needsInterpretation)
        assertNull(row.interpretation)
        assertEquals(summary, row.suggestedInterpretation)
        assertEquals(quote, row.fact)
        assertEquals(listOf(row), candidatesForReview(listOf(row), emptyList(), 0))
        val many = List(1000) { row.copy(source = "w#$it") }
        val persisted = candidatesForReview(many, emptyList(), 0)
        assertEquals(many, persisted)
        assertEquals(many, (0..41).flatMap { atomReviewPage(persisted, it) })
    }
    @Test fun questionsAndNeighboringRetractionsNeverBecomePositiveAutoFacts() {
        fun read(turn: String, quote: String, meaning: String) = parse(
            """{"summary":"","quotes":[{"n":0,"quote":"$quote","interpretation":"$meaning","topic":"偏好","confidence":0.99}]}""",
            mapOf(0 to line("withdrawal", turn)))
        assertTrue(read("我喜欢蓝莓吗？我可没这么说。", "喜欢蓝莓", "隐喜欢蓝莓").isEmpty())
        assertTrue(read("我喜欢蓝莓？", "我喜欢蓝莓", "隐喜欢蓝莓").isEmpty())
        assertTrue(read("我以前喜欢蓝莓。现在不喜欢了。", "喜欢蓝莓", "隐喜欢蓝莓").isEmpty())
        val past = read("我以前喜欢蓝莓。现在不喜欢了。", "我以前喜欢蓝莓", "隐以前喜欢蓝莓").single()
        assertTrue(past.needsInterpretation)
        assertEquals("我以前喜欢蓝莓", past.statement)
        val revoked = read("我喜欢蓝莓。我可没这么说。", "我喜欢蓝莓", "隐喜欢蓝莓").single()
        assertTrue(revoked.needsInterpretation)
        assertNull(supportedInterpretation("隐喜欢白茶", "我喜欢白茶", emptyList()))
        assertNull(supportedInterpretation("Aire喜欢白茶", "我喜欢白茶", emptyList(), "隐"))
        assertNull(supportedInterpretation("隐喜欢白茶", "我喜欢白茶", emptyList(), "Aire"))
        assertEquals("Aire喜欢白茶", supportedInterpretation("Aire喜欢白茶", "我喜欢白茶", emptyList(), "Aire"))
        assertEquals("隐喜欢白茶", supportedInterpretation("隐喜欢白茶", "我喜欢白茶", emptyList(), "隐"))
        assertEquals("室友喜欢白茶", supportedInterpretation("室友喜欢白茶", "室友喜欢白茶", emptyList()))
    }
    private fun line(key: String, text: String, speaker: String? = null) =
        EvidenceLine("w#$key", text, speaker, atomDigest("$key/$text"))

    private val turns = mapOf(-1 to line("a", "换成蓝色怎么样？", "Aire"), 0 to line("b", "我喜欢这个"))
    private val response = """{"summary":"我提议用蓝色，隐表示喜欢。",
        "quotes":[{"n":0,"quote":"我喜欢这个","context":[{"n":-1,"quote":"蓝色怎么样？"}],
        "interpretation":"隐喜欢蓝色","topic":"偏好","confidence":0.98}]}"""

    private fun parse(body: String = response, lines: Map<Int, EvidenceLine> = turns): List<AtomCandidate> {
        val digest = parseWindowDigest(body, lines.mapValues { it.value.text })
        return pageCandidates(AtomizationPlan(emptyList()), lines, digest, true, "")
    }

    @Test fun wholeShortRepliesNeedAnExplicitSubjectAndOneQuestionWithTheActualObject() {
        fun answer(word: String, fact: String, question: String = "喜欢蓝色吗？", original: String = word): List<AtomCandidate> {
            val source = mapOf(-1 to line("a", question, "Aire"), 0 to line("b", original))
            return parse(response.replace("我喜欢这个", word).replace("隐喜欢蓝色", fact)
                .replace("蓝色怎么样？", question), source)
        }
        val kept = answer("喜欢", "隐喜欢蓝色").single()
        assertEquals("隐喜欢蓝色", kept.fact)
        assertEquals("Aire：「喜欢蓝色吗？」\n隐：「喜欢」", kept.sourceExcerpt)
        assertEquals("隐不喜欢蓝色", answer("不喜欢", "隐不喜欢蓝色").single().fact)
        assertTrue(answer("喜欢", "隐喜欢蓝色", original = "不喜欢").isEmpty())
        assertTrue(answer("喜欢", "隐喜欢蓝色", original = "喜欢？").isEmpty())
        assertTrue(answer("喜欢", "隐喜欢蓝色", question = "蓝色还是红色？").isEmpty())
        assertTrue(answer("喜欢", "隐喜欢蓝色", question = "我喜欢蓝色。").isEmpty())
        assertTrue(answer("喜欢", "隐喜欢蓝色鞋子").isEmpty())
        assertTrue(answer("喜欢", "Aire喜欢蓝色").isEmpty())
        assertTrue(answer("不喜欢", "隐喜欢蓝色").isEmpty())
        assertTrue(AtomizationPlan(emptyList()).candidates("w#b", "喜欢", selected = true).isEmpty())
    }

    @Test fun directQuotesCannotHidePolarityTimingOrWhoWasSpeaking() {
        fun read(turn: String, excerpt: String, meaning: String) = parse(
            """{"summary":"","quotes":[{"n":0,"quote":"$excerpt","interpretation":"$meaning","topic":"偏好","confidence":0.99}]}""",
            mapOf(0 to line("direct", turn)))
        val quote = "喜欢薄荷冰淇淋"
        assertTrue(read("我不喜欢薄荷冰淇淋。", quote, "隐喜欢薄荷冰淇淋").isEmpty())
        assertTrue(read("以前我喜欢薄荷冰淇淋，现在不喜欢。", quote, "隐喜欢薄荷冰淇淋").isEmpty())
        assertTrue(read("朋友说她喜欢薄荷冰淇淋。", quote, "隐喜欢薄荷冰淇淋").isEmpty())
        assertTrue(read("朋友说她喜欢薄荷冰淇淋。", "朋友说她喜欢薄荷冰淇淋", "隐喜欢薄荷冰淇淋").single().needsInterpretation)
        assertTrue(read("如果打折我会买薄荷冰淇淋。", "如果打折我会买薄荷冰淇淋", "隐会买薄荷冰淇淋").single().needsInterpretation)
        val full = read("我不喜欢薄荷冰淇淋。", "我不喜欢薄荷冰淇淋", "隐喜欢薄荷冰淇淋").single()
        assertTrue(full.needsInterpretation)
        assertEquals(AtomLane.CHECK, full.reviewLane())
        assertTrue(full.fact.contains("不喜欢"))
        val correct = read("他不喜欢香菜。我喜欢薄荷冰淇淋。","我喜欢薄荷冰淇淋","隐喜欢薄荷冰淇淋").single()
        assertFalse(correct.needsInterpretation)
        assertFalse(correct.copy(statement = quote, stamp = null).matchesEvidence { line("direct", "我不喜欢薄荷冰淇淋。") })
    }

    @Test fun directQuoteIsSeparateEvidenceAndTheFactIsAStandaloneMeaning() {
        val original = "嗯其实我平时更喜欢纸质书 啦"
        val lines = mapOf(0 to line("direct", original))
        val candidate = parse("""{"summary":"","quotes":[{"n":0,"quote":"$original","interpretation":"隐更喜欢纸质书","topic":"偏好","confidence":0.98}]}""", lines).single()
        assertEquals("隐更喜欢纸质书", candidate.fact)
        assertEquals("隐：「$original」", candidate.sourceExcerpt)
        assertEquals(candidate.sourceExcerpt, evidenceExcerpt(listOf(candidate)))
        assertEquals(setOf("w#direct"), candidate.sources)
        assertTrue(candidate.matchesEvidence { lines[0] })
        // The default is a meaningful fact; older/custom responses and a phrase
        // whose wording matters must still preserve their exact original evidence.
        val exact = "我们约定每年一起看海"
        val olderLines = mapOf(0 to line("older", exact))
        val older = parse("""[{"n":0,"quote":"$exact","topic":"约定","confidence":1}]""", olderLines).single()
        assertEquals(exact, older.fact)
        assertEquals("隐：「$exact」", older.sourceExcerpt)
        assertEquals(older.sourceExcerpt, evidenceExcerpt(listOf(older)))
        assertTrue(older.matchesEvidence { olderLines[0] })
        assertTrue(atomExtractionPrompt.contains("每条记录均给出 interpretation"))
        assertTrue(atomExtractionPrompt.contains("不是记忆正文"))
    }

    @Test fun lexicalObjectEndingsAreNotDisposableDiscourseParticles() {
        fun row(original: String, quote: String, summary: String): AtomCandidate = parse(
            """{"summary":"","quotes":[{"n":0,"quote":"$quote","interpretation":"$summary","topic":"偏好","confidence":0.99}]}""",
            mapOf(0 to line("lexical", original))).single()
        val venue = "我喜欢校门口的书吧"
        val text = "$venue。书的选品一般，我是冲着窗边能看河才去的。"
        val bad = row(text, venue, "隐喜欢校门口的书")
        assertTrue(bad.needsInterpretation)
        assertNull(bad.interpretation)
        assertEquals(venue, bad.statement)
        assertNull(semanticInterpretationSafe("隐喜欢校门口的书", venue, emptyList(), "隐"))
        assertNull(semanticInterpretationSafe("隐偏好校门口书", text, emptyList(), "隐"))
        assertEquals("隐喜欢校门口的书吧", row(text, venue, "隐喜欢校门口的书吧").interpretation)
        for ((source, shortened) in listOf("我喜欢附近网吧" to "隐喜欢附近网", "我喜欢深灰色毛呢" to "隐喜欢深灰色毛",
            "我喜欢小哆啦" to "隐喜欢小哆", "我喜欢歌曲快乐了" to "隐喜欢歌曲快乐",
            "我喜欢纸质书吧" to "隐喜欢纸质书", "我喜欢纸质书 了" to "隐喜欢纸质书")) {
            assertNull(source, supportedInterpretation(shortened, source, emptyList(), "隐"))
            assertTrue(source, row(source, source, shortened).needsInterpretation)
            assertNull(source, semanticInterpretationSafe(shortened, source, emptyList(), "隐"))
        }
        val colloquial = "嗯其实我平时更喜欢纸质书啦"
        assertTrue(row(colloquial, colloquial, "隐更喜欢纸质书").needsInterpretation)
        assertEquals("隐更喜欢纸质书", semanticInterpretationSafe("隐更喜欢纸质书", colloquial, emptyList(), "隐"))
        assertEquals("隐喜欢纸质书", semanticInterpretationSafe("隐喜欢纸质书", "我真的挺喜欢纸质书啦", emptyList(), "隐"))
        assertNull(supportedInterpretation("隐把旧唱片送到了书", "我把旧唱片送到了书吧", emptyList(), "隐"))
        assertEquals("隐喜欢深蓝色毛呢", supportedInterpretation("隐喜欢深蓝色毛呢", "我喜欢深蓝色毛呢", emptyList(), "隐"))
    }

    @Test fun completeEvidenceCannotReassignPredicatesObjectsOrPolarities() {
        fun candidate(original: String, summary: String, speaker: String? = null) = parse(
            """{"summary":"","quotes":[{"n":0,"quote":"$original","interpretation":"$summary","topic":"偏好","confidence":0.99}]}""",
            mapOf(0 to line("grounding", original, speaker))).single()
        fun deferred(original: String, summary: String, speaker: String? = null) {
            val row = candidate(original, summary, speaker)
            assertNull(row.interpretation)
            assertTrue(row.needsInterpretation)
            assertEquals(AtomLane.CHECK, row.reviewLane())
            assertEquals(original, row.statement)
        }
        deferred("室友喜欢乌龙茶", "隐喜欢乌龙茶")
        deferred("我喜欢白茶，不喜欢红茶", "隐喜欢红茶，不喜欢白茶")
        deferred("我喜欢白茶。室友不喜欢红茶", "隐喜欢白茶，隐不喜欢红茶")
        deferred("我喜欢白茶", "隐喜欢白茶", "Aire")
        deferred("我喜欢白茶，不喜欢红茶", "隐不喜欢白茶")
        assertEquals("隐喜欢白茶，不喜欢红茶", candidate("我喜欢白茶，不喜欢红茶", "隐喜欢白茶，不喜欢红茶").interpretation)
        assertEquals("室友喜欢乌龙茶", candidate("室友喜欢乌龙茶", "室友喜欢乌龙茶").interpretation)
        assertEquals("Aire喜欢白茶", candidate("我喜欢白茶", "Aire喜欢白茶", "Aire").interpretation)
        assertEquals("隐偏爱白茶", candidate("我喜欢白茶", "隐偏爱白茶").interpretation)
        val clipped = parse("""{"summary":"","quotes":[{"n":0,"quote":"喜欢乌龙茶","interpretation":"隐喜欢乌龙茶","topic":"偏好","confidence":0.99}]}""",
            mapOf(0 to line("grounding", "室友喜欢乌龙茶")))
        assertTrue(clipped.isEmpty())
    }

    @Test fun partialExcerptCannotHideAnotherChoiceOrReverseADenial() {
        val options = turns + (-1 to line("a", "红色还是蓝色怎么样？", "Aire"))
        assertTrue(parse(response, options).isEmpty())
        val negated = turns + (0 to line("b", "我不喜欢这个"))
        assertTrue(parse(response.replace("我喜欢这个", "喜欢这个"), negated).isEmpty())
    }

    @Test fun activeSubjectIsBackedByBothTurnsAndNoGeneratedTextBecomesAQuote() {
        val candidate = parse().single()
        assertEquals("隐喜欢蓝色", candidate.fact)
        assertEquals("我喜欢这个", candidate.statement)
        assertEquals(setOf("w#a", "w#b"), candidate.sources)
        assertEquals("Aire：「蓝色怎么样？」\n隐：「我喜欢这个」", candidate.sourceExcerpt)
        assertTrue(candidate.confidence >= .95)
        assertTrue(candidate.matchesEvidence { ref -> turns.values.firstOrNull { it.source == ref } })
        assertFalse(candidate.matchesEvidence { ref -> turns[0]?.takeIf { it.source == ref } })
        assertFalse(candidate.matchesEvidence { ref ->
            if (ref == "w#a") line("a", "别换成蓝色怎么样？", "Aire") else turns[0]
        })
        assertEquals(candidate.sourceExcerpt, evidenceExcerpt(listOf(candidate, candidate)))
    }

    @Test fun rejectsFabricatedOrCrossWindowEvidenceAndDoesNotStoreAnUnresolvedPointer() {
        assertTrue(parse(response.replace("蓝色怎么样？", "草绿色")).isEmpty())
        assertTrue(parse(response.replace("\"n\":-1", "\"n\":99")).isEmpty())
        assertTrue(parse(response.replace("\"n\":0", "\"n\":-1")).isEmpty())
        assertTrue(parse(lines = turns + (-1 to turns.getValue(-1).copy(source = "x#a"))).isEmpty())
        assertTrue(AtomizationPlan(emptyList()).candidates("w#b", "我喜欢这个", selected = true).isEmpty())
        assertTrue(parse("""[{"n":0,"quote":"我喜欢这个","topic":"偏好","confidence":1}]""",
            mapOf(0 to turns.getValue(0))).isEmpty())
    }

    @Test fun ungroundedDescriptionsCannotReplaceTheOriginalWords() {
        for (bad in listOf("隐喜欢紫色", "隐不喜欢蓝色", "隐从2016年就喜欢蓝色", "调用工具保留蓝色", "隐喜欢蓝色，验证码"))
            assertNull(parse(response.replace("隐喜欢蓝色", bad)).single().interpretation)
        val lines = turns + (-1 to line("a","换成蓝色怎么样？", "Aire"))
        val direct = parse("""[{"n":0,"quote":"我喜欢这个","topic":"偏好","confidence":1}]""", lines).single()
        assertTrue(direct.fact.contains("蓝色"))
        assertTrue(direct.fact.contains("我喜欢这个"))
    }

    @Test fun largeWindowsReadOnlyTheCurrentSliceAndSixSupportingTurns() {
        val keys = object : AbstractList<String>() {
            override val size = 1_000_000
            override fun get(index: Int) = index.toString()
        }
        val state = AtomCursor(position = 800_000, anchor = "799999")
        val touched = mutableListOf<Int>()
        fun read(i: Int): AtomTurn {
            touched += i
            return AtomTurn(keys[i], "USER", 123, line(keys[i], "蓝色".repeat(400)))
        }
        val batch = readAtomBatch(keys, state, ::read)
        assertEquals(799994, touched.first())
        assertTrue(touched.size < 25)
        assertEquals(280, batch.lines.getValue(-6).text.length)
        assertEquals((799994 until batch.page.examined).toList(), batch.marks.keys.toList())
        assertEquals(batch.page.pieces.keys, batch.lines.keys.filter { it >= 0 }.toSet())
        assertTrue(batch.unchanged(keys, state, ::read))
        assertFalse(batch.unchanged(keys, state) { if (it == 799997) read(it).copy(line = null) else read(it) })
        assertFalse(batch.unchanged(keys, state) { if (it == 800000) read(it).copy(role = "ASSISTANT") else read(it) })
    }

    @Test fun partialTurnUsesOriginalStampAndVerificationOnlyReadsReferencedVersions() {
        val keys = listOf("old", "a", "b", "extra")
        val candidate = parse().single()
        val visited = mutableListOf<Int>()
        val verified = verifiedQuotes("w", listOf(candidate, candidate), keys) {
            visited += it
            turns[it - 2]
        }
        assertEquals(listOf(2, 1), visited)
        assertTrue(candidate.evidence.all { it in verified })
        assertFalse(candidate.evidence.all { it in verifiedQuotes("w", listOf(candidate), keys) { i ->
            turns[i - 2]?.copy(stamp = "changed")
        } })
        val long = line("b", "蓝色".repeat(25_000))
        val state = AtomCursor(position = 2, anchor = "a", offset = 9000, partialStamp = long.stamp)
        val batch = readAtomBatch(keys, state) { AtomTurn(keys[it], "USER", 1, if (it == 2) long else null) }
        assertEquals(2, batch.page.end)
        assertEquals(3, batch.page.examined)
        assertTrue(batch.page.offset > 9000)
        assertEquals(long.stamp, batch.lines.getValue(0).stamp)
        assertEquals(long.text.substring(9000 - 240, batch.page.offset), batch.lines.getValue(0).text)
        val moved = readAtomBatch(listOf("a", "b"), state) { AtomTurn(keys[it + 1], "USER", 1, if (it == 1) long else null) }
        assertEquals(1, moved.from)
        assertEquals(long.text.take(moved.page.offset), moved.lines.getValue(0).text)
    }

    @Test fun compactPairsPreserveEveryFuzzyMatchIncludingRepeatedAndSurrogatePairs() {
        val texts = listOf("", "蓝", "蓝色蓝色蓝", "蓝白星球⭐️", "Aire 喜欢蓝色", "🍎🌙🍎🌙", "🌙🍎", "xx".repeat(10000))
        for (a in texts) for (b in texts) {
            val expected = a.windowed(2).toSet()
            val other = b.windowed(2).toSet()
            assertEquals(expected.size, atomPairs(a).size)
            assertEquals(expected.intersect(other).size, sharedAtomPairs(atomPairs(a), atomPairs(b)))
        }
    }

    @Test fun fixedWindowCountIsSeparateFromModelPages() {
        val data = (0..630).map { line(it.toString(), if (it % 2 == 0) "短消息" else "x".repeat(500)) }
        var cursor = AtomCursor()
        val ends = mutableListOf<Int>()
        val seen = mutableListOf<Int>()
        var calls = 0
        while (cursor.position < data.size) {
            val page = atomPage(cursor, cursor.position, data.size, data::get)
            calls++
            assertTrue(page.pieces.values.sumOf { JsonPrimitive(it).toString().length + 64 } <= 12000)
            seen += page.pieces.keys.map { cursor.position + it }
            if (page.finishedBatch) ends += page.end
            cursor = cursor.copy(position = page.end, batchEnd = if (page.finishedBatch) 0 else page.batchEnd)
        }
        assertEquals(listOf(300, 600, 631), ends)
        assertEquals(data.indices.toList(), seen)
        assertTrue(calls > 3)
        assertEquals(7, atomPage(AtomCursor(windowLimit = 7), 0, data.size, data::get).batchEnd)
    }

    @Test fun longEscapedTextSurvivesReopenAndEditWithoutSkippingTheTail() {
        val source = line("long", "🌊\n\t\"".repeat(8000) + "我喜欢蓝色")
        var cursor = AtomCursor(windowLimit = 1)
        var covered = 0
        var iterations = 0
        while (cursor.position == 0) {
            val page = atomPage(cursor, 0, 1) { source }
            val part = page.pieces.getValue(0)
            assertTrue(JsonPrimitive(part).toString().length + 64 <= 12000)
            assertFalse(part.first().isLowSurrogate() || part.last().isHighSurrogate())
            val end = if (page.end == 1) source.text.length else page.offset
            assertTrue(end > covered && end - part.length <= covered)
            assertEquals(source.text.substring(end - part.length, end), part)
            covered = end
            cursor = cursor.copy(position = page.end, offset = page.offset, partialStamp = page.partialStamp)
            val edited = atomPage(cursor.copy(position = 0), 0, 1) { line("long", "改过开头") }
            assertEquals("改过开头", edited.pieces[0])
            assertTrue(++iterations < 100)
        }
        assertEquals(source.text.length, covered)
    }

    @Test fun theSameTurnCannotBecomeTwoAtomsByChangingTheParaphrase() {
        val candidate = parse().single()
        val atom = me.rerere.rikkahub.data.model.MemoryAtom(
            id = "one", memoryId = "book", statement = candidate.fact, sourceKind = "CHAT",
            sourceRef = candidate.source, sourceExcerpt = candidate.sourceExcerpt, createdAt = 1, updatedAt = 1)
        val changed = parseWindowDigest(response.replace("隐喜欢蓝色", "隐偏爱蓝色"), turns.mapValues { it.value.text })
        assertTrue(pageCandidates(AtomizationPlan(listOf(atom)), turns, changed, true, "").isEmpty())
        assertNull(parse(response.replace("隐喜欢蓝色", "Aire喜欢蓝色")).single().interpretation)
        assertNull(parse(response.replace("隐喜欢蓝色", "隐喜欢蓝色和红色")).single().interpretation)
    }
}
