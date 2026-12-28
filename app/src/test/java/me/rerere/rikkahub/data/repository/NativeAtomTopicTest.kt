package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class NativeAtomTopicTest {
    @Test fun extractionKeepsValidatedTopicAsFieldWithoutDroppingTags() {
        val candidate = AtomizationPlan(emptyList()).candidates("window#message", "我喜欢阅读纸质书",
            selected = true, label = EvidenceLabel("偏好", .99)).single()
        assertEquals("偏好", candidate.topic)
        assertTrue("偏好" in candidate.tags)
    }

    @Test fun legacyReadOnlyTopicRequiresAnExplicitMatchingLiteralNotAnArbitraryTag() {
        val old = MemoryAtom("1", "library", "我喜欢阅读纸质书",
            sourceKind = "CHAT", sourceRef = "window#message", sourceExcerpt = "隐：「我喜欢阅读纸质书」",
            tags = listOf("随便的标签"), createdAt = 1, updatedAt = 1)
        val other = old.copy(id = "2", statement = "我喜欢阅读电子书",
            sourceExcerpt = "隐：「我喜欢阅读电子书」")
        assertEquals("偏好", old.reviewTopic())
        assertTrue(themeEligible(old, other))
        assertNull(old.copy(sourceExcerpt = "隐：「今天天气晴朗」", tags = listOf("偏好")).reviewTopic())
        assertNull(old.copy(sourceExcerpt = "Aire：「我喜欢阅读纸质书」").reviewTopic())
        assertNull(old.copy(sourceExcerpt = "隐：「我喜欢阅读纸质书」\n隐：「不再这样」").reviewTopic())
        assertEquals("用户分类", old.copy(topic = "用户分类").reviewTopic())
    }
}
