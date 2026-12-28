package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class GroupSynthesisTest {
    private fun atom(id: String, text: String) = MemoryAtom(id, "library", text, topic = "视觉偏好",
        sourceKind = "CHAT", sourceRef = "w#$id", sourceExcerpt = text, tags = listOf("偏好"),
        createdAt = 1L, updatedAt = 1L)

    @Test fun groupRetainsEveryDonorAndRejectsOmittedOrInventedEvidence() {
        val a = atom("a", "偏好蓝色星图")
        val b = atom("b", "偏好柔和光环")
        val c = atom("c", "偏好漂浮粒子")
        val text = "星图偏好蓝色、柔和光环与漂浮粒子"
        assertEquals(text, groupSynthesisText(a, listOf(b,c), text, "theme"))
        assertTrue(autoGroupSynthesis(a, listOf(b,c), text, "theme"))
        assertNull(groupSynthesisText(a, listOf(b,c), "星图偏好蓝色与柔和光环", "theme"))
        assertNull(groupSynthesisText(a, listOf(b,c), "$text 100倍", "theme"))
        assertNull(groupSynthesisText(a, listOf(b,c), listOf(c,a,b).joinToString("；") { it.statement }, "theme"))
        assertNull(groupSynthesisText(a, listOf(b,b), text, "theme"))
        assertNull(groupSynthesisText(a, listOf(b,c.copy(pinned = true)), text, "theme"))
        assertNull(groupSynthesisText(a, listOf(b,c.copy(event = "独立旅行")), text, "theme"))
        assertNull(groupSynthesisText(a, listOf(b,c.copy(memoryId = "private")), text, "theme"))
    }

    @Test fun distinctMentionDatesAndPolarityCannotBeAutoMerged() {
        val a = atom("a", "偏好蓝色星图").copy(occurredAt = 1L)
        val b = atom("b", "偏好柔和光环").copy(occurredAt = 2L)
        val c = atom("c", "偏好漂浮粒子").copy(occurredAt = 3L)
        val text = "星图偏好蓝色、柔和光环与漂浮粒子"
        assertEquals(text, groupSynthesisText(a, listOf(b,c), text, "theme"))
        assertFalse(autoGroupSynthesis(a, listOf(b,c), text, "theme"))
        val no = atom("c", "不喜欢漂浮粒子")
        val sameTime = listOf(b.copy(occurredAt = 1L), no.copy(occurredAt = 1L))
        assertNull(groupSynthesisText(a, sameTime, text, "theme"))
        val preserved = "星图偏好蓝色与柔和光环，不喜欢漂浮粒子"
        assertEquals(preserved, groupSynthesisText(a, sameTime, preserved, "theme"))
        assertFalse(autoGroupSynthesis(a, sameTime, preserved, "theme"))
    }

    @Test fun sameSubjectStableClaimsBridgeTopicsOnlyWithEvidenceAndConfirmation() {
        val a = atom("a", "最喜欢萨拉马戈的小说").copy(topic = "作家", occurredAt = 1L)
        val b = atom("b", "共读萨拉马戈的小说").copy(topic = "共读", occurredAt = 2L)
        val c = atom("c", "习惯阅读萨拉马戈英文小说").copy(topic = "阅读习惯", occurredAt = 3L)
        val text = "最喜欢萨拉马戈的小说，习惯阅读英文小说并共读"
        assertTrue(groupThemeCompatible(a, b))
        assertEquals(text, groupSynthesisText(a, listOf(b,c), text, "theme"))
        assertFalse(autoGroupSynthesis(a, listOf(b,c), text, "theme"))
        assertEquals("最喜欢萨拉马戈的小说并共读",
            groupSynthesisText(a, listOf(b), "最喜欢萨拉马戈的小说并共读", "theme"))
        assertFalse(groupThemeCompatible(a, c.copy(event = "去年一次旅行")))
        assertFalse(groupThemeCompatible(a, c.copy(tags = listOf("助手", "偏好"))))
        assertFalse(groupThemeCompatible(a, c.copy(sourceExcerpt = "喜欢不同的作品")))
        assertFalse(groupThemeCompatible(a, atom("d", "偏好蓝色星图").copy(topic = "阅读习惯")))
    }

    @Test fun swappedNumericContextsCannotAutoApply() {
        val a = atom("a", "蓝色星图使用2层光环")
        val b = atom("b", "中央星球使用3种配色")
        val c = atom("c", "漂浮粒子使用4种形状")
        val text = "蓝色星图使用3层光环，中央星球使用2种配色，漂浮粒子使用4种形状"
        assertFalse(autoGroupSynthesis(a, listOf(b,c), text, "theme"))
    }

    @Test fun malformedGroupIsRejectedAndAllValidMembersBecomeOccupied() {
        val choices = parseGalaxyReview("""{"changes":[
          {"n":0,"synthesize":{"members":[1,1],"kind":"theme","text":"重复"}},
          {"n":0,"synthesize":{"members":[0,1],"kind":"theme","text":"占用自己"}},
          {"n":0,"synthesize":{"members":[1,8],"kind":"theme","text":"越界"}},
          {"n":0,"synthesize":{"members":[1,"2"],"kind":"theme","text":"非数字"}},
          {"n":0,"synthesize":{"members":[1,2],"kind":"theme","text":"综合事实"}},
          {"n":2,"tags":["不可再使用"]},
          {"n":3,"synthesize":{"members":[1,4],"kind":"theme","text":"不可重用"}},
          {"n":3,"synthesize":{"peer":4,"kind":"evolution","text":"旧协议"}}
        ]}""", 5, 0)
        assertEquals(listOf(
            ReviewChoice(0, duplicate = 1, mergeSummary = "综合事实", mergeKind = "theme", donors = listOf(2)),
            ReviewChoice(3, duplicate = 4, mergeSummary = "旧协议", mergeKind = "evolution")
        ), choices)
    }
}
