package me.rerere.rikkahub.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StyleProfileTest {
    @Test
    fun `scope order is user conversation project then current task`() {
        val resolved = StyleProfileResolver.resolve(
            userDefault = StyleProfile(warmth = 0.1f, directness = 0.2f, relationshipTone = "neutral"),
            conversationMode = StyleProfileOverride(warmth = 0.3f, directness = 0.4f),
            projectOverride = StyleProfileOverride(warmth = 0.6f, relationshipTone = "colleague"),
            currentTaskOverride = StyleProfileOverride(warmth = 0.9f),
        )

        assertEquals(0.9f, resolved.profile.warmth)
        assertEquals(0.4f, resolved.profile.directness)
        assertEquals("colleague", resolved.profile.relationshipTone)
        assertEquals("current_task_override", resolved.sources["warmth"])
        assertEquals("conversation_mode", resolved.sources["directness"])
        assertEquals("project_override", resolved.sources["relationshipTone"])
    }

    @Test
    fun `context says style cannot alter facts permissions memory or tools`() {
        val text = StyleProfileResolver.resolve(StyleProfile(verbosity = 0.85f)).asContextText()

        assertTrue(text.contains("verbosity=0.85"))
        assertFalse(text.contains("source="))
        assertTrue(text.contains("must not alter facts, permissions, memory, or tool decisions"))
    }

    @Test
    fun `values are normalized before injection`() {
        val resolved = StyleProfileResolver.resolve(
            StyleProfile(warmth = -1f),
            currentTaskOverride = StyleProfileOverride(verbosity = 2f, relationshipTone = " "),
        )

        assertEquals(0f, resolved.profile.warmth)
        assertEquals(1f, resolved.profile.verbosity)
        assertEquals("natural", resolved.profile.relationshipTone)
    }
}
