package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class V1252CompoundReviewTest {
    @Test fun parsesAllActionsAsOneDispositionAndRejectsPartialOrUnknownFields() {
        val data = """{"changes":[{"n":0,"edit":{"rewrite":"隐喜欢阅读纸质书","tags":["阅读"],"move":{"from":0,"to":1}}}],"kept":[{"n":1,"reason":"independent"}]}"""
        val choices = parseGalaxyReview(data, 2, 2)
        val choice = choices.single()
        assertEquals("隐喜欢阅读纸质书", choice.rewrite)
        assertEquals(listOf("阅读"), choice.tags)
        assertEquals(1, choice.destination)
        assertEquals(0, choice.moveFrom)
        assertEquals(mapOf(1 to "independent"), fullReviewKeeps(data, 2, choices))
        val invalid = listOf(
            """{"changes":[{"n":0,"edit":{"rewrite":"隐喜欢阅读纸质书","move":4}}]}""",
            """{"changes":[{"n":0,"edit":{"tags":["阅读"],"retire_reason":"删除"}}]}""",
            """{"changes":[{"n":0,"edit":{"rewrite":"隐喜欢阅读纸质书","tags":[]}}]}"""
        )
        invalid.forEach { assertTrue(parseGalaxyReview(it, 2, 2).isEmpty()) }
    }
}
