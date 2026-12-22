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

    @Test fun conversationalCuesCannotSummonPinnedOrSensitiveHistory() {
        val rows = (0..60).map { atom("p$it", "这个家 老公 测试 呜呜呜 归档旁支 $it").copy(pinned = true) }
        for (msg in listOf("呜呜呜", "老公", "测试", "这个家还很差", "这个", "老公，呜呜呜…", "这个家还很差。")) {
            assertFalse(RecallIntent(msg).archiveAllowed)
            assertEquals(msg, "", recall(msg, rows).content)
            assertEquals(0, recall(msg, rows).tokens)
        }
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
        assertEquals(48, result.size)
        assertEquals(1, result.count { it.statement == "待办提醒时间" })
        assertEquals("待办提醒时间", result.first().statement)
        assertFalse(result.any { it.id in listOf("sensitive", "private") })
        assertTrue(vectorCandidates("呜呜呜", rows).isEmpty())
    }

    @Test fun negativeFeedbackSuppressesPassiveRepeatsAndSurvivesRoundTrip() {
        val item = atom("bad", "星系记忆合并").copy(negativeFeedbackCount = 1)
        assertEquals("", recall("记忆合并", listOf(item)).content)
        val ids = listOf("a", "b")
        assertEquals(mapOf("a" to "过度召回"), mapOf("a" to "过度召回").encodeVotes().recallVotes(ids))
        assertEquals(2, "HELPFUL".recallVotes(ids).size)
    }
}
