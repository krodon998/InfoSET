package me.rerere.rikkahub.data.vault

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class VaultMessageBoundaryTest {
    @Test fun protectedPartsLoseInputsAndResultsButKeepPartIdentity() {
        val id = Uuid.random()
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
            UIMessagePart.Tool("call", "mcp__vault__read_decrypted_by_source_tag", "fixture-tag",
                listOf(UIMessagePart.Text("fixture-body")), partId = id)
        ))
        assertEquals(listOf(UIMessagePart.Text("受保护的私密操作", partId = id)), message.sealPrivateVaultParts().parts)
    }

    @Test fun ordinaryToolAndTextRemainIntact() {
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
            UIMessagePart.Tool("call", "time", "{}"), UIMessagePart.Text("public")
        ))
        assertSame(message, message.sealPrivateVaultParts())
    }
}
