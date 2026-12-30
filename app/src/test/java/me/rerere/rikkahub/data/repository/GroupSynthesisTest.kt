package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test

class GroupSynthesisTest {
    private fun atom(id: String, text: String) = MemoryAtom(id, "library", text, topic = "视觉偏好",
        sourceKind = "CHAT", sourceRef = "w#$id", sourceExcerpt = "隐：「$text」", tags = listOf("偏好"),
        createdAt = 1L, updatedAt = 1L)

    @Test fun oldTemperaturesCanMergeVerifiedFactsWithoutChangingTemperature() {
        val a = atom("a", "阅读时喜欢柔和灯光").copy(state = MemoryAtomState.COOLING)
        val b = atom("b", "阅读时喜欢安静环境").copy(state = MemoryAtomState.DORMANT)
        val summary = "阅读时喜欢柔和灯光、安静环境"
        assertEquals(summary, groupSynthesisText(a, listOf(b), summary, "theme"))
        assertTrue(autoGroupSynthesis(a, listOf(b), summary, "theme"))
        assertNull(groupSynthesisText(a, listOf(b.copy(state = MemoryAtomState.TOMBSTONED)), summary, "theme"))
        assertNull(groupSynthesisText(a, listOf(b.copy(pinned = true)), summary, "theme"))
    }

    @Test fun schemaPreservesEverySubjectPolarityConditionAndPhaseAcrossNaturalPhrasings() {
        fun sourced(id: String, statement: String, original: String, author: String = "隐") =
            atom(id, statement).copy(sourceExcerpt = "$author：「$original」")
        val a = sourced("a", "隐在读书时偏爱纸质书", "我阅读的时候喜欢纸质书")
        val b = sourced("b", "隐阅读时喜欢柔和灯光", "读书时我偏好柔和灯光")
        val c = sourced("c", "隐夜晚偏好安静环境", "晚上我喜欢安静环境")
        val natural = "隐阅读时偏好纸质书与柔和灯光，晚上喜欢安静环境"
        val duplicate = sourced("same", "隐读书时喜欢纸质书", "阅读时我偏爱纸质书")
        val old = sourced("old", "隐曾经喜欢白茶", "以前我偏好白茶")
        val now = sourced("now", "隐现在不喜欢白茶", "如今我不喜欢白茶")
        val negative = sourced("negative", "隐夜晚不喜欢安静环境", "晚上我不喜欢安静环境")
        val contrary = sourced("contrary", "隐阅读时不喜欢纸质书", "读书时我不喜欢纸质书")
        val differentPerson = sourced("other", "Aire阅读时喜欢柔和灯光", "我读书时喜欢柔和灯光", "Aire")
        val results = listOf(
            autoGroupSynthesis(a, listOf(b,c), natural, "theme"),
            autoSynthesizable(a, duplicate, "隐阅读时喜欢纸质书", "theme"),
            autoSynthesizable(old, now, "过去隐喜欢白茶，如今隐不喜欢白茶", "evolution"),
            autoGroupSynthesis(a, listOf(b,negative), "隐阅读时偏好纸质书与柔和灯光，夜晚不喜欢安静环境", "theme"),
            autoGroupSynthesis(a, listOf(b,c), "隐阅读时偏好纸质书与柔和灯光", "theme"),
            autoGroupSynthesis(a, listOf(b,c), "隐阅读时偏好纸质书与柔和灯光与安静环境", "theme"),
            autoGroupSynthesis(a, listOf(b,negative), natural, "theme"),
            autoSynthesizable(old.copy(occurredAt = 1), now.copy(occurredAt = 2), "过去隐喜欢白茶，如今隐不喜欢白茶", "evolution"),
            autoSynthesizable(old, now, "隐不喜欢白茶", "evolution"),
            autoSynthesizable(a, contrary, "阅读时隐偏好纸质书，阅读时隐不喜欢纸质书", "theme"),
            autoSynthesizable(a, differentPerson, "隐阅读时偏好纸质书与柔和灯光", "theme"),
            autoGroupSynthesis(a, listOf(b,c), "$natural、木质书柜", "theme"),
            autoSynthesizable(a.copy(sourceExcerpt = "隐：「室友问我阅读时喜欢纸质书」"), b,
                "隐阅读时喜欢纸质书与柔和灯光", "theme"),
        )
        assertEquals(List(4) { true } + List(9) { false }, results)
        assertTrue(schemaGroundedFromSources(a, listOf(EvidenceLine("w#a", "我阅读的时候喜欢纸质书", null, "stamp"))))
        assertFalse(schemaGroundedFromSources(a, listOf(EvidenceLine("w#a", "我阅读的时候喜欢纸质书。晚上不喜欢白茶。", null, "stamp"))))
        val ungrounded = mapOf(a.id to ReviewClaimAttribution("owner", "w#a", false, atomDigest(a.statement), false),
            b.id to ReviewClaimAttribution("owner", "w#b", false, atomDigest(b.statement), true))
        assertFalse(autoSynthesizable(a,b,"隐阅读时喜欢纸质书与柔和灯光","theme",ungrounded))
    }

    @Test fun groupRetainsEveryDonorAndRejectsOmittedOrInventedEvidence() {
        val a = atom("a", "偏好蓝色星图")
        val b = atom("b", "偏好柔和光环")
        val c = atom("c", "偏好漂浮粒子")
        val text = "偏好蓝色星图、柔和光环与漂浮粒子"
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

    @Test fun sharedSubjectAndLocationCannotAuthorizeInventedOrOmittedPredicates() {
        val a = atom("walk", "林岚周日去公园散步").copy(topic = "公园活动", tags = emptyList())
        val b = atom("photo", "林岚周日去公园拍照").copy(topic = "公园活动", tags = emptyList())
        val c = atom("bird", "林岚周日去公园观鸟").copy(topic = "公园活动", tags = emptyList())
        assertTrue(themeEligible(a, b))
        assertNull(synthesisText(a, b, "林岚周日去公园划船", "theme"))
        assertFalse(autoSynthesizable(a, b, "林岚周日去公园划船", "theme"))
        assertFalse(autoGroupSynthesis(a, listOf(b, c), "林岚周日去公园散步、拍照、划船", "theme"))
        // Retaining all old words but adding one unsupported action is also never auto-approved.
        assertFalse(autoGroupSynthesis(a, listOf(b, c), "林岚周日去公园散步、拍照、观鸟与划船", "theme"))
    }

    @Test fun exactSharedFrameRetainsAllFactsAndEvidenceThroughRepeatedSynthesis() {
        val a = atom("a", "阅读时喜欢纸质书")
        val b = atom("b", "阅读时喜欢柔和灯光")
        val c = atom("c", "阅读时喜欢安静环境")
        val text = "阅读时喜欢纸质书、柔和灯光"
        assertTrue(autoSynthesizable(a, b, text, "theme"))
        assertFalse(autoSynthesizable(a, b, "$text、海浪声", "theme"))
        assertFalse(autoSynthesizable(a, b, "阅读时喜欢纸质书与暖色灯光", "theme"))
        assertFalse(autoSynthesizable(a, b.copy(sourceExcerpt = "隐：「阅读时不喜欢柔和灯光」"), text, "theme"))
        assertFalse(autoSynthesizable(a, b.copy(sourceExcerpt = "Aire：「${b.statement}」"), text, "theme"))
        assertFalse(autoSynthesizable(a, b.copy(sourceExcerpt = b.statement), text, "theme"))
        val merged = a.copy(statement = text, sourceExcerpt = "隐：「${a.statement}」\n隐：「${b.statement}」")
        assertTrue(autoSynthesizable(merged, c, "$text、安静环境", "theme"))
        assertFalse(autoSynthesizable(merged.copy(sourceExcerpt = a.statement), c, "$text、安静环境", "theme"))
        val uncertain = atom("d", "阅读时只喜欢纸质书")
        assertFalse(extractiveSynthesisVerified(listOf(uncertain, b), "阅读时只喜欢纸质书、柔和灯光"))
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
