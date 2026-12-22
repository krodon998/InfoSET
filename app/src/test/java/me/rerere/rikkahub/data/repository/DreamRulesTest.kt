package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class DreamRulesTest {
    private fun row(text: String) = MemoryAtom("a", "pair", text, sourceKind = "CHAT", sourceRef = "c#m",
        createdAt = 1, updatedAt = 1)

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
}
