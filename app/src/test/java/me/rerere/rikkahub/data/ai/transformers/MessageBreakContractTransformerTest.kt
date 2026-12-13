package me.rerere.rikkahub.data.ai.transformers

import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.ai.ui.MessageBreakConfig
import me.rerere.ai.ui.UIMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageBreakContractTransformerTest {
    @Test
    fun `only model authored mode can supply a contract to either request path`() {
        val messages = listOf(UIMessage.system("身份"), UIMessage.user("原文"))
        for (mode in AssistantMessageBreakMode.entries) {
            val result = injectMessageBreakContract(messages, maxSegments = 4, mode = mode)
            val contract = messageBreakContract(mode, 4)
            if (mode == AssistantMessageBreakMode.MODEL_AUTHORED) {
                assertEquals(4, mode.authoredLimit(4))
                assertTrue(requireNotNull(contract).contains("at most 4 segments"))
                assertEquals("身份\n\n$contract", result.first().toText())
                assertEquals(1, result.count { it.toText().contains("<message_break_contract>") })
            } else {
                assertNull(contract)
                assertNull(mode.authoredLimit(4))
                assertSame(messages, result)
                val userOnly = messages.drop(1)
                assertSame(userOnly, injectMessageBreakContract(userOnly, 4, mode))
            }
            assertEquals(listOf("身份", "原文"), messages.map(UIMessage::toText))
        }
    }

    @Test
    fun `contract is injected into system prompt without changing user content`() {
        val user = UIMessage.user("原始正文")

        val result = injectMessageBreakContract(listOf(UIMessage.system("身份"), user), maxSegments = 3)

        assertTrue(result.first().toText().contains(MessageBreakConfig.TAG))
        assertTrue(result.first().toText().contains("at most 3 segments"))
        assertEquals("原始正文", result.last().toText())
    }
}
