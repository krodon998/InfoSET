package me.rerere.rikkahub.data.repository

import kotlinx.serialization.encodeToString
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.MessageReaction
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationNodePersistenceTest {
    @Test
    fun reactionsRoundTripWithMessages() {
        val message = UIMessage.user("hello")
        val reaction = MessageReaction(
            messageId = message.id,
            actorId = "user:self",
            actorLabel = "我",
            emoji = "💙",
        )

        val encoded = encodeMessageNodePayload(
            messages = listOf(message),
            reactions = listOf(reaction),
            hiddenMessageIds = setOf(message.id),
        )
        val decoded = decodeMessageNodePayload(encoded)

        assertEquals(listOf(message), decoded.messages)
        assertEquals(listOf(reaction), decoded.reactions)
        assertEquals(setOf(message.id), decoded.hiddenMessageIds)
    }

    @Test
    fun legacyMessageArrayStillLoadsWithEmptyReactions() {
        val message = UIMessage.user("legacy")
        val legacy = JsonInstant.encodeToString(listOf(message))

        val decoded = decodeMessageNodePayload(legacy)

        assertEquals(listOf(message), decoded.messages)
        assertTrue(decoded.reactions.isEmpty())
        assertTrue(decoded.hiddenMessageIds.isEmpty())
    }

    @Test
    fun multipleEmojiBySameActorRemainIndependent() {
        val message = UIMessage.user("react")
        val reactions = listOf("💙", "🍰", "🍦").map { emoji ->
            MessageReaction(
                messageId = message.id,
                actorId = "user:self",
                actorLabel = "我",
                emoji = emoji,
            )
        }

        val decoded = decodeMessageNodePayload(
            encodeMessageNodePayload(listOf(message), reactions)
        )

        assertEquals(reactions, decoded.reactions)
    }
}
