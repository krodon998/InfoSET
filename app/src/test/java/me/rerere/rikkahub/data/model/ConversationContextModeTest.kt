package me.rerere.rikkahub.data.model

import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.uuid.Uuid

class ConversationContextModeTest {
    @Test
    fun oldConversationConfigDefaultsToFlowingContext() {
        val decoded = JsonInstant.decodeFromString<ConversationConfig>("{}")
        assertEquals(ConversationContextMode.FLOWING, decoded.contextMode)
    }

    @Test
    fun unlimitedContextModeRoundTrips() {
        val encoded = JsonInstant.encodeToString(
            ConversationConfig(contextMode = ConversationContextMode.UNLIMITED)
        )
        val decoded = JsonInstant.decodeFromString<ConversationConfig>(encoded)
        assertEquals(ConversationContextMode.UNLIMITED, decoded.contextMode)
    }

    @Test
    fun softwarePrimaryWindowIsStablePerAssistant() {
        val owner = Uuid.parse("11111111-1111-1111-1111-111111111111")
        val other = Uuid.parse("22222222-2222-2222-2222-222222222222")
        assertEquals(softwarePrimaryConversationId(owner), softwarePrimaryConversationId(owner))
        assertNotEquals(softwarePrimaryConversationId(owner), softwarePrimaryConversationId(other))
    }
}
