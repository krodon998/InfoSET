package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class DreamRulesTest {
    private fun row(text: String) = MemoryAtom("a", "pair", text, sourceKind = "CHAT", sourceRef = "c#m",
        createdAt = 1, updatedAt = 1)

    @Test fun selectedReviewKeepsUncertainChangesOutOfAutomaticWrites() {
        val quote = "我喜欢看星星"
        val duplicate = row("我喜欢喜欢看星星")
        assertEquals(DreamDecision(DreamEdit.COMPACT, quote), reviewDreamEdit(duplicate, quote, quote, false))
        assertNull(reviewDreamEdit(duplicate, quote, "我不喜欢看星星", false))
        assertNull(reviewDreamEdit(duplicate.copy(sourceKind = "MARKDOWN"), quote, quote, false))
        val cue = row("继续")
        assertEquals(DreamEdit.RETIRE, reviewDreamEdit(cue, "继续", null, true)?.edit)
        assertNull(reviewDreamEdit(cue.copy(tags = listOf("约定")), "继续", null, true))
        assertNull(reviewDreamEdit(cue, "继续写下这个故事", null, true))
        assertNull(reviewDreamEdit(cue.copy(pinned = true), "继续", null, true))
    }

    @Test fun onlyCorrectFromSourceAndNeverGuessWhichCopy() {
        val atom = row("窗外花开的很漂亮")
        val original = "窗外花开得很漂亮"
        assertEquals(DreamDecision(DreamEdit.CORRECT, original), localDreamEdit(atom, original))
        assertNull(localDreamEdit(atom, "$original\n窗外花开的很漂靓"))
        assertNull(decideDreamEdit(atom, "另一句话", original))
        assertNull(localDreamEdit(row("我今天要喝热茶"), "他今天要喝热茶"))
        assertNull(localDreamEdit(row("我今天想喝热茶"), "我今天不喝热茶"))
        assertNull(localDreamEdit(row("今天晚上8点见"), "今天晚上9点见"))
        assertNull(localDreamEdit(atom.copy(pinned = true), original))
        assertNull(localDreamEdit(atom.copy(importance = .9), original))
    }

    @Test fun compactionAndRetirementRequireExactChatEvidence() {
        val sentence = "明天带把伞。"
        assertEquals(DreamDecision(DreamEdit.COMPACT, sentence), localDreamEdit(row(sentence.repeat(2)), sentence))
        assertNull(localDreamEdit(row(sentence.repeat(2)), sentence.repeat(2)))
        assertEquals(DreamEdit.RETIRE, localDreamEdit(row("[图片]"), "[图片]")?.edit)
        assertNull(localDreamEdit(row("[图片]"), "[图片] 清单"))
        assertNull(localDreamEdit(row("[图片]").copy(sourceKind = "MARKDOWN"), "[图片]"))
        assertNull(localDreamEdit(row("[图片]").copy(positiveFeedbackCount = 1), "[图片]"))
        assertNull(localDreamEdit(row("[图片]").copy(relations = listOf("b")), "[图片]"))
    }

    @Test fun completeSourceCanFixTwoTyposOrRetireAnEmptyTransient() {
        val quote = "晚霞落在窗外的树梢上，花园里的花开得很漂亮。"
        val captured = row(quote.replace("梢", "稍").replace("得", "的"))
        assertEquals(DreamDecision(DreamEdit.CORRECT, quote), localDreamEdit(captured, quote))
        assertNull(decideDreamEdit(captured, "后来：$quote", quote))
        assertNull(localDreamEdit(captured.copy(people = listOf("树稍")), quote))
        assertEquals(DreamEdit.RETIRE, localDreamEdit(row("测试一下"), "测试一下")?.edit)
        assertNull(localDreamEdit(row("测试一下").copy(tags = listOf("重要")), "测试一下"))
        assertNull(localDreamEdit(row("测试一下"), "测试一下通知"))
    }
    @Test fun editsUseMultipleQuotesAndDoNotReverseMeaning() {
        val a = row("我喜欢这个")
        val lines = listOf("换成蓝色怎么样")
        assertEquals("隐喜欢蓝色", evidenceEdit(a, a.statement, lines, "隐喜欢蓝色", null, "隐")?.text)
        assertEquals("Aire喜欢蓝色", evidenceEdit(a, a.statement, lines, "Aire喜欢蓝色", null, "Aire")?.text)
        assertNull(evidenceEdit(a, a.statement, lines, "隐喜欢蓝色", null, "Aire"))
        assertNull(evidenceEdit(a, a.statement, lines, "Aire喜欢蓝色", null, "隐"))
        assertNull(evidenceEdit(a, a.statement, lines, "隐喜欢蓝色", null))
        assertNull(evidenceEdit(a, a.statement, lines, "隐不喜欢蓝色", null))
        assertNull(evidenceEdit(a, a.statement, lines, "隐喜欢红色", null))
        assertNull(evidenceEdit(a, a.statement, lines, null, "找不到指代"))
        assertEquals(DreamEdit.RETIRE, evidenceEdit(a, a.statement, emptyList(), null, "单句无法定位指代")?.edit)
        assertNull(evidenceEdit(a.copy(pinned = true), a.statement, emptyList(), null, "单句无法定位指代"))
    }
}
