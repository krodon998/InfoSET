package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.encodeVotes
import me.rerere.rikkahub.data.model.recallVotes
import org.junit.Assert.*
import org.junit.Test

class RecallIntentTest {
    private fun atom(id: String, line: String, source: String = id) =
        MemoryAtom(id, "only", line, sourceKind = "CHAT", sourceRef = "$source#msg", createdAt = 1, updatedAt = 1)
    private fun recall(query: String, rows: List<MemoryAtom>, budget: Int = 4000) =
        AtomicMemoryRecallEngine.recall(rows, query, budget, intent = RecallIntent(query, setOf("archived")))

    @Test fun canonicalChatLocatorIsNotConversationTextButRealContentAndArchiveStillBlock() {
        // Deterministically generated synthetic UUID with a Luhn-matching substring.
        val w="1528d430-ac70-4484-9497-84339f6d3a8a"
        val m="3265149e-9096-4e83-a7dd-0b0483d48a91"
        val i=RecallIntent("记得青岛的周末安排吗")
        assertTrue(i.maintenanceRestricted(w))
        val safe=atom("a","周末去青岛看海").copy(sourceRef="$w#$m")
        assertFalse(i.personal(safe)); assertFalse(i.maintenanceRestricted(safe)); assertTrue(i.accepts(safe))
        assertTrue(RecallIntent("",setOf(w)).maintenanceRestricted(safe))
        assertTrue(i.maintenanceRestricted(safe.copy(statement="原话中出现 "+w)))
        assertTrue(i.maintenanceRestricted(safe.copy(sourceExcerpt=w)))
        assertTrue(i.maintenanceRestricted(safe.copy(tags=listOf(w))))
        assertTrue(i.maintenanceRestricted(safe.copy(sourceRef="外部备注:"+w)))
        assertTrue(i.maintenanceRestricted(safe.copy(sourceKind="IMPORT")))
    }

    @Test fun explicitShortEntityUsesExactLowBudgetLocalRecallWithoutUnlockingSensitiveOrArchivedRows() {
        val rows = listOf(atom("match", "青岛海边看过日落"), atom("structured", "周末游玩").copy(place = "青岛"),
            atom("archived", "青岛海边的旧记忆"), atom("private", "青岛私密日记"),
            atom("emotion", "青岛让我很伤心"), atom("other", "海口看过日落").copy(pinned = true),
            atom("quote-only", "其他记录").copy(sourceExcerpt = "青岛"))
        for (q in listOf("青岛呢？", "青岛？", "青岛呢")) {
            val intent = RecallIntent(q)
            assertFalse(q, intent.quiet)
            assertTrue(intent.short && !intent.archiveAllowed && intent.localEntityOnly)
            assertEquals(1, intent.limit); assertEquals(192, intent.budget)
            val selected = recall(q, rows)
            assertEquals(listOf("match"), selected.candidates.filter { it.injected }.map { it.atom.id })
            assertTrue(selected.tokens in 1..192)
            assertEquals(setOf("match", "structured"), selected.candidates.map { it.atom.id }.toSet())
            assertTrue(vectorCandidates(q, rows).isEmpty())
        }
        for (q in listOf("呜呜", "老公", "老公呢？", "抱抱呢？", "测试呢？")) {
            assertTrue(q, RecallIntent(q).quiet)
            assertEquals("", recall(q, rows).content)
        }
    }

    @Test fun explicitSoftwareCrashDoesNotHideOrdinaryTechnicalHistoryOrRelaxPsychologicalProtection() {
        val focus = RecallIntent("应用崩溃后草稿保存")
        val technical = atom("technical", "应用崩溃后草稿本地保存")
        assertFalse(focus.personal(technical)); assertTrue(focus.accepts(technical))
        assertTrue(focus.relevance(technical) > 0.0)
        for (text in listOf("我崩溃了", "应用崩溃后我也崩溃了", "应用崩溃让我很伤心", "我的情绪系统崩溃", "软件崩溃后私密日记"))
            assertTrue(text, focus.personal(atom("bad", text)))
        val result = recall("应用崩溃后草稿保存", listOf(technical, atom("sensitive", "应用崩溃让我很伤心，草稿保存")))
        assertEquals(listOf("technical"), result.candidates.filter { it.injected }.map { it.atom.id })
    }

    @Test fun conversationalCuesCannotSummonPinnedOrSensitiveHistory() {
        val rows = (0..60).map { atom("p$it", "这个家 老公 测试 呜呜呜 归档旁支 $it").copy(pinned = true) }
        for (msg in listOf("呜呜呜", "老公", "测试", "这个家还很差", "这个", "老公，呜呜呜…", "这个家还很差。")) {
            assertFalse(RecallIntent(msg).archiveAllowed)
            assertEquals(msg, "", recall(msg, rows).content)
            assertEquals(0, recall(msg, rows).tokens)
        }
    }

    @Test fun referentialFollowupsUseOnlyNearbyNonSensitiveTopic() {
        val previous = "之前的待办提醒时间"
        val inherited = RecallIntent(contextualRecallQuery("那个呢？", previous))
        assertFalse(inherited.quiet)
        assertFalse(inherited.archiveAllowed)
        assertTrue(inherited.relevance("待办提醒时间") > 0.0)
        for (cue in listOf("呜呜", "老公", "测试", "谢谢")) {
            assertEquals(cue, contextualRecallQuery(cue, previous))
        }
        assertEquals("那个呢？", contextualRecallQuery("那个呢？", "私密日记的待办提醒"))
        assertEquals("那个呢？", contextualRecallQuery("那个呢？", null))
    }

    @Test fun sameTopicDoesNotUnlockPrivateOrArchivedMaterials() {
        val rows = listOf(atom("ok", "待办创建报错"), atom("archived", "新增待办失败"),
            atom("third", "创建任务清单发生异常").copy(tags = listOf("成人")),
            atom("fourth", "待办创建报错后情绪低落"), atom("fifth", "待办创建失败，私密日记"),
            atom("no", "这个家里有网络").copy(pinned = true, sourceExcerpt = "待办创建报错"))
        val picked = recall("以前的待办创建错误怎么处理", rows).candidates.map { it.atom.id }
        assertEquals(listOf("ok"), picked)
    }

    @Test fun capsSourcesTokensAndNearDuplicatesAndUsesEventTime() {
        val query = "之前的待办提醒时间给我查一下"
        val now = System.currentTimeMillis()
        val rows = (1..22).map { atom("$it", "待办提醒时间改成 $it 点", "src${it % 4}").copy(occurredAt = now / 2) } +
            atom("new", "待办提醒时间改成 23 点").copy(occurredAt = now)
        val picked = recall(query, rows).candidates.filter { it.injected }
        assertEquals("new", picked.first().atom.id)
        assertTrue(picked.size in 2..6)
        assertTrue(picked.groupBy { it.atom.recallSource() }.all { it.value.size <= 2 })
        assertEquals("", recall(query, rows, 3).content)
        assertTrue(recall(query, rows, 116).tokens <= 116)
        assertTrue(sameRecallEvidence("本周的待办提醒时间改成晚上九点钟", "本周的待办提醒时间改成晚上九点钟了。"))
        assertFalse(sameRecallEvidence("本周的待办提醒时间改成晚上9点钟", "本周的待办提醒时间改成晚上8点钟"))
    }

    @Test fun genericVerbsCannotStandInForRequestedSubjects() {
        assertEquals(0.0, RecallIntent("创建订单").relevance("创建账号"), 0.0)
        assertEquals(0.0, RecallIntent("喜欢画画").relevance("喜欢运动"), 0.0)
        assertTrue(RecallIntent("喜欢画画").relevance("喜欢画画和旅行") > 0.0)
    }

    @Test fun explicitVectorsRankLocallyAndBoundColdCacheWork() {
        val rows = List(500) { atom("id$it", "第$it 颗星星") } + listOf(
            atom("match", "待办提醒时间"), atom("copy", "待办提醒时间"),
            atom("sensitive", "待办提醒时间 私密日记"), atom("private", "待办提醒时间 伤心"),
        )
        val result = vectorCandidates("之前的待办提醒时间", rows)
        assertEquals(1, result.size)
        val abundant = List(100) { atom("new$it", "待办提醒时间 $it") }
        assertEquals(48, vectorCandidates("之前我的待办提醒时间有什么变化", abundant).size)
        assertEquals(8, vectorCandidates("待办提醒", abundant).size)
        assertEquals(1, result.count { it.statement == "待办提醒时间" })
        assertEquals("待办提醒时间", result.first().statement)
        assertFalse(result.any { it.id in listOf("sensitive", "private") })
        assertTrue(vectorCandidates("呜呜呜", rows).isEmpty())
    }

    @Test fun structuredSubjectMatchesWithoutTreatingSourceExcerptAsEvidence() {
        val cue = "之前的星图观测地点是什么？查一下"
        val matched = atom("match", "周末去了一趟").copy(topic = "星图观测地点")
        val sourceOnly = atom("source", "与查询无关").copy(sourceExcerpt = "星图观测地点")
        val hidden = matched.copy(id = "private", tags = listOf("私密"))
        val ranked = recall(cue, listOf(sourceOnly, matched, hidden)).candidates.filter { it.injected }
        assertEquals(listOf("match"), ranked.map { it.atom.id })
    }

    @Test fun undatedImportedAndRepeatedSeparateEventsAreNotCollapsedOrRankedByImportTime() {
        val now = 1_800_000_000_000L
        val cue = "以前的星图观测地点是什么？查一下"
        val base = atom("a", "星图观测地点是公园")
        val imported = base.copy(id = "b", sourceRef = "another#msg", createdAt = now, importedAt = now)
        val known = base.copy(id = "c", sourceRef = "dated#msg", occurredAt = now - 86400000L)
        val ranked = AtomicMemoryRecallEngine.recall(listOf(base, imported, known), cue, 1200,
            intent = RecallIntent(cue), now = now).candidates.filter { it.injected }
        assertEquals("c", ranked.first().atom.id)
        assertEquals(setOf("a", "b", "c"), ranked.map { it.atom.id }.toSet())
    }

    @Test fun negativeFeedbackSuppressesPassiveRepeatsAndSurvivesRoundTrip() {
        val item = atom("bad", "星系记忆合并").copy(negativeFeedbackCount = 1)
        assertEquals("", recall("记忆合并", listOf(item)).content)
        val ids = listOf("a", "b")
        assertEquals(mapOf("a" to "过度召回"), mapOf("a" to "过度召回").encodeVotes().recallVotes(ids))
        assertEquals(2, "HELPFUL".recallVotes(ids).size)
    }

    @Test fun embeddingsRejectArchivedReferencesSensitiveQueriesAndSingleSourceFloods() {
        val link = "0ec690d0-6a3c-44ec-b9cb-dbee250b921c"
        val focus = RecallIntent("之前的日程提醒", setOf(link))
        assertTrue(focus.sensitive("source=$link#msg"))
        assertTrue(focus.sensitive("已归档旁支摘要 日历"))
        assertTrue(focus.sensitive("4111 1111 1111 1111"))
        val rows = List(60) { atom("$it", "日程提醒 $it", "a") } +
            atom("archived", "日历提醒", link) + atom("derived", "日历提醒 $link") +
            atom("mixed", "日程提醒").copy(people = listOf("私密"))
        assertEquals(4, vectorCandidates("之前的日程提醒", rows, setOf(link)).size)
        assertTrue(vectorCandidates("查一下上次情绪低落时的日程提醒", rows).isEmpty())
        assertTrue(vectorCandidates("以前的邮箱地址", rows).isEmpty())
    }
}
