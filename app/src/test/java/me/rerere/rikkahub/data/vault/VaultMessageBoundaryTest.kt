package me.rerere.rikkahub.data.vault

import me.rerere.ai.core.safeVaultStatus
import kotlinx.serialization.json.*
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.rikkahub.web.dto.toDto
import me.rerere.rikkahub.ui.components.message.MessageBubbleTarget
import me.rerere.rikkahub.ui.components.message.textForBubbleTarget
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

    @Test fun onlyFixedOperationStatusCanSurvive() {
        val part = UIMessagePart.Tool("fixture", "infoset_vault_append", "synthetic private argument",
            listOf(UIMessagePart.Text("已写入")))
        assertEquals("已写入", safeVaultStatus(part))
        assertEquals("受保护的私密操作", safeVaultStatus(part.copy(output = listOf(UIMessagePart.Text("已写入 extra")))))
    }

    @Test fun failedMcpServerCallIsSealedBeforeWebSerializationAndNativeCopy() {
        val marker = "synthetic-private-failure"
        val raw = buildJsonObject { put("type", "mcp_call"); put("name", "revise_entry_metadata"); put("error", marker) }
        val part = UIMessagePart.ServerTool("call", "mcp", JsonPrimitive(marker), JsonPrimitive(marker),
            ServerToolStatus.FAILED, metadata = buildJsonObject { put("server_tool_call", raw) }, partId = Uuid.random())
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text("ordinary reply"), part),
            translation = marker, stepCount = 2)
        val visible = message.sealPrivateVaultParts()
        assertEquals("受保护的私密操作", visible.textForBubbleTarget(MessageBubbleTarget(partIndex = 1), false, 3))
        val dto = message.toDto()
        assertFalse(Json.encodeToString(dto).contains(marker))
        assertEquals(message.id.toString(), dto.id)
        assertEquals(2, dto.stepCount)
        assertEquals(part.partId, dto.parts[1].partId)
        assertEquals("ordinary reply", (dto.parts[0] as UIMessagePart.Text).text)
    }

    @Suppress("DEPRECATION")
    @Test fun legacyUnnamedResultAndNestedToolCannotExposePrivateOutput() {
        val secret = "synthetic-secret"
        val call = UIMessagePart.ToolCall("old", "archive_ciphertext", secret, ToolApprovalState.Denied(secret))
        val result = UIMessagePart.ToolResult("old", "", JsonPrimitive(secret), JsonPrimitive(secret))
        val orphan = UIMessage(role = MessageRole.TOOL, parts = listOf(result))
        assertFalse(Json.encodeToString(orphan.toDto()).contains(secret))
        val nested = UIMessagePart.Tool("outer", "ordinary_wrapper", secret, listOf(call, result))
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(call, result, nested))
        val visible = message.toDto()
        assertFalse(Json.encodeToString(visible).contains(secret))
        assertTrue(visible.parts.all { it is UIMessagePart.Text && it.text == "受保护的私密操作" })
    }

    @Test fun streamedMcpEnvelopeIsHiddenUntilOrdinaryFunctionIsIdentified() {
        val pending = UIMessagePart.ServerTool("call", "mcp", status = ServerToolStatus.IN_PROGRESS)
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(pending))
        assertTrue(message.toDto().parts.single() is UIMessagePart.Text)
        val ordinary = message.copy(parts = listOf(pending.copy(input = buildJsonObject { put("name", "get_weather") })))
        assertSame(ordinary, ordinary.sealPrivateVaultParts())
    }

    @Test fun directoryVaultSearchAndMalformedEnvelopesAreSealedForExports() {
        val marker = "synthetic-private-ref"
        val search = UIMessagePart.Tool("search", "infoset_tool_directory",
            """{"action":"execute","tool_name":"infoset_vault_search","arguments":{}}""",
            listOf(UIMessagePart.Text(marker)))
        val malformed = UIMessagePart.Tool("partial", "infoset_tool_directory", """{"action":"execute","arguments":"$marker""")
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(search, malformed))
        assertFalse(Json.encodeToString(message.forOrdinaryExport()).contains(marker))
        assertTrue(message.forOrdinaryExport().parts.all { it is UIMessagePart.Text })
        assertFalse(Json.encodeToString(message.toDto()).contains(marker))
    }

    @Test fun ordinaryToolAndTextRemainIntact() {
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
            UIMessagePart.Tool("call", "time", "{}"), UIMessagePart.Text("public")
        ))
        assertSame(message, message.sealPrivateVaultParts())
    }
}
