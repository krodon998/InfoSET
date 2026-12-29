package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class CurrentStateRecallIntentTest {
    private fun row(id:String,s:String,date:Long?=null)=MemoryAtom(id,"fixture",s,sourceKind="CHAT",
        sourceRef="$id#turn",occurredAt=date,createdAt=1,updatedAt=1)
    private fun injected(q:String,rows:List<MemoryAtom>)=AtomicMemoryRecallEngine.recall(rows,q,640,
        intent=RecallIntent(q,setOf("archived"))).candidates.filter{it.injected}.map{it.atom.id}
    @Test fun explicitChangeBeatsHistoricDefaultEvenForUndatedImportedRows() {
        val rows=listOf(row("a","隐做木刻版画偏爱棉纸"),row("z","隐做木刻改用竹纸，因为棉纸太吃墨"),
            row("unrelated","隐做内页改用薄棉纸"),row("archived","隐做木刻目前改用胶版纸"))
        assertEquals(listOf("z"),injected("做木刻现在用什么纸？",rows))
    }
    @Test fun currentQuestionKeepsDefaultAndNamedExceptionInScope() {
        val rows=listOf(row("a","工作坊寄版子的地址由北门值班室改为南门书店"),
            row("z","给隐寄版子，平时由南门书店代收，下雨由隐去工作坊自取"),
            row("outsider","下雨改为就近避雨"),row("other","海报目前改寄工作坊，下雨则自取"))
        assertEquals("z",injected("工作坊寄版子现在一般寄到哪儿，下雨有什么不同？",rows).first())
    }
    @Test fun askAboutAnOutcomeNotAnEarlierDueDateOrAnotherOwner() {
        val rows=listOf(row("a","阿葵借走蓝色滚筒，约在下周排印前归还"),
            row("z","阿葵已经归还滚筒，隐的伞也找回来了"),
            row("unrelated","阿良已经归还蓝色滚筒"),
            row("color","阿葵已经归还红色滚筒"),row("promise","阿葵已经约好周五归还蓝色滚筒"))
        val q="阿葵的蓝色滚筒后来还了吗？"
        assertEquals("z",injected(q,rows).first())
        val policy=requireNotNull(RecallStateQuestion.parse(q))
        for(i in listOf(0,2,3,4)) assertEquals(0.0,policy.match(rows[i].statement).answer,0.0)
    }
    @Test fun independentTopicAndHistoryQuestionsStayOnOriginalPolicy() {
        assertNull(RecallStateQuestion.parse("最早打印说明用什么纸？"))
        assertNull(RecallStateQuestion.parse("后来怎么样？"))
        assertNull(RecallStateQuestion.parse("价格贵吗？"))
        val q="班车总站现在的路线？"
        val rows=listOf(row("older","班车总站的路线走东线",1),row("newer","班车总站的路线走南线",864000000L),
            row("quote-only","另有一条通知",99999999999L).copy(sourceExcerpt="班车总站的路线现在改走西线"),
            row("vault","班车总站的路线在私密日记"),row("archived","班车总站的路线改走西线"))
        val clocks=mapOf("older#turn" to me.rerere.rikkahub.data.archive.ChatMessageTime("date","2024-05-04",null),
            "newer#turn" to me.rerere.rikkahub.data.archive.ChatMessageTime("date","2024-05-19",null))
        val selected=AtomicMemoryRecallEngine.recall(rows.map { it.copy(occurredAt=null) },q,640,
            intent=RecallIntent(q,setOf("archived")),mentionClocks=clocks)
        assertEquals("newer",selected.candidates.first { it.injected }.atom.id)
        assertTrue(injected("哈哈",rows).isEmpty())
    }
}
